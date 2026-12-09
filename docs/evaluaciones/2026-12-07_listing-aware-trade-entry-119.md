# IP-58 (#119) — Alta y registro de operaciones con listing explícito

**Fecha:** 2026-12-07  
**Estado:** integrado en `main` (PR #135).  
**Épica:** #119  
**Dependencia:** Room v3 y proyección por listing (PR #133 y #134)

## Objetivo

Eliminar de la captura de operaciones nuevas la inferencia de moneda/listing desde el símbolo o la moneda base de cartera.

## Cambios

- La UI presenta instrumentos económicos y sus listings registrados.
- El alta inicial crea el instrumento y su primer listing de forma atómica.
- Se pueden añadir listings adicionales al mismo instrumento con MIC, símbolo local, divisa de negociación, zona horaria IANA y calendario explícitos.
- BUY/SELL exige seleccionar un listing concreto.
- La moneda del evento BUY/SELL procede de `Listing.tradingCurrency`; nunca de `Portfolio.baseCurrency`.
- Depósitos, retiradas y transferencias entre cuentas permiten especificar la divisa del efectivo, para financiar operaciones en otra moneda dentro de una cartera con distinta moneda base.
- La proyección presenta la identidad económica, listing y moneda de cada posición.
- Los listings se validan en dominio y persistencia; el DAO rechaza listings no vigentes/no activos y moneda discordante.

## Compatibilidad

- Operaciones históricas con `listingId = NULL` se mantienen sin backfill.
- Se conserva temporalmente `getOrCreateInstrument(symbol, currency)` para otros callers legacy, pero la UI ya no lo utiliza para crear operaciones.
- El campo `InstrumentEntity.currency` queda como metadata legacy del primer listing y no se utiliza para validar operaciones listing-aware. La fuente de verdad de moneda negociada es `Listing.tradingCurrency`.
- No se introduce búsqueda automática de instrumentos, MICs ni mappings externos.

## Pruebas

- Creación atómica de instrumento y primer listing.
- Un instrumento económico admite listings USD y JPY.
- Rechazo de instrumento/listing con IDs discordantes sin persistencia parcial.
- Compra USD con cartera EUR usando listing explícito.
- Validación existente del repositorio para vigencia, estado, instrumento y moneda del listing.

## Límites

- El alta exige que el usuario conozca y aporte MIC, calendario y zona horaria; no se infieren ni se consultan catálogos externos.
- El pipeline de precios aún debe consumir listings y mappings verificados.
- La UI actual sigue concentrada en `MainActivity`; una extracción a ViewModel/casos de uso se abordará en el lote IP-60.
- No hay conexión a broker ni ejecución real.
