# Backtesting y validación

## Objetivo

Medir si una estrategia aporta valor fuera de la muestra y después de costes. Un resultado histórico no garantiza comportamiento futuro.

## Requisitos metodológicos

- evitar look-ahead bias, survivorship bias y selección retrospectiva del universo;
- respetar el instante en que cada dato estaba realmente disponible;
- separar entrenamiento, validación y test; usar walk-forward;
- incluir corporate actions, dividendos, splits, FX y cambios de universo;
- modelar comisiones, spread, slippage, impuestos aplicables y restricciones de ejecución;
- simular fills parciales, órdenes no ejecutadas, liquidez y límites de mercado;
- comparar con buy-and-hold y benchmarks relevantes;
- conservar datasets, código, configuración y semilla para reproducir cada corrida.

## Métricas

Rentabilidad acumulada y anualizada, TWR/MWR cuando proceda, volatilidad, drawdown máximo, tiempo de recuperación, Sharpe/Sortino con supuestos explícitos, exposición, turnover, costes, número de operaciones y distribución de resultados.

## Robustez

Probar sensibilidad de parámetros, regímenes de mercado, costes superiores, universos alternativos y ventanas temporales. Evitar optimizar excesivamente sobre una sola muestra. Comparar varias estrategias y registrar también resultados negativos.

## Definición de éxito

La estrategia debe superar baselines pertinentes de forma consistente, con muestra suficiente, costes realistas y riesgo compatible con los límites definidos. La decisión de pasar a paper o real se toma separadamente.

## Implementación incremental

### Motor de ejecución histórica (primer corte IP-15)

BacktestExecutionEngine consume un dataset inmutable/versionado y una lista de intenciones ya generadas por una estrategia. Cada dataset declara proveedor, versión del universo, base de precios y huella de contenido. Cada intención conserva su señal de origen y timestamp de generación.

- La ejecución usa la primera apertura posterior a la señal; nunca el precio de la misma barra.
- La apertura debe estar disponible en el instante de ejecución. Los precios sin timestamp/procedencia coherente se rechazan.
- El motor aplica spread (media horquilla por lado), slippage, comisión fija y comisión proporcional.
- La conversión a moneda base exige un FX observado y disponible en el instante del fill; no se presupone paridad ni se usa un tipo futuro.
- Se limita la ejecución a la cantidad disponible declarada por la barra, se simulan fills parciales y se registran los remanentes no ejecutados.
- La huella del dataset se conserva en el resultado para identificar la fuente histórica usada. Repetir el mismo dataset y solicitud produce el mismo resultado.

**Límites actuales:** el motor consume intenciones ya generadas y no entrena ni optimiza estrategias. El evaluador walk-forward ejecuta intenciones OOS precomputadas, pero no ajusta parámetros en train/validation ni enlaza folds independientes como una curva continua. No hay todavía métricas completas de riesgo/curva (drawdown, Sharpe/Sortino, recuperación, exposición y turnover). Tampoco se modelan impuestos, custodia, impacto de mercado, latencia, revaluación FX posterior de dividendos pendientes ni liquidación en efectivo de fracciones. Un resultado histórico no constituye validación estadística suficiente ni autorización para paper/real.

La huella es declarada por el publicador del dataset; la verificación criptográfica del contenido y el almacenamiento durable de datasets/configuraciones forman parte del siguiente lote.


### Persistencia de experimentos (segundo corte IP-15)

Room schema v8 incorpora `backtest_experiments`, un registro append-only por ejecución con ID, dataset/version/fingerprint, estrategia/version, fingerprint de configuración, request y resultado serializados y timestamp. El DAO permite consultar por dataset y estrategia; repetir el mismo ID con evidencia idéntica es idempotente y reutilizarlo con contenido distinto falla sin sobrescribir el original. La migración 7→8 añade la tabla e índices sin modificar el ledger ni los datos existentes.

El caller sigue siendo responsable de canonicalizar los payloads y calcular sus fingerprints: esta entrega conserva la evidencia declarada, pero todavía no verifica criptográficamente que el fingerprint corresponda al contenido. Tampoco almacena el dataset de barras en sí. La siguiente fase debe añadir canonicalización/hash verificable y almacenamiento de dataset versionado, además de vincular el registro directamente al resultado tipado del motor.


### Walk-forward y particiones fuera de muestra (tercer corte IP-15)

`BacktestWalkForwardPlanner` genera folds cronológicos expanding-window sobre intervalos semiabiertos `[inicio, fin)`:

- El entrenamiento comienza en el inicio solicitado y crece en cada fold.
- Validación y test tienen duraciones fijas; cada partición posterior comienza después de la anterior.
- El embargo se excluye entre train/validation y validation/test.
- El paso no puede ser menor que la duración del test, por lo que las ventanas OOS no se solapan.
- Solo se emiten folds cuyo test completo cabe en el periodo solicitado; no se recortan ventanas parciales.
- Las duraciones y los timestamps se validan y el desbordamiento de `Long` falla explícitamente.

El plan es determinista a partir del periodo y la configuración, y los límites de cada fold se pueden conservar en la configuración versionada del experimento. El planificador no ejecuta ni optimiza estrategias y no demuestra por sí mismo ausencia de leakage: el caller debe aplicar las ventanas a datos con disponibilidad point-in-time, universo histórico sin survivorship bias y transformaciones ajustadas exclusivamente con el segmento de entrenamiento. El embargo temporal tampoco sustituye el purgado por dependencia de etiquetas cuando la estrategia use horizontes solapados.

#### Comparación con benchmarks

El dominio ya dispone de `BenchmarkDefinition`, `BenchmarkCompositeCalculator` y `BenchmarkComparisonCalculator`. El comparador exige que cada retorno de benchmark coincida exactamente con los cierres de valoración de cartera, enlaza geométricamente los periodos y compara el TWR de cartera con el retorno acumulado del benchmark. La definición identifica versión y moneda base; un benchmark compuesto exige observación de todos sus componentes en cada periodo.

La comparación es aritmética de retornos acumulados, no atribución de alpha. El suministro de observaciones, la conversión FX point-in-time y la disponibilidad histórica de los componentes siguen siendo responsabilidad de la capa de datos. El runner de experimentos aún no orquesta automáticamente folds, entrenamiento de estrategias ni comparaciones benchmark; este corte entrega el contrato temporal puro que permite construir esa orquestación sin mezclar periodos.


### Contabilidad de posiciones (cuarto corte IP-15)

El motor mantiene inventario por instrumento y listing durante el replay. Una venta solo se ejecuta si la posición disponible cubre las unidades realmente llenadas; los remanentes por falta de liquidez siguen identificados como no ejecutados. Las compras incrementan el coste base con el efectivo de adquisición y la comisión. Las ventas liberan coste base proporcional al número de unidades vendidas y reconocen P&L realizado como proceeds netos de comisión menos coste histórico liberado. El resultado conserva posiciones abiertas, coste base remanente y P&L realizado, además de caja y costes totales. La serialización de resultados pasó a v2 para incluir estos campos sin reinterpretar registros v1 ya persistidos.


### Valoración a mercado (quinto corte IP-15)

Al cierre solicitado, cada posición abierta se valora con la última apertura del mismo instrumento/listing cuya observación estaba disponible a más tardar en el cierre. La antigüedad máxima del precio y del tipo de cambio debe indicarse explícitamente en cada solicitud; no hay valores por defecto ilimitados. Una cotización ausente u obsoleta aborta el cálculo en lugar de producir patrimonio parcial. Para activos en otra divisa se exige FX observado y disponible en el cierre; no se presupone paridad ni se acepta un tipo publicado después.

El resultado incorpora el detalle de valoración, valor de mercado agregado, P&L no realizado, equity final (caja más valor de mercado) y P&L total frente al efectivo inicial. La evidencia serializada avanza a request v2/result v3 para conservar la política de frescura y las cifras de cierre. Esta valoración usa la apertura más reciente disponible del dataset (no un cierre diario ajustado); dividendos, splits, impuestos y corporate actions siguen fuera del alcance.


### Acciones corporativas (sexto corte IP-15)

El dataset puede incluir eventos point-in-time de split y dividendo en efectivo por instrumento/listing. Los eventos deben estar disponibles a más tardar en su fecha efectiva y coincidir con la moneda y listing de las barras. Su contenido forma parte del fingerprint: se conserva el formato canónico v1 para datasets históricos sin acciones, y se usa v2 cuando hay eventos corporativos, evitando invalidar fingerprints antiguos vacíos.

Los splits ajustan las unidades mantenidas sin alterar el coste histórico agregado. También ajustan las cantidades de órdenes pendientes generadas antes del split y ejecutadas después de su fecha efectiva. Los dividendos reconocen un derecho de cobro bruto sobre las unidades mantenidas inmediatamente antes del ex-date. El derecho permanece como cuenta por cobrar hasta la fecha de pago; solo entonces pasa a efectivo disponible para nuevas órdenes. Si la fecha de pago cae después del cierre del backtest, el derecho pendiente se incluye en el equity final, pero no en la caja disponible. Si la moneda difiere de la moneda base, se exige FX disponible en el ex-date y dentro del límite explícito de antigüedad configurado. Las acciones se procesan antes de fills que ocurren en el mismo límite temporal; una compra en el ex-date no recibe el dividendo, mientras una venta en esa apertura conserva el derecho económico previo.

La valoración de cierre exige además una observación RAW posterior o coincidente con la última acción corporativa aplicable a cada posición; no reutiliza un precio pre-split o pre-dividendo para valorar unidades posteriores al evento. Si no existe esa observación, el cálculo falla cerrado. El resultado conserva cada efecto aplicado y los derechos de cobro pendientes; la serialización de evidencia pasa a result v5; la solicitud pasa a request v3 para registrar el límite FX de acciones corporativas. Se excluyen por ahora fusiones, spin-offs, derechos, liquidaciones de fracciones, retenciones e impuestos. Los dividendos son brutos. El proveedor debe entregar precios RAW coherentes con los eventos; no se deben mezclar series ya ajustadas con acciones aplicadas otra vez.


### Universo point-in-time, delistings y ejecución walk-forward OOS (séptimo corte IP-15)

Los datasets pueden declarar una base de universo `POINT_IN_TIME_MEMBERSHIP` con límites de cobertura explícitos y registros de pertenencia por instrumento/listing. Cada registro define un intervalo semiabierto `[validFrom, validUntil)` y el instante en que esa pertenencia estuvo disponible. El motor exige que una señal se genere cuando el listing ya pertenecía al universo y el registro era conocido; si la pertenencia termina antes del primer fill posterior, la intención queda sin ejecutar. Los intervalos solapados, la falta de cobertura y los registros sin correspondencia con el dataset se rechazan.

Las bases `CURRENT_CONSTITUENTS` y `STATIC_UNVERIFIED` siguen disponibles para datasets antiguos, pero el resultado marca `survivorshipBiasRisk=true`. Una solicitud puede exigir explícitamente historia point-in-time; en ese caso el motor falla cerrado si el dataset no la acredita. El fingerprint pasa a dataset v3 cuando hay historia de pertenencia; los datasets antiguos sin membership conservan sus formatos v1/v2.

`BacktestDelistingSettlement` representa la liquidación terminal declarada de un listing. En la fecha efectiva, el motor liquida la posición abierta al precio de settlement, aplica FX point-in-time cuando procede, reconoce el P&L realizado y bloquea fills posteriores. En datasets PIT, la fecha de delisting debe cerrar el intervalo de pertenencia del listing. El settlement no simula comisión, impuestos ni indemnizaciones adicionales; el proveedor debe suministrar un precio de liquidación fiable.

`BacktestWalkForwardEvaluator` ejecuta cada ventana test del planificador con sus intenciones OOS precomputadas y compara el TWR de ese fold con un benchmark alineado. Cada observación de benchmark lleva timestamp de disponibilidad y se rechaza si se publicó después del cierre del fold. Cada fold parte de la caja inicial de forma independiente; no se enlazan retornos cuando hay gaps entre tests ni se trasladan posiciones de un fold a otro. El evaluador exige universo PIT y no produce un agregado continuo de toda la muestra.

El entrenamiento, la selección de parámetros y la generación de las intenciones test siguen siendo responsabilidad del caller: deben usar exclusivamente train/validation para seleccionar la estrategia y producir señales solo para el test correspondiente. Este corte no implementa optimización de estrategias, purgado de etiquetas solapadas, reentrenamiento automático ni métricas de riesgo completas.


### Curva de equity y métricas de riesgo (octavo corte IP-15)

Cada ejecución conserva una curva de equity point-in-time: snapshot inicial, timestamps de barras después de aplicar acciones y fills, y snapshot final. Cada punto reconcilia caja, valor de mercado y dividendos por cobrar; también conserva P&L realizado y no realizado. Los snapshots intermedios se omiten cuando una posición no puede valorarse completamente con precio/FX disponible, fresco y posterior a la última acción corporativa aplicable. El cierre final continúa siendo fail-closed. El payload de experimento avanza a result v7 para persistir la curva.

`BacktestRiskMetricsCalculator` calcula retorno total y anualizado, volatilidad anualizada, Sharpe, Sortino, máximo drawdown, duración del drawdown y Calmar. Requiere al menos dos observaciones cronológicas, intervalos regulares y un `periodsPerYear` explícito; la tasa libre de riesgo anual es un parámetro explícito (por defecto cero). Los ratios Sharpe/Sortino/Calmar quedan nulos cuando su denominador no está definido, en vez de publicar infinito. La curva de eventos del motor puede ser irregular; debe regularizarse/resamplearse antes de calcular estas métricas. No se infiere automáticamente frecuencia diaria ni se interpolan precios ausentes.


### Muestreo de equity y resumen walk-forward (noveno corte IP-15)

`BacktestEquityCurveSampler.sampleAt` permite regularizar una curva event-driven usando una lista explícita de timestamps suministrada por el caller (por ejemplo, cierres de sesión de un calendario de mercado elegido). Para cada timestamp selecciona únicamente el último snapshot conocido a esa hora; no interpola ni extrapola más allá del último dato. El carry-forward requiere una antigüedad máxima explícita y cada punto conserva el timestamp original y la marca `carriedForward`. La curva muestreada puede alimentar la calculadora de riesgo si los timestamps elegidos son regulares.

El resumen walk-forward informa media y mediana de TWR por fold, media de benchmark y exceso, desviación típica muestral, duración OOS, número de gaps y si las ventanas test son contiguas. No multiplica retornos ni enlaza capital entre folds: cada fold se ejecuta con caja independiente y el resumen no pretende ser una curva de patrimonio continua. Si hay huecos temporales, quedan explícitos en `gapCount` y `testWindowsContiguous`.

La cobertura declarada del universo tampoco puede extenderse más allá del timestamp de captura del dataset. Los límites de cobertura y la pertenencia histórica forman parte de la procedencia versionada.


### Evidencia persistente de evaluación walk-forward (décimo corte IP-15)

Room schema v10 añade `backtest_walk_forward_evaluations`, un registro append-only que conserva el payload canónico y versionado de la evaluación completa: ventanas train/validation/test, resultado tipado de cada fold, comparación portfolio/benchmark, resumen OOS y base del universo. La identidad enlaza dataset/version/fingerprint, estrategia/version, fingerprint de configuración y timestamp de creación.

`BacktestWalkForwardEvaluationStore` solo acepta resultados cuando el dataset inmutable ya está persistido, la huella coincide en todos los folds y el universo está acreditado como point-in-time sin riesgo de survivorship. Repetir el mismo ID con evidencia idéntica es idempotente; reutilizarlo con contenido distinto falla sin sobrescribir el registro. El codec `aportiq-walk-forward-evaluation-v1` usa registros length-prefixed UTF-8 y decimales normalizados; los resultados de cada fold reutilizan el codec versionado del motor.

Esta persistencia conserva evidencia, no entrena estrategias ni demuestra por sí sola que el caller haya ajustado parámetros exclusivamente con train/validation. La generación de señales OOS sigue siendo responsabilidad del caller y debe respetar los límites temporales y el embargo del planificador.
