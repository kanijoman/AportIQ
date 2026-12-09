# Historia de EXECUTION.md (archivo)

Historia archivada: contenido de `docs/EXECUTION.md` hasta el 09/12/2026 (entregas de #20 y #21, PR #182–#189), sustituido por el estado vigente en [EXECUTION.md](../EXECUTION.md); no describe el estado actual.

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

## Motor paper implementado (#20, primera entrega)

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

## Cotizaciones y ejecución paper EODHD

`EodhdPaperQuoteProvider` consume el endpoint oficial `/api/us-quote-delayed`, que entrega bid/ask, tamaños y timestamps independientes para acciones y ETF de EE. UU. La respuesta se contrasta contra el símbolo EODHD, MIC y moneda del listing seleccionado. Cada lado debe tener precio positivo, tamaño positivo y timestamp no futuro ni obsoleto; los spreads cruzados se rechazan.

- Cobertura habilitada inicialmente: solo listings XNAS/XNYS en USD, mapeados a EODHD `US`. No se extrapola cobertura a Europa, metales, FX ni otros MIC.
- Los datos son retrasados, no un feed de ejecución ni una garantía de precio disponible. La liquidez simulada se limita al tamaño bid/ask reportado por el proveedor.
- La sesión de mercado debe proceder de una ventana autoritativa inyectada por el calendario. Si no está disponible, el adaptador falla cerrado; no deduce horarios ni festivos de la hora del teléfono.
- La pantalla consulta y muestra el bid/ask retrasado del listing seleccionado solo con un mapping EODHD verificado y vigente. La caché conserva el ID exacto del listing junto a la cotización; cambiar de instrumento, listing o cartera invalida la cotización anterior.
- PaperTradingRuntime crea/restaura una sesión por cartera/cuenta desde el ledger y el snapshot Room. La cuenta paper sigue siendo monodivisa; las cuentas con posiciones ambiguas o varias listings del mismo instrumento se bloquean.
- La aprobación humana envía únicamente el payload exacto aprobado al PaperBroker local. El flujo persiste primero el snapshot del simulador y después sincroniza orden, fills y ledger. Tras reinicio, la recuperación correlaciona las órdenes del snapshot con propuestas aprobadas por clientOrderId y reproduce los fills de forma idempotente.
- Las órdenes LIMIT resting se procesan explícitamente contra una cotización nueva del mismo listing. Si la cotización disponible pertenece a otro listing del instrumento, el procesamiento falla cerrado. Las órdenes pueden cancelarse desde la pantalla.
- Política paper inicial visible y persistida: antigüedad máxima 20 min, slippage adverso 10 pb, comisión fija 0 y comisión proporcional 0,10 %. El coste medio de adquisición incluye las comisiones de compra, igual que el ledger. Puede sustituirse por una política guardada mediante PaperExecutionPolicyStore; estos son supuestos de simulación, no costes reales del proveedor o broker.
- Antes de devolver una sesión, el runtime reconcilia efectivo y posiciones del simulador con el ledger de esa cuenta. Un movimiento manual posterior que no exista en el simulador bloquea nuevas operaciones en vez de alterar saldos silenciosamente. Además, una vez existe snapshot paper, la pantalla bloquea operaciones manuales y transferencias sobre esa cuenta; las correcciones de transferencias se bloquean en carteras con estado paper persistido. Para nuevos movimientos manuales se debe utilizar otra cuenta.
- Cobertura habilitada inicialmente: solo listings XNAS/XNYS en USD, mapeados a EODHD US. No se extrapola cobertura a Europa, metales, FX ni otros MIC.
- Los datos son retrasados, no un feed de ejecución ni una garantía de precio disponible. La liquidez simulada se limita al tamaño bid/ask reportado por el proveedor.
- Fuente: [EODHD Live v2 for US Stocks: Extended Quotes](https://eodhd.com/financial-apis/live-v2-for-us-stocks-extended-quotes-2025).

**Límites pendientes:** la secuencia de memoria del broker, snapshot Room y ledger no es una única transacción física. El snapshot-first + replay cubre el corte entre snapshot y sincronización; si el proceso muere antes de guardar el snapshot, no existe orden durable y la propuesta aprobada puede reintentarse con la misma clave idempotente al reconstruir la sesión. La validación manual en dispositivo Android sigue siendo obligatoria antes de considerar #20 cerrada.

## Auditoría de decisiones y órdenes (#21)

ExecutionAuditEvent conserva hechos estructurados del ciclo de operación: identidad del evento, correlación con la propuesta, cartera/cuenta, orden/fill, instante, secuencia por cartera, resultado, códigos de motivo y versión del perfil de riesgo cuando existe. No admite payloads arbitrarios de petición/respuesta ni mensajes externos sin filtrar, para reducir el riesgo de persistir credenciales o datos sensibles.

La tabla Room execution_audit_events se incorpora en la migración v6→v7. La API de persistencia es append-only: impone secuencia contigua por cartera, evita reutilizar un ID de evento con contenido distinto y permite recuperar el historial cronológico por cartera o por correlación.

La primera conexión registra:
- creación de propuestas;
- aprobación o rechazo humano;
- resultado de envío al broker paper (aceptado, rechazado o incierto);
- fills sincronizados con el ledger.

La correlación inicial usa el ID de propuesta; cada fill conserva además los IDs de orden y ejecución. Los códigos de motivo son identificadores estables, nunca mensajes libres del proveedor.

**Cobertura pendiente:** registrar de forma completa las evaluaciones de riesgo y sus snapshots, cancelaciones, llamadas de proveedor, reconciliaciones, activación/desactivación del kill switch y eventos de recuperación. También queda por reforzar la atomicidad entre cada mutación del ciclo paper y su evento de auditoría, y por añadir verificación criptográfica/exportación del historial. La auditoría inicial no se presenta todavía como reconstrucción completa de todas las decisiones.

## Paper broker

Debe ser imposible que el modo paper alcance endpoint, token o cuenta real. Los supuestos de fill, slippage, spread y latencia deben ser visibles y parametrizables. Probar rechazos, parciales, errores y cancelaciones.
