# IP-58 — Persistencia Room de listings y mappings de proveedor

**Fecha:** 2026-12-07  
**Estado:** Etapa de persistencia en revisión mediante PR  
**Issue:** #119  
**Dependencia:** contrato de dominio integrado en PR #132

## Pregunta

¿Cómo añadir identidad de mercado y mappings externos sin reinterpretar los instrumentos y operaciones históricos?

## Hallazgos

El esquema Room v2 conserva un `InstrumentEntity` legacy con símbolo, moneda y clase de activo, pero no identifica mercado de cotización. Las operaciones de ledger guardan `instrumentId` y moneda, sin listing. La moneda base de cartera no es evidencia válida de la moneda de negociación.

## Decisión

Introducir Room v3 de forma aditiva:

- Tabla `listings`, ligada a `instruments`, con MIC, símbolo local, moneda de negociación, zona horaria, calendario, estado y ventana de vigencia.
- Tabla `provider_instrument_mappings`, ligada a un listing, con proveedor, símbolo externo, vigencia y metadatos de verificación.
- Columna nullable `ledger_events.listingId`, con FK e índice.
- Las filas históricas mantienen `listingId = NULL`; no se generan listings ni mappings por inferencia.
- La validación de nuevas operaciones que incluyen listing exige que pertenezca al instrumento, esté activo/vigente en el instante de la operación y coincida la moneda del evento con `tradingCurrency`.
- Se conserva temporalmente la ruta legacy sin listing para compatibilidad con la UI actual. El siguiente paso debe migrar la UI a selección/creación explícita de listing y después retirar la ruta de alta legacy.

## Migración

`MIGRATION_2_3` crea las tablas nuevas y añade la columna nullable al ledger. No modifica `instruments`, ni reescribe importes, divisas, cantidades, precios o timestamps de las operaciones existentes.

## Pruebas

- Un instrumento admite varios listings con USD y JPY aunque la cartera sea EUR.
- Rechazo de listing para instrumento inexistente.
- Persistencia de mappings solo para listings existentes; un mapping UNVERIFIED se conserva como no verificado.
- Operación BUY con listing conserva su listing y usa su moneda de negociación.
- Rechazo de moneda discordante, instrumento/listing discordante y listing inactivo.
- Migración v1→v2→v3 preserva operaciones históricas y deja listings vacíos/listingId nulo.

## Limitaciones conocidas

- El ledger domain aún proyecta posiciones por `instrumentId`, no por `listingId`. La siguiente etapa debe incorporar listing a `LedgerEvent` y distinguir posiciones/costes por listing sin alterar el comportamiento legacy.
- La UI todavía crea instrumentos usando moneda de cartera. No debe considerarse resuelto el flujo de alta multi-mercado hasta que la UI solicite listing y moneda de negociación.
- El estado VERIFIED y su método de verificación son metadatos declarados; no constituyen autenticación criptográfica del proveedor.

## Criterio de aceptación

CI fast verde, migración Room validada en Robolectric y Android instrumentation, sin backfill especulativo, y sin conectar broker ni ejecución real.
