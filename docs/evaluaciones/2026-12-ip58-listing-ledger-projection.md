# IP-58 — Proyección contable por listing

**Fecha:** 2026-12-07  
**Estado:** Implementación en revisión mediante PR  
**Issue:** #119  
**Dependencia:** Room v3 integrado en PR #133

## Pregunta

¿Cómo mantener posiciones, coste medio y ventas independientes cuando un mismo instrumento económico cotiza en distintos mercados y monedas?

## Decisión

- Añadir `listingId` nullable a `LedgerEvent`.
- Mantener posiciones históricas sin listing bajo su clave legacy `instrumentId`.
- Las posiciones listing-aware se identifican con clave `listing:<listingId>`, manteniendo `instrumentId` como identidad económica y `listingId` como listing negociado.
- Compras, ventas y coste medio se proyectan por listing; no se mezclan cantidades ni costes entre mercados.
- Una venta solo puede reducir la posición del mismo listing.
- Reversiones deben conservar la identidad de listing.
- Depósitos, retiradas y transferencias no pueden referenciar listings.

## Compatibilidad

Los eventos antiguos permanecen con `listingId = null` y mantienen las claves de posición existentes. No se asigna retroactivamente un listing a operaciones históricas.

La persistencia Room ya incorpora `listingId` nullable en v3. La ruta de captura de operaciones de la UI todavía debe migrar a selección explícita de listing antes de retirar la compatibilidad legacy.

## Pruebas

- Mismo instrumento en listings NASDAQ/USD y Tokio/JPY mantiene dos posiciones y costes independientes.
- Venta reduce exclusivamente la posición del listing indicado.
- Venta desde otro listing del mismo instrumento se rechaza.
- Las posiciones legacy conservan la clave `instrumentId` y `listingId = null`.
- Reversión con listing distinto se rechaza.
- Movimientos de efectivo no pueden incluir listing.

## Límites

- El evaluador de riesgo y la valoración todavía deben decidir explícitamente cuándo necesitan identidad económica (`instrumentId`) y cuándo listing (`listingId`).
- La UI y el pipeline de precios aún necesitan adopción del nuevo contrato.
- No se conecta broker ni se habilita ejecución real.
