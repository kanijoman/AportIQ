# Ejecución y ciclo de órdenes

## Etapas

1. **Research:** generación de señales sin órdenes.
2. **Paper:** simulación completa con fills y costes modelados; sin conectividad real.
3. **Real supervisado:** adaptador de broker separado; cada orden requiere aprobación humana vigente.
4. **Autonomía limitada:** fuera del alcance inicial y solo tras decisión documentada.

## Ciclo y estados

Una orden propuesta pasa por validación de riesgo, espera de aprobación, envío, aceptación/rechazo, fills parciales o completos, cancelación/expiración y reconciliación. Distinguir aceptación por broker de ejecución real.

## Idempotencia y fallos

Cada orden tiene identificador interno estable y clave idempotente. Ante timeout o resultado incierto, consultar primero al broker; no repetir a ciegas. Registrar la intención y la respuesta externa. Un fill parcial actualiza ledger como evento independiente.

## Aprobación humana

Mostrar cartera, instrumento, lado, cantidad, tipo, límite, precio observado, caducidad, comisión/spread/FX estimados, impacto y resultado de controles. La aprobación se liga a esa versión exacta y se invalida si cambian condiciones materiales. Rechazo o timeout nunca ejecuta.


## Motor paper implementado (IP-20, primera entrega)

`PaperBroker` implementa `BrokerPort` en `core/domain` sin cliente HTTP, URL, credenciales ni ruta de ejecución real. Su `capabilities()` declara `paperTrading=true` y `liveTrading=false`. Solo acepta mercados incluidos explícitamente en su allowlist y cuentas/monedas configuradas.

- Acepta órdenes MARKET y LIMIT; STOP y replace se rechazan explícitamente.
- Usa cotización local con bid/ask, liquidez disponible por lado, moneda, mercado, timestamp y sesión. Rechaza cotizaciones ausentes, futuras, stale, fuera de orden, de otra moneda/mercado o fuera de sesión. La liquidez de cada snapshot de cotización se comparte entre todas las órdenes y se consume una sola vez; una cotización con timestamp anterior al último observado se rechaza.
- BUY se ejecuta contra ask y SELL contra bid, aplicando slippage adverso configurable en bps. LIMIT nunca ejecuta peor que su precio límite.
- Cada fill aplica comisión fija + tasa proporcional al nominal. Los supuestos se inyectan como `PaperExecutionPolicy`; no se infieren del broker real. La simulación liquida efectivo/posiciones inmediatamente y no modela latencia, prioridad de cola, impacto de mercado, impuestos, custodia, FX ni settlement diferido; la liquidez disponible procede solo de la cotización inyectada y la comisión fija se aplica por fill.
- Admite fills parciales y completa órdenes resting al volver a procesar liquidez. IOC cancela el remanente; FOK rechaza sin fill parcial; las órdenes MARKET no dejan remanente resting.
- DAY expira al cierre efectivo de sesión; GTC permanece abierta hasta cancelación. La última cotización actualiza el cierre de sesión, por lo que un cierre anticipado comunicado por la capa de mercado acorta la expiración.
- Las órdenes BUY LIMIT abiertas reservan buying power; las SELL abiertas reservan cantidad disponible. Cancelación/expiración libera la reserva.
- La clave `clientOrderId` es idempotente por cuenta. El estado de cuenta, las ejecuciones y la reconciliación se calculan con `BigDecimal`.

**Límite importante:** esta primera entrega mantiene cuentas, órdenes y ejecuciones en memoria del proceso. No persiste estado tras reinicio y todavía no integra la cola de propuestas/aprobación ni la UI. Es un motor de simulación de dominio para validar fills y supuestos; no se debe presentar aún como paper trading persistente listo para uso continuo. La integración Room/UI y la aprobación pertenecen a los siguientes tramos de IP-20/IP-17.

## Paper broker

Debe ser imposible que el modo paper alcance endpoint, token o cuenta real. Los supuestos de fill, slippage, spread y latencia deben ser visibles y parametrizables. Probar rechazos, parciales, errores y cancelaciones.
