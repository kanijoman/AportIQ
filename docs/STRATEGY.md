# Estrategias y señales

## Principio

Una estrategia transforma datos observados y estado de cartera en señales explicables. No debe conocer credenciales ni enviar órdenes. Sus resultados pasan siempre por controles de riesgo independientes.

## Hipótesis iniciales

Se ha planteado explorar compras tras caídas respecto al coste medio y ventas cuando el beneficio esperado supere costes y objetivo configurable. Esto **no es una estrategia validada**. El coste medio del titular no es por sí mismo una medida de valor razonable ni de oportunidad: puede inducir a promediar a la baja en activos deteriorados.

Toda señal deberá combinar, según se valide, contexto de mercado, tendencia, volatilidad, liquidez, fundamentales u otras características con horizonte explícito.

## Contrato de señal

Como mínimo:
- instrumento, cartera y sentido (compra/venta/espera);
- estrategia y versión;
- timestamp y horizonte;
- datos y features usados, con fuentes;
- precio observado y frescura;
- evidencia a favor/en contra y nivel de confianza calibrado;
- condiciones de invalidación;
- objetivo y riesgo propuestos;
- estimación de spread, comisiones, FX y slippage;
- resultado de controles y razón de bloqueo.

## Evaluación

Comparar con baselines sencillos y benchmarks adecuados. Separar desarrollo, validación y test fuera de muestra; usar walk-forward cuando corresponda. Incluir operaciones no ejecutadas, costes y turnover. No seleccionar estrategias por rentabilidad bruta aislada.

## Versionado

Cambios en reglas o parámetros generan una nueva versión de estrategia. Cada señal y cada backtest deben poder reconstruirse con el código, parámetros y dataset exactos.
