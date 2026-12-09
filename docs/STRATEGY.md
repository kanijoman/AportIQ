# Estrategias y señales (para Claude)

Objetivo de inversión, contrato de señal y método acordado para aprobar estrategias; el motor histórico está en [BACKTESTING.md](BACKTESTING.md), los controles en [RISK.md](RISK.md), la ejecución en [EXECUTION.md](EXECUTION.md) y los benchmarks en [REPORTING.md](REPORTING.md).

## Mapa del documento

- Estado y principios -> qué existe hoy y la frontera entre señal, riesgo y ejecución
- Objetivo -> qué debe conseguir una estrategia para considerarse útil
- Contexto de evaluación -> entrada versionada `StrategyEvaluationContext`
- Señal -> salida versionada `StrategySignal`, confianza y caducidad
- Validación y evolución del contrato -> validadores estructurales y cambios de esquema
- Método de validación y criterio de aprobación -> DSR, bootstrap por bloques y SPA fijados de antemano
- Baselines y estrategias candidatas -> contra qué se compara y qué se va a evaluar
- Evidencia por propuesta -> información estadística que acompañará cada propuesta (planificada)
- Versionado y reproducibilidad -> qué debe poder reconstruirse
- Límites conocidos -> lo que falta o no está conectado

## Estado y principios

- No hay ninguna estrategia implementada ni validada. Existen el contrato de señal (`core/domain/src/main/kotlin/com/aportiq/core/domain/StrategySignal.kt`) y una hipótesis sin validar.
- Una estrategia transforma datos observados y estado de cartera en señales explicables. No conoce credenciales, no dimensiona, no aprueba y no envía órdenes.
- Una señal **no es una orden** ni autoriza operar. Quedan fuera de ella, y aguas abajo: tamaño de posición, reserva de efectivo, límites de riesgo, idoneidad, aprobación humana, broker, tipo de orden, envío, fills, costes estimados y resultado de controles. Así una estrategia no puede saltarse los controles.
- Aprendizaje automático descartado inicialmente.

## Objetivo

- Batir al mercado: rentabilidad en exceso frente al benchmark de la cartera, neta de costes reales y medida fuera de muestra.
- La investigación se hará en Kotlin, en un futuro módulo JVM `:tools:backtest-cli` que reutilice el motor de `:core:domain` (no existe aún, #263; épica #270).
- Si ninguna estrategia supera el criterio de aprobación, el producto se reorienta a gestión de riesgo y asignación.

## Contexto de evaluación

`StrategyEvaluationContext` (esquema 1, `CURRENT_SCHEMA_VERSION = 1`), inmutable:

- IDs de evaluación, cartera e instrumento.
- Instante de evaluación y horizonte `SignalHorizon`: `INTRADAY`, `END_OF_DAY` o `POSITION`.
- Precio de referencia, moneda ISO de tres letras en mayúsculas e instante de observación del precio.
- `dataAvailableThroughEpochMillis`: último instante hasta el que la entrada se declara disponible.
- Una o más `StrategyInput` normalizadas: feature, valor decimal, unidad, fuente e instante de observación.
- Todos los instantes en epoch ms. Precio y entradas ≤ límite de disponibilidad ≤ instante de evaluación. No hay umbral universal de frescura: depende de estrategia y horizonte y lo decide la estrategia o una política posterior.

## Señal

`StrategySignal` (esquema 1, `CURRENT_SCHEMA_VERSION = 1`), inmutable:

- IDs de señal y de evaluación (`evaluationId` enlaza con su contexto), cartera e instrumento.
- Acción `BUY`, `SELL` o `HOLD`; estrategia y versión; horizonte.
- Instante de generación y fin de validez, estrictamente posterior a la generación.
- Precio de referencia, moneda e instante de observación, no posterior a la generación.
- Justificación legible, uno o más supuestos, una o más evidencias (`SignalEvidence`: feature, valor, unidad, fuente, instante y explicación, nunca posteriores a la generación) y una o más condiciones de invalidación (`SignalInvalidation`: condición, descripción, umbral y unidad).
- `confidence` opcional entre 0 y 1. Es una puntuación de la estrategia, **no una probabilidad calibrada**, salvo que la estrategia documente y valide esa interpretación (ver *Evidencia por propuesta*).
- La evidencia de la señal explica los factores decisivos; el contexto conserva el conjunto completo de entradas.
- Una caída frente al coste medio no basta por sí sola para justificar BUY; puede ser una feature más.

## Validación y evolución del contrato

- `StrategyEvaluationContextValidator` y `StrategySignalValidator` comprueban versión de esquema, campos obligatorios, orden temporal, precio positivo, formato de moneda, listas no vacías (entradas, evidencias, supuestos, invalidaciones) y rango de la confianza. Fallan con `StrategySignalContractException`.
- Son validaciones estructurales: no juzgan la calidad de la estrategia, la política de frescura, la idoneidad para la cartera ni la autorización de la operación.
- Cambios incompatibles de campos o semántica exigen nueva versión de esquema y decisión explícita de compatibilidad o migración; nunca reinterpretar campos existentes.
- Los consumidores rechazan versiones no soportadas y señales caducadas, conservan contexto, versión de estrategia y evidencia completa, y la capa de riesgo y aprobación vuelve a comprobar precios, estado de cartera, sesión y controles antes de proponer o enviar.

## Método de validación y criterio de aprobación

Método acordado el 09/12/2026; no está implementado.

- Criterios fijados **antes** de ver resultados y registrados en `docs/evaluaciones/`.
- Medida: serie de exceso de rentabilidad fuera de muestra frente al benchmark de la cartera, neta de costes reales, con walk-forward y datos point-in-time ([BACKTESTING.md](BACKTESTING.md)).
- Se cuentan **todas** las variantes probadas (parámetros, universos, horizontes), incluidas las descartadas.
- Una estrategia se aprueba solo si cumple a la vez:
  - Deflated Sharpe Ratio ≥ 0,95 sobre el exceso OOS, con el número de variantes probadas.
  - Límite inferior del intervalo de confianza al 95 % por block bootstrap del exceso anualizado > 0.
  - Test SPA de Hansen con p < 0,05 frente al benchmark, contando todas las variantes probadas.
- Si ninguna lo cumple: documentar el resultado negativo y reorientar a riesgo y asignación. **Nunca relajar los criterios.**
- Aprobar una estrategia no autoriza paper ni real; eso es una decisión aparte ([EXECUTION.md](EXECUTION.md)).

## Baselines y estrategias candidatas

- Baselines: buy & hold; cartera equiponderada con rebalanceo periódico; aportaciones periódicas (DCA).
- Candidatas:
  - Momentum transversal entre ETFs de región, sector y metales.
  - Momentum de serie temporal / seguimiento de tendencia.
  - Reversión a la media de corto plazo, como contraste.
  - Hipótesis «comprar tras caídas frente al coste medio» (y vender cuando el beneficio esperado supere costes y un objetivo configurable). **No validada**: el coste medio del titular no mide valor ni oportunidad y puede inducir a promediar a la baja en activos deteriorados.
- Ninguna está implementada; todas pasan por el mismo criterio.

## Evidencia por propuesta

Planificado para acompañar cada propuesta generada por una estrategia aprobada:

- Distribución OOS de la rentabilidad futura al horizonte de la señal, condicionada a señales similares.
- VaR y Expected Shortfall de la posición propuesta.
- Calibración de `confidence` con Brier score y diagrama de fiabilidad; solo calibrada puede presentarse como probabilidad.

## Versionado y reproducibilidad

- Cualquier cambio de reglas o parámetros genera una nueva versión de estrategia.
- Cada señal y cada backtest deben poder reconstruirse con código, parámetros, dataset sellado y versión exactos; los experimentos se persisten con `strategyId`, `strategyVersion` y fingerprint de configuración ([BACKTESTING.md](BACKTESTING.md)).

## Límites conocidos

- `StrategySignalValidator` solo se usa dentro de `PreTradeRiskEvaluator`; el evaluador ya filtra las propuestas paper (#288), pero todas son `MANUAL`: ninguna estrategia genera señales todavía.
- No existen generadores de señales, baselines, `:tools:backtest-cli` ni cálculo de DSR, bootstrap o SPA (#263–#269).
