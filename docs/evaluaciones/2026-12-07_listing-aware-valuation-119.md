# Valoración de cartera por listing (IP-58, #119)

**Fecha:** 2026-12-07  
**Estado:** integrado en `main` (PR #138; cobertura posterior en PR #140).

## Hallazgo

La proyección del ledger ya conserva posiciones separadas por `listingId`, pero el cálculo de rendimiento agrupaba cantidades y costes por cuenta e instrumento, sin distinguir listing. Además, `MarketPriceObservation` identificaba instrumento y moneda, por lo que no podía representar precios distintos del mismo instrumento económico en dos mercados.

Esto provocaba dos riesgos:
- mezclar el coste medio de dos listings al calcular el P&L realizado;
- no poder elegir ni conservar por separado el precio de cada listing durante la valoración.

## Decisión

- Añadir `listingId` nullable a `MarketPriceObservation`. Null queda reservado para observaciones históricas sin atribución verificable; no se hace backfill.
- Identificar las cantidades y el coste base por cuenta + instrumento + listing.
- Seleccionar el precio por instrumento + listing + moneda, respetando los límites `observedAt`, `receivedAt`, frescura y base RAW.
- Conservar en `marketDataUsed` una observación por listing, sin colapsar dos listings del mismo instrumento.
- Ampliar la identidad persistida de precios con listingId. La migración Room 1→2 asigna el valor legacy vacío a filas existentes; no inventa listings.
- Consultar revisiones point-in-time por listing, de modo que una revisión de un mercado no oculte la observación de otro listing.

## Ajuste tras CI inicial

El primer CI completo encontró un error de compilación Kotlin al validar el identificador nullable entre módulos. Se corrigió capturando la propiedad en una variable local antes de comprobarla. La ejecución posterior validó el head actualizado antes de integrar PR #138.

## TDD y validación

Los tests de valoración se añadieron antes de la implementación:
- dos listings del mismo instrumento con precios distintos se valoran por separado;
- vender en un listing consume solo su cantidad y coste medio;
- las observaciones usadas conservan ambos listingId.

También se cubren:
- round-trip de listingId en Room;
- coexistencia de observaciones para dos listings con igual instrumento, proveedor y timestamp;
- migración de filas legacy sin listing, preservando instrumento, precio y procedencia.

No se afirma RED observado para el commit de tests: el workflow no se inició para el primer commit test-only. La ejecución CI se valida sobre el head que contiene tests e implementación.

## Límites pendientes (en la fecha del estudio)

> Nota 2026-12-09: la resolución de mappings verificados por listing, el adaptador EOD (EODHD) y la integración con snapshots/reporting se completaron después (PR #141, #142, #168, #178). El estado vigente está en `docs/DATA_SOURCES.md` y `docs/REPORTING.md`.

- La sincronización aún recibe un conjunto de instrumentIds y no resuelve mappings de proveedor a listing por sí misma.
- No hay adaptador EOD real que descargue barras usando mappings verificados.
- La selección de precios entre varios proveedores, calidad, sesión y equivalencia de price basis debe resolverse en una política explícita antes de habilitar valoración de producción.
- Los instrumentos y operaciones históricos sin listing continúan en el bucket legacy y solo pueden usar observaciones también legacy.
- No se conecta broker ni se habilita ejecución de órdenes.

## Siguiente trabajo

1. Validar CI y la migración Room.
2. Completar la resolución de mappings verificados y requests por listing.
3. Añadir selección determinista de observaciones de mercado con política de calidad/proveedor y tests point-in-time.
4. Integrar la valoración por listing con el flujo de snapshot/reporting.

<!-- CI trigger commit -->


## Cobertura retrospectiva posterior (PR #140)

Se añaden pruebas que aseguran que una posición de un listing no puede heredar el precio de otro listing y que una posición histórica sin listing no puede usar precios atribuidos a un listing. Este lote es cobertura posterior, no se presenta como TDD de la implementación original.
