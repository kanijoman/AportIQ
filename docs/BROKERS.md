# Evaluación e integración de brokers

## Objetivo

Comparar una lista acotada de brokers y empezar por opciones de bajo coste. Evaluar primero la viabilidad real de consulta de cartera y ejecución; no asumir que una aplicación popular dispone de API pública apta para automatización.

## Matriz de evaluación

- países y residencia admitidos;
- mercados, bolsas, instrumentos y divisas;
- tarifas, comisiones, spread, cambio, custodia y otros costes;
- tipos de órdenes, fracciones, horarios y restricciones;
- calidad, retraso y licencia de los datos;
- API oficial, autenticación, permisos, sandbox y límites;
- documentación, estabilidad, disponibilidad y soporte;
- términos que permitan el uso automatizado;
- extractos, exportación y facilidad de reconciliación.

## Trade Republic y alternativas

Trade Republic es una opción a investigar, no una decisión. Distinguir acceso a través de su app, exportación de datos, APIs oficiales y soluciones no oficiales. No basar dinero real en scraping o APIs no autorizadas/inestables sin una revisión explícita de riesgo y términos.

## Contrato de dominio implementado (IP-19)

El puerto neutral está definido en `core/domain/.../BrokerPort.kt`. El dominio no depende de SDKs, URLs, autenticación ni modelos propietarios. El contrato incluye:

- consulta de capacidades, cuentas, saldos, posiciones, órdenes y ejecuciones;
- reconciliación explícita de una cuenta, con timestamp, warnings y flag de completitud;
- tipos de orden MARKET/LIMIT/STOP, lados BUY/SELL, TIF y estados que distinguen aceptación, fill parcial/total, cancelación, rechazo, expiración y estado desconocido;
- errores tipados, separando autenticación/autorización, validación, límites, red transitoria, servicio no disponible, operación no soportada y conflicto de idempotencia;
- `clientOrderId` generado por AportIQ como clave de idempotencia, que debe reutilizarse sin cambiar el payload en reintentos;
- resultado `Unknown` para un envío cuya respuesta se perdió: no equivale a rechazo y obliga a consultar por `clientOrderId` antes de considerar un nuevo envío;
- cancelación/reemplazo con resultados explícitos, sin asumir que una orden terminal puede modificarse.

Las operaciones de red del puerto son suspendibles. Los adaptadores deben ejecutar I/O bloqueante fuera del hilo principal. Los errores de consulta deben propagarse como `BrokerPortException`; no se deben convertir en listas vacías, saldos cero o posiciones inexistentes.

### Límites del contrato

- Cantidades y precios usan `BigDecimal`; no convertir a `Double` en la frontera.
- El contrato transporta identificadores canónicos AportIQ y no resuelve tickers ambiguos. La resolución de listings/mappings corresponde al subsistema de instrumentos.
- Los estados reflejan el estado reportado por el broker; la reconciliación y el ledger local siguen siendo necesarios.
- Las capacidades son por proveedor/instancia y deben consultarse antes de ofrecer una operación. No se debe inferir soporte a partir del tipo de orden.
- Un adaptador real debe documentar garantías de idempotencia del proveedor. Si el proveedor no ofrece idempotencia, el adaptador debe resolver ambigüedades consultando órdenes por referencia externa; nunca reintentar a ciegas.
- El contrato no incluye todavía streaming, eventos push, corporate actions ni transferencia de efectivo entre brokers.


## Paper broker de dominio (IP-20, primera entrega)

`PaperBroker` es una implementación concreta y aislada del puerto, no el fake de contrato. No contiene rutas de red ni credenciales y anuncia siempre `liveTrading=false`. La fuente de cotizaciones y la política de ejecución se inyectan, permitiendo tests deterministas y supuestos transparentes. La liquidez de cada snapshot de cotización se comparte entre todas las órdenes y se consume una sola vez; una cotización con timestamp anterior al último observado se rechaza. Los fills se reflejan en saldos/posiciones y aparecen en `listExecutions`; `reconcile` devuelve el snapshot local. La simulación liquida efectivo/posiciones inmediatamente y no modela latencia, prioridad de cola, impacto de mercado, impuestos, custodia, FX ni settlement diferido; la liquidez disponible procede solo de la cotización inyectada y la comisión fija se aplica por fill.

La simulación incluye MARKET/LIMIT, liquidez bid/ask, slippage y comisión fija/proporcional, fills parciales, IOC/FOK, cancelación, expiración DAY y reservas de buying power/cantidad. STOP y replace no están soportados. Los IDs de cliente se deduplican por cuenta y un payload distinto con la misma clave se rechaza.

La implementación actual es **en memoria**: el proceso mantiene el estado mientras vive, pero no hay recuperación tras reinicio ni integración Room/UI. No usarla como paper trading persistente hasta cerrar esa integración. No transmite órdenes reales bajo ninguna circunstancia.

## Fake broker y seguridad

Las pruebas de contrato incluyen un fake en memoria sin cliente HTTP, URL, credenciales ni ruta real. Expone `paperTrading=true` y `liveTrading=false`. Comprueba idempotencia, conflicto por reutilización de clave, cancelación idempotente, rechazo de cancelación tras fill, operación no soportada y resultado desconocido tras pérdida de respuesta.

El fake es una herramienta de pruebas, no una simulación financiera completa ni un paper broker de producto. No calcula fills, comisiones, liquidez o impacto de mercado.

## Reglas para futuras integraciones

1. No guardar credenciales en código ni logs.
2. Separar credenciales paper y real, endpoints y permisos.
3. No permitir que el fake ni un adaptador paper compartan configuración/ruta de envío real.
4. La primera etapa de producto no transmite órdenes reales sin aprobación humana vigente.
5. Cada adaptador debe tener pruebas de contrato reutilizando los invariantes del fake y pruebas específicas de sus capacidades.
6. Antes de seleccionar broker: verificar documentación oficial, residencia española, API autorizada, sandbox, mercados, costes y condiciones de uso.
