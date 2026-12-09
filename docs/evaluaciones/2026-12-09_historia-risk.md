# Historia de RISK.md (archivo)

Historia archivada: contenido de `docs/RISK.md` hasta el 09/12/2026 (plan y secciones por issue), sustituido por el estado vigente en [RISK.md](../RISK.md); no describe el estado actual. Equivalencias: IP-14 = #14, IP-16 = #16, IP-25 = #25, IP-57 = #118, IP-52 = #78.

## Texto archivado

### Principio

Los controles de riesgo son una capa independiente y obligatoria. Ninguna estrategia puede reducir, omitir o reconfigurar sus límites durante la generación de una señal. Ante fallo o información insuficiente, el comportamiento es fail-closed.

### Controles a diseñar

- exposición máxima por orden, instrumento, clase de activo, sector, moneda de cotización y cartera;
- concentración, correlación y exposición agregada entre carteras cuando corresponda;
- efectivo disponible, margen y reserva de seguridad;
- liquidez, volumen, spread y tipo de instrumento;
- frescura y calidad de precios, FX y calendario de mercado;
- precio límite/desviación máxima respecto al mercado;
- tamaño y frecuencia de órdenes, rotación y órdenes duplicadas;
- pérdida diaria/periódica, drawdown y límites de pérdida;
- restricciones por mercado, sesión, horario y estado del broker.

### Aprobación humana

En la primera etapa, toda orden real debe ser aprobada explícitamente por un usuario autorizado. La aprobación incluye una instantánea de instrumento, lado, cantidad, tipo, precio/límite, vigencia, costes estimados e impacto en cartera. Si cambia un dato material, la aprobación caduca.

### Kill switch e incidentes

Debe existir interruptor global y por cartera para impedir nuevas órdenes. Una discrepancia de conciliación, datos obsoletos, errores repetidos, comportamiento anómalo o pérdida de conectividad suspende la operativa. La recuperación exige revisión, motivo registrado y acción explícita.

### Perfiles

Los perfiles de riesgo se expresan mediante parámetros cuantitativos, rangos permitidos y límites duros. Un objetivo de beneficio nunca justifica sobrepasar exposición o pérdida máxima.


### Perfiles de riesgo: contrato funcional inicial (IP-14)

#### Separación de responsabilidades

La configuración se divide en tres capas, evaluadas siempre en este orden:

1. **Guardas globales de la aplicación:** límites duros y condiciones de seguridad comunes. No son editables por una estrategia ni pueden ampliarse desde un perfil.
2. **Perfil de riesgo de cartera/estrategia:** límites elegidos para una cartera y una estrategia concretas. Puede ser más restrictivo que las guardas globales, nunca más permisivo.
3. **Objetivos de estrategia:** objetivo de beneficio, horizonte y condiciones de salida. Son preferencias de la estrategia, no autorizaciones ni límites de seguridad.

El resultado efectivo de cada control es el más restrictivo entre la guarda global y el perfil aplicable. La ausencia de una guarda global obligatoria, de un perfil válido o de un dato necesario produce rechazo, no un valor por defecto permisivo.

#### Parámetros del perfil

Cada perfil debe tener ID estable, nombre, versión, estado (DRAFT, ACTIVE o DISABLED), ámbito (cartera y, opcionalmente, estrategia), moneda base, fecha de creación/activación y autor del cambio. La activación conserva una instantánea inmutable de los parámetros usados para evaluar cada propuesta.

| Parámetro | Unidad y validación | Semántica |
|---|---|---|
| Presupuesto de riesgo por operación | Porcentaje del patrimonio neto, decimal entre 0 y 1 | Pérdida máxima estimada aceptable para una operación según el modelo de riesgo; no equivale al nominal de la orden. |
| Exposición máxima por orden | Porcentaje del patrimonio neto y, cuando proceda, importe absoluto en moneda base; valores positivos | Limita el tamaño económico de una orden individual. |
| Exposición máxima por instrumento | Porcentaje del patrimonio neto entre 0 y 1 | Limita la exposición agregada del instrumento tras la operación propuesta. |
| Exposición máxima por clase/sector/divisa | Porcentaje del patrimonio neto entre 0 y 1 por dimensión | Limita concentraciones agregadas; solo se aplica cuando la clasificación y conversión están disponibles y son fiables. |
| Exposición máxima de cartera | Porcentaje del patrimonio neto entre 0 y 1 | Limita la exposición agregada según la metodología declarada (bruta o neta); no se mezclan ambas definiciones. |
| Pérdida diaria máxima | Porcentaje o importe en moneda base, positivo | Al alcanzarse, bloquea nuevas operaciones hasta el siguiente periodo y revisión definida. |
| Drawdown máximo | Porcentaje entre 0 y 1, calculado desde un máximo histórico de patrimonio claramente definido | Al alcanzarse, bloquea nuevas operaciones y exige recuperación explícita/revisión; no se reinicia por cambiar de perfil. |
| Antigüedad máxima de datos | Duración positiva por tipo de dato y horizonte | Umbral de frescura para precio, FX y demás observaciones necesarias. |
| Desviación máxima de precio | Puntos básicos no negativos respecto a una referencia vigente y definida | Rechaza propuestas cuyo precio límite/estimado exceda la desviación permitida. |
| Restricciones de liquidez | Volumen mínimo y spread máximo, con unidad/mercado explícitos | No se evalúa si el proveedor no ofrece datos comparables o fiables; en ese caso se bloquea. |
| Frecuencia/rotación | Número máximo de órdenes y/o turnover por ventana temporal | Evita actividad excesiva; la ventana y el método de cómputo forman parte del perfil. |

Los porcentajes se almacenan como decimales exactos (BigDecimal), nunca como Float/Double. Los importes deben incluir moneda y escala; las duraciones deben usar unidades explícitas. No se admiten NaN, infinito, valores negativos donde no procedan, ni conversiones implícitas de moneda.

#### Objetivos de beneficio y salida

- El objetivo de beneficio se expresa como porcentaje o importe y debe indicar si se calcula bruto o neto de comisiones, spread, slippage y FX. Para evaluar si se ha alcanzado, la política inicial será neta de costes estimados.
- Un objetivo de beneficio más alto no aumenta el presupuesto de riesgo, los límites de exposición, la pérdida diaria ni el drawdown permitido.
- Un objetivo igual o inferior a los costes estimados no genera una señal de venta rentable; se informa como objetivo no viable, sin relajar controles.
- Stop-loss, take-profit y trailing-stop, si se incorporan, son instrucciones de salida sujetas a validación independiente. No garantizan precio de ejecución ni sustituyen los límites de cartera.
- La caída respecto al coste medio no constituye por sí misma una condición de compra ni permite ampliar el presupuesto de riesgo.

#### Guardas globales y estado seguro

- Los límites globales se mantienen fuera del alcance de la estrategia y de los parámetros ordinarios del perfil. Cualquier cambio requiere una operación de configuración explícita, versionada y auditable.
- El perfil puede reducir los límites globales. La validación rechaza cualquier valor que los supere, incluso si el perfil se etiqueta como «agresivo».
- Mientras no exista una política global inicial aprobada y un perfil ACTIVE completo, la autorización de órdenes permanece deshabilitada. No se infieren límites a partir del nombre del perfil.
- El modo de solo lectura y la gestión contable existente no dependen de que haya un perfil activo; esta política bloquea propuestas/órdenes, no la consulta ni el registro manual de operaciones históricas.
- Un kill switch global o de cartera prevalece sobre cualquier perfil. Reactivarlo exige acción explícita y queda auditado.

#### Validación y evaluación

La futura validación de dominio debe ser pura y determinista y comprobar, como mínimo:

1. Identidad, versión de esquema, ámbito y estado válidos; perfiles desconocidos o versiones incompatibles se rechazan.
2. Presencia de todos los parámetros obligatorios para el tipo de estrategia y horizonte.
3. Unidades, moneda, precisión y rangos válidos; porcentajes dentro de [0, 1] y límites positivos donde corresponda.
4. Ningún límite del perfil excede su guarda global; las restricciones agregadas son coherentes entre sí.
5. Objetivos de beneficio separados de límites de riesgo y calculados con una convención de costes explícita.
6. No activar ni evaluar una orden con perfil DISABLED/DRAFT, datos ausentes/obsoletos, exposición no calculable, FX requerido no disponible o estado de riesgo desconocido.
7. La decisión registra perfil/versión, instantánea de cartera, datos usados, controles evaluados y motivos concretos de aceptación/rechazo.

Los cambios de perfil crean una nueva versión; no reescriben la configuración histórica utilizada por señales o decisiones anteriores. Una evaluación en curso conserva la instantánea con la que empezó y debe repetirse si cambia materialmente el estado de cartera o el precio.

#### Valores iniciales y límites de esta decisión

No se fijan porcentajes universales para perfiles «conservador», «equilibrado» o «agresivo» en esta fase: sin estrategia validada, horizonte, metodología de valoración y datos fiables, asignarlos sería arbitrario. Esos nombres podrán ser plantillas de interfaz, pero no tendrán significado cuantitativo implícito.

La primera versión de ejecución debe permanecer bloqueada hasta que se definan y aprueben explícitamente las guardas globales y el perfil aplicable. Los umbrales de liquidez, frescura y desviación se concretarán por mercado/proveedor y horizonte; no se copiará un umbral EOD a una estrategia intradía.

Esta entrega define el contrato de configuración. No implementa todavía el motor de riesgo, sizing, stop-loss, órdenes ni aprobación humana. Esos comportamientos requieren implementación y pruebas específicas siguiendo TDD.


### Evaluación preoperación: primera capa de dominio (IP-14)

`PreTradeRiskEvaluator` es una evaluación pura e independiente que recibe una señal validada, una instantánea versionada de riesgo, una propuesta inerte y una valoración puntual de cartera. Devuelve APPROVED o REJECTED con todos los motivos detectados y conserva el ID/versión del perfil aplicado. APPROVED significa únicamente que esta capa no ha detectado una infracción en los datos recibidos; **no autoriza, crea, reserva ni envía una orden**. La aprobación humana y el orquestador de ejecución siguen siendo pasos posteriores obligatorios.

La primera implementación comprueba:
- vigencia, identidad y ámbito de señal, cartera, instrumento y estrategia; correspondencia BUY/SELL;
- kill switch y estado de sesión;
- frescura de la señal, precio actual y valoración de cartera;
- moneda y desviación de precio frente a la señal y el último precio observado;
- presupuesto de pérdida estimada por operación, exposición por orden, instrumento y cartera;
- pérdida diaria acumulada incluyendo la pérdida estimada de la propuesta, drawdown y frecuencia de órdenes;
- efectivo disponible para BUY, incluidos costes estimados, y cantidad disponible para SELL.

#### Contrato de los datos de entrada

Los importes de patrimonio, efectivo, exposición, nominal, costes y pérdida estimada se expresan en la moneda base del perfil/cartera. El componente que prepara la valoración debe convertirlos previamente con FX validado, incluir en `valuationAsOfEpochMillis` la antigüedad del dato más antiguo necesario (incluido FX), y calcular las exposiciones proyectadas **después** de incorporar la propuesta. No se aceptan importes ausentes ni una pérdida estimada nula. Los valores recibidos no se recalculan a partir del ledger dentro de este evaluador.

#### Límites de esta primera entrega

La implementación IP-16 añade el control por moneda de cotización: el snapshot de cartera debe aportar la exposición proyectada después de la propuesta, agrupada por la moneda del listing y valorada en moneda base mediante FX validado. La política global versionada limita cada grupo como porcentaje del patrimonio. Si falta política, desglose, moneda de la propuesta o algún importe es inválido, la evaluación rechaza la propuesta (fail-closed). La moneda de cotización no representa la exposición económica real del emisor.

La etapa de clase de activo se incorpora en IP-16 etapa 2 mediante una clasificación canónica y verificada, no inferida del ticker o del proveedor de precios. Los controles por sector y la exposición económica por ingresos/geografía del emisor siguen pendientes. Siguen pendientes la conciliación con estado del broker y la validación de calidad/licencia de las fuentes FX. Tampoco persiste decisiones, reserva efectivo, solicita aprobación humana, genera órdenes o interactúa con brokers. Esos controles deberán añadirse antes de habilitar propuestas operables en paper/live. Cualquier integración posterior debe conservar el comportamiento fail-closed y mantener separadas evaluación, aprobación y ejecución.


### IP-16 — exposición por moneda de cotización (etapa 1)

La política `ExposureGuardrails.maxQuoteCurrencyExposurePct` es un límite global obligatorio entre 0 y 1, conservado en `RiskProfileSnapshot`. El estado de cartera aporta `projectedExposureByQuoteCurrencyBaseCurrency`: mapa de moneda ISO de cotización del listing a exposición agregada en moneda base, ya incluyendo la propuesta. El evaluador no realiza conversiones FX ni reconstruye el mapa; corresponde al componente de valoración hacerlo con observaciones FX válidas y temporalmente coherentes.

La comprobación se realiza sobre la clave `proposal.currency`, que representa la moneda de cotización de la propuesta. No se agrupan por moneda base de cartera ni se deduce la moneda del listing desde el ticker. Una política ausente, mapa ausente, clave ausente, clave inválida, importe negativo o exceso del límite provoca REJECTED. La exposición económica real (distribución de ingresos/costes/geografía del emisor) es una dimensión distinta y queda fuera de esta etapa.

#### IP-16 — exposición por clase de activo (etapa 2)

La segunda dimensión utiliza la taxonomía canónica versionada `aportiq-1` (`EQUITY`, `FIXED_INCOME`, `COMMODITY`, `CASH`, `REAL_ESTATE`, `FUND`, `DERIVATIVE`, `CRYPTO_ASSET`). No existe una clase genérica `UNKNOWN`/`OTHER`: una clasificación ausente, incompatible, sin fuente o desactualizada bloquea la evaluación.

La propuesta debe incluir una `VerifiedAssetClassification` emitida a partir de una referencia de instrumentos verificada, con clase, versión de taxonomía, identificador de fuente y fecha de verificación. El snapshot aporta la exposición proyectada después de la propuesta, agregada por todas las clases de la taxonomía y expresada en moneda base mediante valoración/FX coherentes. Se exige el desglose completo: omitir una clase impide descartar concentración oculta y produce REJECTED. Se comprueba el límite de cada clase, no solo el de la clase del instrumento propuesto; una cartera que ya exceda cualquier límite no puede añadir otra operación. Política, clasificación o desglose ausentes y datos inválidos producen REJECTED (fail-closed).

El campo histórico `InstrumentEntity.assetType` es texto libre y no se considera prueba de clasificación canónica. PR #174 añade persistencia Room versionada y selección bitemporal de `VerifiedAssetClassification`, con separación entre `verifiedAtEpochMillis` (cuándo se conoció) y `validFrom/validTo` (cuándo es efectiva). La UI permite confirmar explícitamente una clase por instrumento; esa confirmación se registra como `USER_CONFIRMED` y no se presenta como una referencia oficial independiente. Los métodos `OFFICIAL_DOCUMENT` y `PROVIDER_CROSS_CHECK` exigen una referencia HTTPS. No se realiza backfill de `assetType`: los instrumentos históricos siguen sin clasificación hasta que alguien la confirme o se aporte evidencia verificable. Esta guarda de dominio no crea órdenes ni sustituye aprobación humana.

El test de contrato cubre mapa ausente, exposición excesiva, clave mal formada y exposición dentro del límite. La evidencia de integración queda condicionada al CI del PR correspondiente.


### IP-57 — Identidad explícita de cartera e instrumento

La instantánea `PreTradePortfolioState` incluye un `portfolioId` obligatorio. El evaluador rechaza con `PORTFOLIO_SCOPE_MISMATCH` cuando la valoración pertenece a una cartera distinta del perfil de riesgo, y rechaza identificadores vacíos como estado inválido. Esto impide reutilizar caja, pérdidas o exposiciones de otra cartera aunque la señal y el perfil coincidan.

`VerifiedAssetClassification` incluye un `instrumentId` obligatorio. La clasificación solo puede respaldar la propuesta del mismo instrumento; una discrepancia produce `INSTRUMENT_CLASSIFICATION_SCOPE_MISMATCH`, mientras que identificadores vacíos o metadatos de verificación inválidos producen `INVALID_ASSET_CLASS_CLASSIFICATION`. No se infiere identidad desde ticker o nombre.

La caracterización TDD de estas dos discrepancias está en PR #130. Esta etapa no conecta el evaluador a órdenes ni a brokers. La política de calidad de mercado versionada y con procedencia se trata en una etapa posterior de IP-57.


### IP-57 — Política explícita de calidad de mercado

La resolución de riesgo no crea límites implícitos de spread o liquidez. `RiskProfileSnapshot.marketQualityGuardrails` es nulo salvo que el llamador suministre una política aprobada. La evaluación rechaza si falta esa política.

Cada `MarketQualityGuardrails` conserva `policyId`, versión positiva, `sourceId` del registro/editor de política, `expectedMarketDataSourceId`, spread máximo y volumen medio mínimo. Una política sin identidad, versión, procedencia o umbrales válidos se rechaza.

Cada `MarketQualitySnapshot` declara el proveedor real y `observedAtEpochMillis`. El evaluador rechaza observaciones futuras, sin procedencia, más antiguas que el menor límite de frescura del perfil y de las guardrails globales, y proveedores distintos del permitido por la política. Los valores ausentes, spread negativo, volumen negativo o estado de orden duplicada desconocido siguen bloqueando la evaluación.

La política y las observaciones son entradas inertes de dominio: no hay llamadas a proveedores, broker ni ejecución desde el evaluador. Las capas de aplicación deben resolver y entregar estos datos explícitamente.


### IP-25 — métricas de riesgo para reporting

La sección de riesgo del informe se construye con `PortfolioRiskReportCalculator` y combina una serie de valoraciones históricas con exposiciones puntuales en una misma moneda base. El resultado contiene moneda base, periodo, número de retornos, volatilidad anualizada, drawdown máximo/recuperación y concentración por activo, clase y moneda de cotización.

#### Volatilidad

Se calcula el retorno simple entre cada par de valoraciones consecutivas y la desviación estándar muestral de esos retornos. La anualización multiplica por la raíz cuadrada de `periodsPerYear` (252 por defecto). Se exigen al menos tres valoraciones, es decir, dos retornos. Cada intervalo de observación cuenta como un periodo; la serie debe tener una cadencia coherente con la frecuencia indicada. No se interpolan datos ausentes.

#### Drawdown

El drawdown es la pérdida fraccional desde el máximo histórico observado hasta cada valle. Se devuelve el mayor drawdown, la fecha del máximo, la fecha del valle y la primera fecha posterior en que el patrimonio iguala o supera el máximo. Si no existe caída, las fechas quedan nulas. Si la caída no se ha recuperado al final de la muestra, la fecha y duración de recuperación quedan nulas; no se extrapola.

#### Concentración

Las exposiciones se reciben ya convertidas a moneda base y se agregan por identificador de activo, clase canónica verificada y moneda original de cotización. Cada dimensión devuelve importes, pesos y HHI (suma de pesos al cuadrado). Los activos deben ser únicos, las clasificaciones y divisas obligatorias y el total positivo. El efectivo no se añade automáticamente: debe representarse como exposición explícita si se quiere incluir en HHI.

#### Límites e interpretación

La capa no calcula precios, posiciones, FX ni historial; tampoco infiere clasificaciones a partir del ticker. El llamador debe proporcionar valoraciones completas y exposiciones coherentes, todas en moneda base. La capa de dominio no persiste el histórico: la aplicación consumidora debe aportar una serie histórica consistente. La volatilidad usa Double para la desviación y raíz cuadrada; las agregaciones monetarias y pesos usan BigDecimal. Estas métricas describen la muestra histórica, no predicen pérdidas futuras ni calculan VaR/CVaR, beta o correlaciones.


#### IP-25 — clasificación persistida para reporting

La clasificación se guarda en `instrument_asset_classifications`, vinculada por FK al instrumento y con versión de taxonomía, fuente, método de verificación, referencia probatoria opcional/obligatoria según método, fecha de conocimiento y ventana de validez. La migración 3→4 crea la tabla sin modificar el ledger ni inferir categorías para instrumentos existentes.

La consulta bitemporal solo devuelve clasificaciones conocidas en el instante solicitado y efectivas en la fecha que se está valorando. Si existen afirmaciones incompatibles con el mismo instante de conocimiento y ventanas efectivas solapadas, la escritura se rechaza; si la consulta aún encuentra ambigüedad, también falla de forma cerrada. La reclasificación posterior no altera lo que AportIQ sabía antes de su fecha de verificación.

La pantalla permite al usuario seleccionar una clase canónica y confirmarla explícitamente. Esta confirmación es una anotación manual auditable, no una clasificación automática del proveedor. Los datos no confirmados no se asignan a `OTHER`, ni se deducen de `assetType`. La conexión con la serie histórica de valoraciones y el informe de riesgo end-to-end continúa pendiente.


#### Ensamblado y concentración desde snapshots

`PortfolioRiskReportBuilder` solo acepta snapshots completos que reconcilian patrimonio, efectivo y valor de mercado; requieren una única moneda base, una misma versión de política FX y una cadencia regular. Los precios deben ser RAW, frescos y recibidos no después del instante de valoración. Para cada exposición extranjera no nula debe existir procedencia FX directa o inversa, conocida en ese instante y dentro de la antigüedad máxima configurada (7 días por defecto). Las observaciones FX históricas usadas para convertir transacciones antiguas pueden permanecer en el snapshot, pero no sustituyen a una observación fresca para la exposición actual.

La concentración por activo agrupa las distintas listings del mismo instrumento bajo un único identificador económico. La concentración por moneda de cotización mantiene separadas las divisas de esas listings. El efectivo se representa explícitamente como activo de clase CASH. Las listings se usan para comprobar que cada posición tiene exactamente una observación de mercado, no para contar el mismo instrumento como varios activos.

### Estado de implementación de controles preoperación (IP-16)

El módulo de dominio PreTradeRiskEvaluator ya implementa una evaluación pura y determinista con límites por orden, instrumento, clase de activo, divisa de cotización y cartera; presupuesto de riesgo; pérdida diaria y drawdown; frecuencia; efectivo y cantidad disponible; precio/desviación; frescura de datos y valoración; calidad/spread/liquidez; duplicados; estado de mercado y kill switch. Exige perfil ACTIVE, guardas globales, clasificación de activo verificada y políticas/datos de calidad de mercado explícitos. La ausencia de entradas obligatorias produce rechazo. Su batería de pruebas cubre los límites y sus fronteras.

**Límite importante de integración:** este evaluador todavía no está conectado al flujo de aprobación manual de órdenes paper de la pantalla. La aprobación humana y el PaperBroker tienen sus propias validaciones, pero no equivalen a una decisión positiva de PreTradeRiskEvaluator. Tampoco existe todavía una configuración de aplicación completa y persistida que permita resolver el perfil activo y las políticas globales para cada cartera.

Por tanto, IP-16 permanece abierta. Antes de declarar las guardas obligatorias en la aplicación, hay que persistir/versionar la política global y los perfiles, construir el estado preoperación desde ledger/valoración/cotización verificables, invocar la evaluación tanto al proponer/aprobar como inmediatamente antes del envío y persistir la decisión y sus motivos en la auditoría. Cualquier ruta sin perfil, snapshot o dato necesario debe quedar bloqueada. Esto no habilita ejecución real.
