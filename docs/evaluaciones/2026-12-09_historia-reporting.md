# Historia de REPORTING.md (archivo)

Historia archivada: contenido de `docs/REPORTING.md` hasta el 09/12/2026 (plan y secciones por issue), sustituido por el estado vigente en [REPORTING.md](../REPORTING.md); no describe el estado actual. Equivalencias: IP-22 = #22, IP-25 = #25, IP-26 = #26, IP-52 = #78. PR de referencia: #171 (benchmark), #172 (métricas de riesgo), #174 (clasificación), #176 (exposiciones), #178/#179 (snapshots), #180 (selección de benchmark), #181 (informes periódicos y CSV).

## Texto archivado

### Objetivo principal

Determinar si el resultado de una cartera se explica por la estrategia o por la evolución general del mercado. Presentar comparaciones netas, en fechas y moneda coherentes, sin afirmar causalidad ni alfa no demostrado.

### Rentabilidad de cartera

Distinguir:
- P&L realizado y no realizado;
- rentabilidad ponderada por tiempo (TWR), para medir el rendimiento de la cartera independientemente del momento de los flujos externos;
- rentabilidad ponderada por dinero (MWR/IRR), para reflejar la experiencia del titular según importes y fechas;
- dividendos, intereses, comisiones, impuestos y FX.

Las aportaciones y retiradas no son beneficios ni pérdidas de inversión.

### Benchmarks

Elegir referencias coherentes con clase de activo, geografía, divisa, exposición y horizonte. Las carteras diversificadas pueden necesitar benchmark compuesto y pesos versionados. El efectivo y las exposiciones a metales requieren referencias específicas.

### Política de selección y versionado de benchmarks (IP-22)

La selección se realiza mediante `BenchmarkSelectionPolicySelector` a partir de exposiciones completas de cartera y una política inmutable:

- Cada exposición aporta clase de activo canónica, región geográfica explícita, base geográfica, fuente y fecha desde la que esa asignación era conocida, divisa de cotización y valor ya convertido a la moneda base.
- La base geográfica no se infiere: puede representar mercado de cotización, domicilio del emisor, exposición de ingresos, mercado de la materia prima, área monetaria del efectivo o una asignación manual. Una misma etiqueta regional con bases distintas no se considera equivalente.
- Para activos distintos de efectivo se exige `VerifiedAssetClassification` del mismo instrumento, compatible con `aportiq-1`, conocida y efectiva al inicio del periodo comparado. El efectivo se declara como clase `CASH` y necesita su propia referencia explícita.
- La referencia debe coincidir exactamente por clase, base geográfica, región, divisa y horizonte. No hay fallback a un índice global, a la divisa base, a otro horizonte ni a un ETF/ETP por el mero hecho de replicar un índice. Si falta una referencia, se rechaza la selección completa.
- Las referencias conservan un identificador de serie neutral al proveedor y su variante `PRICE_RETURN`, `TOTAL_RETURN` o `NET_RETURN`. La disponibilidad de la serie, sus derechos de uso y la equivalencia de metodología deben verificarse aparte.
- El peso de cada componente es el valor de las exposiciones que representa dividido por el valor total de cartera; varias exposiciones que usan la misma referencia se agregan. Los pesos se ordenan de forma determinista y suman exactamente 1. La composición resultante aplica esos pesos objetivo a cada periodo de retorno del benchmark compuesto.
- La selección debe fijarse al comienzo del periodo de comparación, no reconstruirse con posiciones de su fecha final. La política define un horizonte explícito (`SHORT_TERM`, `MEDIUM_TERM` o `LONG_TERM`); su rango temporal concreto debe documentarse en la configuración usada.

La versión de `BenchmarkDefinition` incorpora la versión de política, el instante de selección y una huella SHA-256 de las exposiciones, clasificaciones, referencias, variantes y pesos. Por tanto, un cambio de composición o de política genera una identidad distinta y no modifica silenciosamente el benchmark de una comparación histórica. `BenchmarkComparisonResult` conserva esa versión. La selección exige valores en moneda base ya reconciliados: no realiza conversiones FX ni completa datos ausentes.

Las referencias de efectivo deben representar una alternativa monetaria adecuada a su divisa y horizonte; las de metales/materias primas deben representar explícitamente la exposición elegida. No se asigna retorno cero al efectivo ni se presupone que una serie LBMA u otra referencia esté licenciada o disponible. La validación autenticada de series, variantes, símbolos y licencias de EODHD/Twelve Data sigue en IP-52 (#78).

### Comparabilidad

Alinear fechas, moneda, tratamiento de dividendos y flujos. Mostrar composición y limitaciones del benchmark. No comparar una cartera en EUR con un índice en USD sin explicar conversión y efecto divisa.

### Métricas de riesgo

El bloque de riesgo se calcula con `PortfolioRiskReportCalculator` y combina métricas temporales y concentración en una única moneda base:

- volatilidad anualizada: desviación estándar **muestral** de retornos simples entre valoraciones consecutivas, multiplicada por la raíz cuadrada de `periodsPerYear` (252 por defecto). Se requieren al menos dos retornos; la frecuencia representa intervalos de observación, no días naturales;
- drawdown máximo: mayor caída fraccional desde un máximo histórico observado hasta un valle posterior. La recuperación es la primera valoración posterior al valle que iguala o supera el máximo previo. Si no se recupera dentro de la muestra, fecha y duración de recuperación son nulas;
- concentración: pesos por activo, clase verificada y moneda de cotización, además del índice HHI (suma de los cuadrados de los pesos) para cada dimensión;
- periodo inicial/final y número de retornos observados se devuelven junto a las métricas. Sin al menos tres valoraciones no se presenta volatilidad.

Las valoraciones deben ser positivas, estar ordenadas y expresadas en la misma moneda base. Las exposiciones deben estar convertidas previamente a esa moneda y contar con identificadores de activo, clasificación verificada y moneda de cotización; el cálculo no infiere clases ni realiza FX. El efectivo solo se incluye en concentración si el llamador lo aporta explícitamente como una exposición identificada. No se debe mezclar valoraciones incompletas, precios stale ni exposiciones parciales.

La volatilidad anualizada presupone una cadencia coherente: cada intervalo consecutivo representa un periodo de la frecuencia indicada. El resultado depende del periodo y del tamaño de muestra; no es una predicción ni una medida de pérdida máxima futura. HHI cercano a 1 indica concentración elevada; cercano a 0, mayor dispersión. Los porcentajes se expresan como fracciones decimales (por ejemplo, `0.2` = 20%).

### Informes periódicos por cartera y globales (IP-26)

`PortfolioPeriodicReportCalculator` genera un informe para una sola cartera. Requiere al menos dos snapshots completos y verificables que coincidan exactamente con los límites del periodo; calcula TWR a partir de las valoraciones y de las diferencias entre los flujos externos acumulados de snapshots consecutivos. El ledger se obtiene mediante una consulta acotada al `portfolioId` seleccionado y se verifica su digest point-in-time antes de usarlo.

El informe incluye patrimonio inicial/final, TWR, depósitos y retiradas netos por moneda original, comisiones de BUY/SELL por moneda original y recuento de operaciones. Los movimientos entre cuentas se muestran como operaciones pero no se consideran aportaciones/retiros del titular. Las parejas de evento y reversión ordinaria se excluyen de los totales del periodo. No se convierte ni suma efectivo/comisiones de monedas distintas sin una valoración FX específica.

`PortfolioPeriodicReportCollectionCalculator` genera el informe global como una colección de informes independientes, con el mismo periodo y orden determinista por cartera. No consolida patrimonio ni flujos entre carteras: sus monedas base y titulares pueden diferir. La app alinea por fechas de calendario UTC comunes, no por milisegundos exactos de captura (WorkManager puede capturar cada cartera con segundos de diferencia); cada cartera conserva sus timestamps reales. Si no existen al menos dos fechas comunes o alguna cartera no tiene snapshots, el informe global se rechaza completo. El CSV conserva `portfolio_id`, nombre y moneda en cada fila; no incluye un total global ficticio.

La exportación CSV incluye patrimonio, TWR, flujos, comisiones, operaciones y, cuando se dispone de ellos, benchmark y métricas de riesgo. El CSV se comparte mediante el mecanismo estándar de Android; no se guarda en una ubicación pública ni se sube a un servicio remoto. El informe de riesgo se adjunta solo cuando el histórico supera sus validaciones point-in-time y de cobertura. El informe de benchmark queda indicado como no disponible en la app hasta persistir y enlazar series de índice verificadas con las fechas del periodo; la política de composición IP-22 por sí sola no inventa rendimientos ni series.

El cálculo TWR requiere que las valoraciones inicial/final estén expresadas en la moneda base y que el primer snapshot no incluya flujo previo. Flujos y comisiones se presentan en sus monedas originales; no se comparan directamente con el patrimonio base ni se convierten implícitamente. Un informe global nunca mezcla ni agrega importes de divisas distintas.

### Informes

Resumen por cartera y global autorizado, movimientos, costes, rendimiento frente a benchmark y riesgos. Respetar separación de titulares y permisos; no filtrar información de una cartera a otra.


#### Clasificación de activos (IP-25)

La concentración por clase solo se calcula con `VerifiedAssetClassification` persistida y compatible con la versión de taxonomía `aportiq-1`. La confirmación manual queda identificada como `USER_CONFIRMED`; no equivale a una referencia oficial de emisor/proveedor. Las referencias oficiales y los contrastes de proveedor requieren evidencia HTTPS.

La clasificación es bitemporal: `verifiedAtEpochMillis` indica cuándo AportIQ conoció la afirmación y `validFromEpochMillis/validToEpochMillis` cuándo resulta efectiva. La selección histórica debe fijar ambos instantes. No se convierten automáticamente los valores antiguos de `InstrumentEntity.assetType`; un instrumento sin clasificación verificada deja incompleta la concentración por clase y debe mostrarse como no disponible, nunca como `OTHER`.


#### Ensamblado de riesgo y flujos externos

`PortfolioPerformanceSnapshot` incluye el desglose de valor de mercado por instrumento/listing y el efectivo por moneda original, todo convertido a moneda base con las mismas selecciones FX usadas para el patrimonio. La suma de cada desglose debe reconciliar exactamente con `marketValueBase` y `cashValueBase`.

`PortfolioRiskReportBuilder` requiere snapshots completos, en una moneda base y con la misma versión de política FX, timestamps crecientes y cadencia regular. Comprueba que cada listing mantenida tiene exactamente una observación RAW y que la recepción no es posterior al instante de valoración. Las exposiciones extranjeras no nulas requieren FX directo o inverso fresco y conocido en ese instante; las observaciones históricas de FX usadas para contabilizar transacciones anteriores no satisfacen esa comprobación por sí solas.

El riesgo se calcula con retornos subperiódicos ajustados por los flujos externos. El flujo de cada intervalo es la diferencia entre los acumulados `externalFlowsBase` de dos snapshots consecutivos; el primer snapshot no tiene flujo previo. Volatilidad usa la desviación estándar muestral de retornos TWR y drawdown se mide sobre el índice de riqueza TWR enlazado geométricamente. Los intervalos deben ser regulares para que `periodsPerYear` tenga sentido.

La concentración por activo agrupa varias listings del mismo instrumento; la concentración por moneda conserva la moneda de cotización de cada listing. El efectivo se incluye como exposición explícita de clase CASH. Si faltan precios, FX, clasificación o reconciliación, el builder rechaza el informe completo en lugar de producir concentraciones parciales.


#### Captura diaria e histórico point-in-time (IP-25 / #177)

La app captura un snapshot por cartera y fecha de calendario UTC mediante un trabajo periódico único de WorkManager (24 horas y ventana flexible de 6 horas, sin requisito de conectividad; usa los datos locales disponibles). Es una ejecución best-effort, no un reloj exacto ni una señal de cierre común a todas las bolsas. La política incluye sábados, domingos y festivos: se conserva la última observación RAW elegible dentro de siete días naturales, siempre que tanto su timestamp de mercado como el de recepción sean anteriores o iguales al instante de valoración. Si falta un precio o FX requerido, o una posición no tiene clasificación canónica verificada que sea efectiva y conocida en el instante de valoración, la captura de esa cartera se omite íntegramente; no se rellena con datos recibidos después ni se guarda un snapshot parcial. Una fecha ya capturada es inmutable y no se sobrescribe.

Cada fila conserva los totales reconciliados, flujos externos acumulados, política FX, fecha de valoración/captura, límite de frescura y digest SHA-256 de ledger point-in-time + payload. Al construir el informe se recalcula contra el ledger actual filtrado por la fecha efectiva; un evento retroactivo añadido después invalida la procedencia y bloquea el informe. El payload APORTIQ-PERFORMANCE-V1 conserva sin pérdida los importes BigDecimal, exposiciones por instrumento/listing y efectivo por moneda, precios RAW usados y observaciones FX usadas, incluyendo fuente, tipo y timestamps de observación y recepción. El payload es versionado; una versión desconocida o corrupta invalida el snapshot. La persistencia del agregado y del payload se realiza en una sola transacción Room.

La pantalla solo presenta métricas si existen al menos tres snapshots completos, el último no supera 36 horas de antigüedad, la cadencia es regular, la política/base son consistentes y el builder puede validar precios, FX y clasificación bitemporal. Si no, muestra histórico insuficiente o la causa de cobertura y no calcula métricas parciales. Para este histórico de calendario diario se anualiza con 365 periodos/año, incluidos fines de semana y festivos. WorkManager no garantiza ejecución exacta: el builder admite una variación máxima del 25% entre intervalos consecutivos (ventana compatible con la flexibilidad del trabajo); saltos mayores invalidan la cobertura y no se anualizan.
