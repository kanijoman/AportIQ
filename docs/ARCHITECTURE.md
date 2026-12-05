# Arquitectura

## Objetivo

Mantener separadas las responsabilidades de datos, contabilidad de cartera, estrategias, riesgo, ejecución y reporting. La arquitectura debe permitir comenzar con análisis EOD y paper trading, sin bloquear una posible evolución intradía ni depender prematuramente de un broker.

## Modelo de instancia

La primera versión es monousuario por instancia: cada despliegue pertenece a un único propietario y puede gestionar varias carteras y una o varias cuentas de broker de esa persona. No se implementa multi-tenancy, invitaciones, roles internos ni autorización usuario-cartera en el MVP. El modo de despliegue (local o remoto) determinará cómo proteger el acceso a la instancia y los secretos. Esta simplificación no elimina la necesidad de controles de seguridad ni de separar los entornos paper y real.

## Componentes lógicos

1. **Ingesta de datos:** conectores a fuentes de mercado, FX, calendarios, instrumentos y acciones corporativas.
2. **Normalización y calidad:** identificadores canónicos, monedas, timestamps, sesiones, precios ajustados/no ajustados, huecos, duplicados y frescura.
3. **Dominio de cartera:** cuentas, propietario, carteras, efectivo, instrumentos, operaciones, fills, comisiones y movimientos.
4. **Motor de estrategias:** cálculo reproducible de indicadores y señales versionadas; no ejecuta órdenes.
5. **Motor de riesgo:** validación independiente de límites, liquidez, exposición, datos y órdenes duplicadas.
6. **Orquestador de ejecución:** propuesta, aprobación, envío, seguimiento, cancelación y reconciliación.
7. **Reporting:** rentabilidad neta, flujos, benchmarks, riesgo y trazabilidad.
8. **Interfaz:** consulta de carteras, revisión de señales, aprobación y visualización de informes.

## Flujo de decisión

Datos observados → validación de calidad → estado de cartera → estrategia → señal explicable → controles de riesgo → propuesta de orden → aprobación humana → adaptador paper/broker → fills → ledger → informes.

La estrategia no puede saltarse el motor de riesgo. El adaptador de broker no modifica la cartera directamente: los fills y movimientos confirmados alimentan el ledger.

## Fronteras y contratos de datos

Separar los siguientes conceptos aunque el primer almacenamiento pueda implementarlos en menos tablas:

- **Instrument:** identidad económica estable, clase/tipo, ISIN u otro identificador, emisor y subyacente.
- **Listing:** cotización de un instrumento en un venue concreto; MIC, símbolo local, moneda de negociación, unidad, zona IANA y calendario.
- **Provider mapping:** símbolo/identificador externo y exchange code de cada proveedor, con vigencia y verificación. El ticker nunca es clave primaria global.
- **Market observation:** OHLCV, moneda/unidad, tipo de precio, intervalo/sesión, proveedor, hora efectiva de mercado y hora de recepción.
- **FX observation:** par base/cotizada, tasa y tipo (reference, mid, bid/ask o execution), fuente y timestamps.
- **Corporate action:** dividendos, splits y otros eventos separados de la serie de precios.
- **Market calendar:** sesiones, zona horaria IANA, festivos, cierres anticipados y excepciones con vigencia.

Una misma acción puede tener varios listings, monedas y calendarios. ISIN identifica el instrumento cuando existe, pero no sustituye al MIC/listing. Los alias de broker/proveedor son referencias externas.

### Precio y calidad

- Conservar precios raw y adjusted diferenciados. Raw para cotización/ejecución y reconstrucción económica; adjusted para análisis/retorno según metodología documentada.
- No aplicar corporate actions dos veces. Registrar si volumen está ajustado por splits.
- Las series adjusted pueden cambiar retroactivamente; versionar snapshots usados en backtesting.
- Deduplicar por proveedor + listing/símbolo externo + intervalo + event_time + price_basis + sesión.
- Distinguir día sin sesión, sesión sin negociación, dato pendiente y fallo de ingesta.
- Marcar frescura, huecos, OHLC imposible, outliers y correcciones; no borrar automáticamente movimientos extremos.
- No hacer fallback entre proveedores sin validar mapping, moneda, sesión y metodología. Un fallback no equivalente debe quedar visible y puede bloquear señales.
- En backtesting solo consumir datos y acciones corporativas disponibles en el instante simulado.

## Calendarios y frecuencia

La primera versión se orienta a EOD. EOD significa cierre de la sesión de cada mercado, no una hora global. El procesamiento se activa por cierre y disponibilidad efectiva del dato; ambos instantes se conservan por separado. Los calendarios deben contemplar zona IANA, festivos, sesiones especiales y cambios de horario de verano.

La valoración por instrumento conserva la hora efectiva de su último precio. Una valoración consolidada usa el último dato disponible por listing y FX aplicable, pero muestra la antigüedad de cada componente. ECB puede ser referencia EOD informativa, no tipo de cambio de ejecución.

Intradía se reconsiderará únicamente cuando una estrategia concreta lo requiera y haya demostrado ventaja neta fuera de muestra incluyendo spread, comisiones, slippage, FX, latencia, fills parciales y coste/licencia de datos.

La comparativa de proveedores, alcance propuesto y reglas completas están en [Evaluación de proveedores, universo y modelo de datos](evaluaciones/2026-12-data-providers-universe-design.md).

## Flujo de decisión

Datos observados → validación de calidad → estado de cartera → estrategia → señal explicable → controles de riesgo → propuesta de orden → aprobación humana → adaptador paper/broker → fills → ledger → informes.

La estrategia no puede saltarse el motor de riesgo. El adaptador de broker no modifica la cartera directamente: los fills y movimientos confirmados alimentan el ledger.

## Candidatos tecnológicos por evaluar

| Capa | Candidatos | Criterios |
|---|---|---|
| Motor cuantitativo | Python | ecosistema científico, pruebas, rendimiento suficiente |
| Persistencia transaccional | PostgreSQL / Supabase | integridad, transacciones, RLS, coste y simplicidad operativa |
| Históricos | PostgreSQL, ficheros Parquet u object storage | volumen, consultas, coste y reproducibilidad |
| Frontend | React + TypeScript u opción equivalente | velocidad de desarrollo y experiencia de revisión |
| Ejecución programada | procesos/jobs gestionados | fiabilidad, idempotencia, observabilidad y coste |
| Broker | API oficial o flujo supervisado | mercados, costes, sandbox, términos y seguridad |

No existe decisión de stack tomada. Supabase es candidato, no requisito.

## Principios

- La base transaccional no sustituye al almacenamiento histórico analítico si el volumen lo aconseja.
- Evitar acoplar la lógica de negocio a un proveedor de datos o broker.
- Una única fuente de verdad para operaciones y efectivo.
- Separar entornos de desarrollo, paper y real, con credenciales distintas.
- Toda tarea programada debe ser idempotente, observable y recuperable.
- La seguridad debe aplicarse en servidor y en persistencia; la UI no es una frontera de autorización.
