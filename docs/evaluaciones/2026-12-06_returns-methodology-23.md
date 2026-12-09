# Metodología de rentabilidad TWR y MWR

**Fecha:** 2026-12-06  
**Estado:** integrado en `main` (IP-23 = #23, commit `a300c18`; cobertura ampliada en PR #79 y #100). Vigente en `docs/REPORTING.md`.

## Convenciones

- Todos los importes de cartera y flujos se expresan en una misma moneda de valoración. La conversión FX y el cálculo de patrimonio se resuelven antes de invocar estas métricas.
- Los depósitos son flujos externos positivos desde la perspectiva de la cartera; las retiradas son negativos.
- Los valores de cartera en cada punto de valoración incluyen los flujos externos ocurridos desde el punto anterior.
- TWR mide el rendimiento de la estrategia eliminando el efecto de los flujos externos.
- MWR (XIRR) mide el rendimiento anualizado experimentado por el titular, teniendo en cuenta el importe y la fecha de cada flujo.

## Time-weighted return (TWR)

Se requiere una valoración al inicio y otra al final de cada subperiodo delimitado por flujos externos. Para cada par consecutivo:

\[
r_i = \frac{V_i - F_i}{V_{i-1}} - 1
\]

donde:

- \(V_{i-1}\) es el patrimonio al inicio del subperiodo.
- \(V_i\) es el patrimonio al final, incluyendo los flujos del subperiodo.
- \(F_i\) es la suma firmada de flujos externos del subperiodo: aportaciones positivas y retiradas negativas.

El retorno acumulado se obtiene encadenando subperiodos:

\[
TWR = \prod_i (1+r_i) - 1
\]

Por ello, la API exige que el llamador aporte valoraciones en los límites necesarios; no interpola ni inventa valoraciones intraperiodo. La valoración inicial no puede tener un flujo anterior sin una valoración de apertura.

## Money-weighted return (MWR / XIRR)

Se calcula la tasa anualizada \(r\) que hace cero el valor actual neto de los flujos desde la perspectiva del titular:

\[
0 = \sum_i \frac{C_i}{(1+r)^{(t_i-t_0)/365\text{ días}}}
\]

- Aportaciones: \(C_i < 0\).
- Retiradas: \(C_i > 0\).
- Valor terminal de la cartera: flujo positivo en la fecha de valoración final.
- Convención temporal: días reales divididos por 365 (ACT/365).
- La implementación usa búsqueda por bisección, no depende de una semilla de Newton y devuelve el resultado como BigDecimal.
- Se rechazan series con más de un cambio de signo, ya que pueden producir múltiples raíces y una IRR ambigua. También se rechazan fechas no anteriores a la valoración terminal, importes externos no positivos y series sin inversión y valor terminal positivos.

## Alcance y límites

- TWR y MWR no sustituyen al P&L monetario de PortfolioPerformanceCalculator; son tasas complementarias.
- La calidad de ambas métricas depende de valoraciones fiables y de flujos correctamente fechados.
- TWR requiere valoraciones en cada límite de flujo externo. Sin valoración en esos límites, el cálculo no puede neutralizar correctamente el momento del flujo.
- MWR puede no existir o no ser único para determinadas secuencias de flujos; la implementación inicial falla explícitamente en lugar de escoger una raíz arbitraria.
- Los cálculos de esta capa no descargan precios ni convierten divisas. Reciben importes ya expresados en la misma moneda.

## Casos manuales de referencia

1. **TWR sin flujos:** patrimonio 100 → 130 produce 30%.
2. **TWR con aportación al final del subperiodo:** 100 → 130; después, patrimonio 160 incluyendo una aportación de 30. El segundo subperiodo es 0% y el TWR acumulado es 30%.
3. **TWR con retirada:** patrimonio 100 → 90 incluyendo una retirada de 20. El valor atribuible a inversión es 110 y el retorno del subperiodo es 10%.
4. **MWR simple:** aportar 100 y terminar con 110 exactamente 365 días después produce 10% ACT/365.
5. **MWR con aportación intermedia:** aportar 100 al inicio, otros 100 a mitad de año y terminar con 220 al año produce aproximadamente 13,4% anualizado; la segunda aportación solo permanece invertida medio año.

Las pruebas automatizadas de PortfolioReturnsCalculatorTest materializan estos casos y las validaciones de entrada.
