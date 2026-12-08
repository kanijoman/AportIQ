# Informes y rentabilidad

## Objetivo principal

Determinar si el resultado de una cartera se explica por la estrategia o por la evolución general del mercado. Presentar comparaciones netas, en fechas y moneda coherentes, sin afirmar causalidad ni alfa no demostrado.

## Rentabilidad de cartera

Distinguir:
- P&L realizado y no realizado;
- rentabilidad ponderada por tiempo (TWR), para medir el rendimiento de la cartera independientemente del momento de los flujos externos;
- rentabilidad ponderada por dinero (MWR/IRR), para reflejar la experiencia del titular según importes y fechas;
- dividendos, intereses, comisiones, impuestos y FX.

Las aportaciones y retiradas no son beneficios ni pérdidas de inversión.

## Benchmarks

Elegir referencias coherentes con clase de activo, geografía, divisa, exposición y horizonte. Las carteras diversificadas pueden necesitar benchmark compuesto y pesos versionados. El efectivo y las exposiciones a metales requieren referencias específicas.

## Comparabilidad

Alinear fechas, moneda, tratamiento de dividendos y flujos. Mostrar composición y limitaciones del benchmark. No comparar una cartera en EUR con un índice en USD sin explicar conversión y efecto divisa.

## Métricas de riesgo

El bloque de riesgo se calcula con `PortfolioRiskReportCalculator` y combina métricas temporales y concentración en una única moneda base:

- volatilidad anualizada: desviación estándar **muestral** de retornos simples entre valoraciones consecutivas, multiplicada por la raíz cuadrada de `periodsPerYear` (252 por defecto). Se requieren al menos dos retornos; la frecuencia representa intervalos de observación, no días naturales;
- drawdown máximo: mayor caída fraccional desde un máximo histórico observado hasta un valle posterior. La recuperación es la primera valoración posterior al valle que iguala o supera el máximo previo. Si no se recupera dentro de la muestra, fecha y duración de recuperación son nulas;
- concentración: pesos por activo, clase verificada y moneda de cotización, además del índice HHI (suma de los cuadrados de los pesos) para cada dimensión;
- periodo inicial/final y número de retornos observados se devuelven junto a las métricas. Sin al menos tres valoraciones no se presenta volatilidad.

Las valoraciones deben ser positivas, estar ordenadas y expresadas en la misma moneda base. Las exposiciones deben estar convertidas previamente a esa moneda y contar con identificadores de activo, clasificación verificada y moneda de cotización; el cálculo no infiere clases ni realiza FX. El efectivo solo se incluye en concentración si el llamador lo aporta explícitamente como una exposición identificada. No se debe mezclar valoraciones incompletas, precios stale ni exposiciones parciales.

La volatilidad anualizada presupone una cadencia coherente: cada intervalo consecutivo representa un periodo de la frecuencia indicada. El resultado depende del periodo y del tamaño de muestra; no es una predicción ni una medida de pérdida máxima futura. HHI cercano a 1 indica concentración elevada; cercano a 0, mayor dispersión. Los porcentajes se expresan como fracciones decimales (por ejemplo, `0.2` = 20%).

## Informes

Resumen por cartera y global autorizado, movimientos, costes, rendimiento frente a benchmark y riesgos. Respetar separación de titulares y permisos; no filtrar información de una cartera a otra.


### Clasificación de activos (IP-25)

La concentración por clase solo se calcula con `VerifiedAssetClassification` persistida y compatible con la versión de taxonomía `aportiq-1`. La confirmación manual queda identificada como `USER_CONFIRMED`; no equivale a una referencia oficial de emisor/proveedor. Las referencias oficiales y los contrastes de proveedor requieren evidencia HTTPS.

La clasificación es bitemporal: `verifiedAtEpochMillis` indica cuándo AportIQ conoció la afirmación y `validFromEpochMillis/validToEpochMillis` cuándo resulta efectiva. La selección histórica debe fijar ambos instantes. No se convierten automáticamente los valores antiguos de `InstrumentEntity.assetType`; un instrumento sin clasificación verificada deja incompleta la concentración por clase y debe mostrarse como no disponible, nunca como `OTHER`.


### Ensamblado de riesgo y flujos externos

`PortfolioPerformanceSnapshot` incluye el desglose de valor de mercado por instrumento/listing y el efectivo por moneda original, todo convertido a moneda base con las mismas selecciones FX usadas para el patrimonio. La suma de cada desglose debe reconciliar exactamente con `marketValueBase` y `cashValueBase`.

`PortfolioRiskReportBuilder` requiere snapshots completos, en una moneda base y con la misma versión de política FX, timestamps crecientes y cadencia regular. Comprueba que cada listing mantenida tiene exactamente una observación RAW y que la recepción no es posterior al instante de valoración. Las exposiciones extranjeras no nulas requieren FX directo o inverso fresco y conocido en ese instante; las observaciones históricas de FX usadas para contabilizar transacciones anteriores no satisfacen esa comprobación por sí solas.

El riesgo se calcula con retornos subperiódicos ajustados por los flujos externos. El flujo de cada intervalo es la diferencia entre los acumulados `externalFlowsBase` de dos snapshots consecutivos; el primer snapshot no tiene flujo previo. Volatilidad usa la desviación estándar muestral de retornos TWR y drawdown se mide sobre el índice de riqueza TWR enlazado geométricamente. Los intervalos deben ser regulares para que `periodsPerYear` tenga sentido.

La concentración por activo agrupa varias listings del mismo instrumento; la concentración por moneda conserva la moneda de cotización de cada listing. El efectivo se incluye como exposición explícita de clase CASH. Si faltan precios, FX, clasificación o reconciliación, el builder rechaza el informe completo en lugar de producir concentraciones parciales.
