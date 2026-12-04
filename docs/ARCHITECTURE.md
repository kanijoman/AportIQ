# Arquitectura

## Objetivo

Mantener separadas las responsabilidades de datos, contabilidad de cartera, estrategias, riesgo, ejecución y reporting. La arquitectura debe permitir comenzar con análisis EOD y paper trading, sin bloquear una posible evolución intradía ni depender prematuramente de un broker.

## Modelo de instancia

La primera versión es monousuario por instancia: cada despliegue pertenece a un único propietario y puede gestionar varias carteras y una o varias cuentas de broker de esa persona. No se implementa multi-tenancy, invitaciones, roles internos ni autorización usuario-cartera en el MVP. El modo de despliegue (local o remoto) determinará cómo proteger el acceso a la instancia y los secretos. Esta simplificación no elimina la necesidad de controles de seguridad ni de separar los entornos paper y real.

## Componentes lógicos

1. **Ingesta de datos:** conectores a fuentes de mercado, FX, calendarios, instrumentos y acciones corporativas.
2. **Normalización y calidad:** identificadores canónicos, monedas, timestamps, sesiones, precios ajustados/no ajustados, huecos, duplicados y frescura.
3. **Dominio de cartera:** cuentas, propietarios, carteras, efectivo, instrumentos, operaciones, fills, comisiones y movimientos.
4. **Motor de estrategias:** cálculo reproducible de indicadores y señales versionadas; no ejecuta órdenes.
5. **Motor de riesgo:** validación independiente de límites, liquidez, exposición, datos y órdenes duplicadas.
6. **Orquestador de ejecución:** propuesta, aprobación, envío, seguimiento, cancelación y reconciliación.
7. **Reporting:** rentabilidad neta, flujos, benchmarks, riesgo y trazabilidad.
8. **Interfaz:** consulta de carteras, revisión de señales, aprobación y visualización de informes.

## Flujo de decisión

Datos observados → validación de calidad → estado de cartera → estrategia → señal explicable → controles de riesgo → propuesta de orden → aprobación humana → adaptador paper/broker → fills → ledger → informes.

La estrategia no puede saltarse el motor de riesgo. El adaptador de broker no modifica la cartera directamente: los fills y movimientos confirmados alimentan el ledger.

## Fronteras y contratos

- Los instrumentos tienen identificador interno estable y referencias externas por proveedor/broker.
- Toda observación de mercado conserva fuente, hora de mercado, hora de ingesta, moneda y tipo de precio.
- Las señales incluyen estrategia/versión, horizonte, evidencia, datos utilizados y condiciones de invalidación.
- Las órdenes tienen identidad idempotente, cartera, instrumento, lado, cantidad, tipo, límite/precio de referencia, vigencia y costes estimados.
- Los fills son eventos independientes; una orden puede ejecutarse parcialmente.
- Cada operación externa debe poder reconciliarse con el estado del broker.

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
