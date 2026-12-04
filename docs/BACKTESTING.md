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
