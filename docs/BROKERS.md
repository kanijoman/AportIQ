# Brokers e integraciones (para Claude)

Contrato neutral de broker, implementaciones existentes y estado de la investigación de brokers; el ciclo de órdenes y el simulador paper están en [EXECUTION.md](EXECUTION.md), la seguridad y los secretos en [OPERATIONS.md](OPERATIONS.md) y las decisiones en [DECISIONS.md](DECISIONS.md).

## Mapa del documento

- Contrato BrokerPort -> operaciones, tipos, estados, errores e idempotencia del puerto
- Implementaciones -> PaperBroker (producto) y FakeBroker (pruebas)
- Investigación de brokers -> Trade Republic primero, alternativas y criterios de evaluación
- Reglas para futuras integraciones -> requisitos de cualquier adaptador real

## Contrato BrokerPort

`BrokerPort` (`core/domain/src/main/kotlin/com/aportiq/core/domain/BrokerPort.kt`) es la frontera neutral del dominio: sin SDKs, URLs, autenticación ni modelos propietarios.

- Operaciones `suspend`: capacidades, cuentas, snapshot de cuenta (saldos y posiciones), órdenes (filtrables por estado), búsqueda por `clientOrderId`, envío, cancelación, reemplazo de precio límite, ejecuciones y conciliación.
- `BrokerCapabilities`: `paperTrading`, `liveTrading`, soporte de MARKET/LIMIT/STOP, fracciones, reemplazo, TIF, monedas y mercados. Consultarlas antes de ofrecer una operación; no inferir soporte del tipo de orden.
- `BrokerOrderRequest`: `clientOrderId` generado por AportIQ, cuenta, instrumento canónico, lado BUY/SELL, tipo MARKET/LIMIT/STOP, cantidad positiva, límite solo en LIMIT, stop solo en STOP, moneda ISO y TIF (DAY, GTC, IOC, FOK).
- Estados: `PENDING_SUBMISSION`, `ACCEPTED`, `PARTIALLY_FILLED`, `FILLED`, `PENDING_CANCEL`, `CANCELLED`, `REJECTED`, `EXPIRED`, `UNKNOWN`. Aceptación ≠ ejecución.
- Resultados explícitos: envío `Accepted`/`Rejected`/`Unknown`; cancelación `Cancelled`/`Rejected`/`Unknown`; reemplazo `Replaced`/`Rejected`. `Unknown` significa que la orden pudo llegar: consultar por `clientOrderId` antes de cualquier reenvío.
- Errores tipados (`BrokerErrorCategory`): autenticación, autorización, rate limit, red transitoria, servicio no disponible, no encontrado, validación, operación no soportada, conflicto de idempotencia y permanente. Los tres transitorios son reintentables por defecto.
- Las consultas fallan con `BrokerPortException`; nunca se convierten en listas vacías, saldo cero o posiciones inexistentes.
- `BrokerReconciliation`: snapshot con timestamp, avisos y flag `complete`. El estado del broker no sustituye al ledger local.
- Cantidades y precios en `BigDecimal`. El contrato transporta IDs canónicos de AportIQ; la resolución de listings y mappings es del subsistema de instrumentos.
- Fuera del contrato: streaming/eventos push, acciones corporativas y transferencias de efectivo entre brokers.

## Implementaciones

- `PaperBroker` (`core/domain/src/main/kotlin/com/aportiq/core/domain/PaperBroker.kt`): simulador de producto, sin red ni credenciales, siempre `liveTrading=false`; persistido y recuperable vía Room. Detalle en [EXECUTION.md](EXECUTION.md).
- `FakeBroker` (privado en `core/domain/src/test/kotlin/com/aportiq/core/domain/BrokerPortContractTest.kt`): fake en memoria de pruebas de contrato, `paperTrading=true` y `liveTrading=false`. Comprueba idempotencia por cuenta, conflicto por reutilizar clave, cancelación idempotente, rechazo de cancelación tras fill, operación no soportada y resultado `Unknown` tras perder la respuesta. No simula fills, comisiones ni liquidez.
- No existe ningún adaptador de broker real.

## Investigación de brokers

- Ejecución real por API **diferida** (decisión del 09/12/2026); mientras tanto la vía real será manual asistida ([EXECUTION.md](EXECUTION.md)).
- **Trade Republic** (broker del usuario), primero (#18): no tiene API oficial de trading. Se estudian sus exportaciones (#257) para importar extractos (#258) y conciliar (#259). Sin scraping ni APIs no oficiales para dinero real.
- **Interactive Brokers**: tiene API, pero exige un gateway siempre encendido, incompatible con una app solo Android. Se reevaluará más adelante junto con otras alternativas.
- Criterios de evaluación: residencia española admitida; mercados, instrumentos y divisas; comisiones, spread, cambio y custodia; tipos de orden, fracciones y horarios; datos (retraso y licencia); API oficial, autenticación, sandbox y límites; términos que permitan uso automatizado; estabilidad y soporte; extractos y exportación para conciliar.
- Los resultados fechados van a `docs/evaluaciones/`.

## Reglas para futuras integraciones

1. Credenciales nunca en código, logs ni fixtures ([OPERATIONS.md](OPERATIONS.md)).
2. Credenciales, endpoints, permisos y cuentas paper y real separados; ni el fake ni un adaptador paper comparten configuración ni ruta de envío real.
3. Ninguna orden real sin aprobación humana vigente ligada a la versión exacta ([EXECUTION.md](EXECUTION.md)).
4. Cada adaptador pasa las pruebas de contrato del fake más pruebas específicas de sus capacidades.
5. Documentar las garantías de idempotencia del proveedor; si no las ofrece, resolver ambigüedades consultando por referencia externa, nunca reintentar a ciegas.
6. I/O bloqueante fuera del hilo principal.
7. Antes de elegir broker: documentación oficial, API autorizada, sandbox, costes, términos y decisión registrada en [DECISIONS.md](DECISIONS.md).
