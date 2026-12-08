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

**Evolución tras PR #182/#183:** Room v6 almacena snapshots versionados del estado del simulador, propuestas, órdenes y ejecuciones. Los fills se convierten en eventos del ledger dentro de la misma transacción de Room; las repeticiones exactas son idempotentes y las colisiones económicas se rechazan. El snapshot incluye saldos, posiciones, órdenes, requests idempotentes, fills, reservas, expiraciones y liquidez consumida.

PR #184 añade un codec JSON lossless (decimales como texto), helpers de guardado/restauración y una sesión que coordina propuestas aprobadas, ejecución paper, snapshot durable y sincronización de fills con ledger. También incorpora una pantalla de propuestas MARKET/LIMIT con aprobación/rechazo y consulta de órdenes/fills.

## Cotizaciones paper EODHD y ejecución supervisada (IP-20)

`EodhdPaperQuoteProvider` consume el endpoint oficial `/api/us-quote-delayed`, que entrega bid/ask, tamaños y timestamps independientes para acciones y ETF de EE. UU. La respuesta se contrasta contra el símbolo EODHD, MIC y moneda del listing seleccionado. Cada lado debe tener precio positivo, tamaño positivo y timestamp no futuro ni obsoleto; los spreads cruzados se rechazan.

- Cobertura habilitada inicialmente: solo listings XNAS/XNYS en USD, mapeados a EODHD `US`. No se extrapola cobertura a Europa, metales, FX ni otros MIC.
- Los datos son retrasados, no un feed de ejecución ni una garantía de precio disponible. La liquidez simulada se limita al tamaño bid/ask reportado por el proveedor.
- La sesión de mercado procede de una ventana autoritativa del calendario EODHD, con festivos, cierres anticipados y overrides por MIC/fecha. Si no está disponible, el adaptador falla cerrado.
- `PaperMarketQuote` conserva los timestamps de bid y ask por separado. El motor rechaza cada lado obsoleto o fuera de orden; la identidad de liquidez incluye ambos timestamps, fuente, precios y tamaños; las correcciones con el mismo timestamp reciben un snapshot distinto sin borrar el consumo anterior, y todo se restaura desde Room. Una actualización de un solo lado no reutiliza la liquidez consumida del snapshot anterior.

### Aprobación y envío

Room v7 almacena `approvedQuotePayload` con la versión exacta de la cotización revisada y la política de ejecución: listing, instrumento, MIC, símbolo/exchange EODHD, divisa, bid/ask, tamaños, timestamps, sesión, antigüedad máxima, slippage y comisiones.

- La pantalla exige guardar explícitamente la política. Se permite comisión fija/proporcional cero, pero no se presupone silenciosamente.
- La aprobación queda ligada al payload de orden, listing, mapping, cotización y costes. `PaperTradingSession` vuelve a derivar el payload de la fuente de cotización real del broker y el repositorio exige igualdad exacta antes de enviar.
- Antes de ejecutar un lote, la app refresca todas las cotizaciones y valida todas las propuestas. Si cambia un precio, tamaño, timestamp, mapping o supuesto de coste, no envía ninguna propuesta de ese lote; el usuario debe consultar y aprobar de nuevo.
- Una aprobación antigua de Room v6 sin cotización puede renovarse mientras no exista una orden. Una propuesta ya enviada no puede cambiar de aprobación.
- Los resultados indeterminados detienen el lote; no se tratan como rechazos ni se reintentan a ciegas.
- Las órdenes resting pueden procesarse con cotizaciones nuevas solo si se conserva el mapping y la política de costes aprobados. Se pueden cancelar sin necesitar una cotización nueva.
- `PaperTradingRuntime` restaura una sesión por cartera/cuenta desde ledger + snapshot Room y ejecuta replay idempotente. Por limitaciones del esquema de snapshot actual, bloquea cuentas compartidas entre carteras, cuentas multimoneda, posiciones sin listing explícito y varios listings del mismo instrumento.

### Límites actuales

- Solo PaperBroker; sin endpoint, credencial ni ruta de broker real.
- Solo XNAS/XNYS y USD con mapping EODHD verificado y vigente. La cotización es retrasada y la liquidez es el tamaño publicado, no profundidad completa.
- No se modelan latencia, prioridad de cola, impacto de mercado, impuestos, custodia, FX ni settlement diferido.
- Sigue pendiente la validación manual en dispositivo Android del ciclo propuesta → consulta bid/ask → aprobación → ejecución → fill → ledger → reinicio/restauración.
- No se declara paper trading validado para uso continuo hasta completar esa prueba manual y ampliar la cobertura de mercados de forma explícita.

Fuente del adaptador: [EODHD Live v2 for US Stocks: Extended Quotes](https://eodhd.com/financial-apis/live-v2-for-us-stocks-extended-quotes-2025).
