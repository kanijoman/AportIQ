# Foundation Android

## Estado

Foundation es una base Android local-first para una instalación monousuario con múltiples carteras. El ledger es la fuente de verdad; efectivo y posiciones se reconstruyen a partir de sus eventos. La contabilidad sigue siendo una base inicial y no debe considerarse lista para producción.

## Ledger y correcciones

Los eventos son append-only. Una corrección se registra como un nuevo evento con un ID propio y `reversesEventId` apuntando al evento original. El evento compensatorio debe pertenecer a la misma cartera y repetir exactamente sus campos económicos (tipo, instrumento, moneda, cantidad, precio, comisión e importe de efectivo). No se permite compensar una compensación ni compensar dos veces el mismo evento.

La proyección excluye el evento original y su compensación y reconstruye el ledger efectivo completo. La corrección se rechaza si el historial restante deja efectivo o posiciones en un estado inválido. Así se evita introducir una inversión sintética de compra/venta que falsee comisiones o coste medio. El evento original nunca se modifica ni elimina.

El orden contable es por fecha efectiva y, para fechas iguales, por orden de inserción persistido en SQLite (`rowid`). El proyector de dominio conserva el orden recibido para los empates. No se ordena por ID, ya que el orden lexicográfico podría anteponer una compra a la aportación que la financia.

### Precisión y reglas de los movimientos

Todos los importes y cantidades del dominio se representan mediante `BigDecimal`; no se convierten a coma flotante binaria. El coste medio unitario expuesto en `Position.averageCost` se redondea a 16 decimales con `HALF_EVEN`. El coste total interno de la posición se mantiene como decimal y se prorratea en ventas parciales a esa misma escala. En la liquidación completa se elimina exactamente el coste residual de la posición para evitar residuos de redondeo.

Los eventos `DEPOSIT` y `WITHDRAWAL` son exclusivamente movimientos de efectivo: no pueden contener instrumento, cantidad, precio unitario ni comisión. Las comisiones se incorporan a las compras o se descuentan de los ingresos de las ventas. Las compras y ventas requieren instrumento, cantidad y precio positivos, y el movimiento de efectivo debe coincidir exactamente con el bruto más comisión (compra) o bruto menos comisión (venta).

La validación se realiza sobre el historial completo antes de insertar un evento. Las pruebas unitarias cubren coste medio ponderado, ventas parciales sucesivas, liquidación completa, redondeo, comisiones, campos incompatibles, insuficiencia de efectivo/unidades y compensaciones.

### Rentabilidad neta y valoración puntual

`PortfolioPerformanceCalculator` calcula una valoración puntual en una moneda base a partir del ledger, observaciones de mercado y observaciones FX fechadas y con fuente. Solo acepta precios `RAW` para valorar las unidades reales del ledger; nunca utiliza precios ni tipos de cambio posteriores al instante relevante y exige que las observaciones utilizadas no superen la antigüedad máxima configurada. No realiza triangulación FX implícita: requiere un par directo o inverso, y la convención del tipo es unidades de moneda cotizada por una unidad de moneda base.

El coste de adquisición incorpora las comisiones de compra y se traduce a moneda base con el FX disponible en cada compra; el efectivo recibido por una venta ya descuenta las comisiones de venta y se traduce con FX de la fecha de venta. El P&L realizado es el importe neto de venta en moneda base menos el coste histórico en moneda base de las unidades vendidas; el P&L no realizado compara el valor de mercado actual en moneda base con el coste histórico en moneda base de las posiciones abiertas. El coste medio se mantiene separado por cuenta de broker para no atribuir a una venta el coste de otra cuenta; las operaciones históricas sin cuenta comparten un bucket legado no atribuido. Las comisiones se informan también como métrica explicativa, pero no deben restarse una segunda vez porque ya están reflejadas en el coste de adquisición o en el importe neto de venta. Los flujos externos (depósitos y retiradas) se convierten a la moneda base con FX disponible en su fecha y se informan por separado: no son beneficio de inversión. Las transferencias entre cuentas no son flujos externos.

El P&L total acumulado se calcula como patrimonio actual en moneda base menos flujos externos traducidos a FX de cada fecha. La diferencia entre P&L total y P&L de los instrumentos se informa como contribución de efectivo/FX; así no se pierden los cambios de valoración por divisa de los saldos líquidos. Este importe no es una tasa de rentabilidad y no sustituye TWR/MWR.

Para evitar sesgo temporal, el cálculo ignora eventos posteriores al instante de valoración; utiliza FX histórico disponible en la fecha de cada venta, comisión o flujo externo, y FX/precios disponibles en el instante de valoración para efectivo y posiciones abiertas. El resultado devuelve las observaciones concretas usadas (fuente y timestamp) para permitir auditoría de frescura y procedencia. No se calcula todavía TWR/MWR, retorno porcentual ni comparación con benchmarks: corresponden al reporting de rendimiento y deben tratar los flujos externos con metodologías específicas. Las observaciones FX disponen de persistencia Room aislada en `aportiq-fx.db`, con tasa decimal exacta, tipo de tasa, proveedor, timestamp de mercado y timestamp de recepción. `FxObservationRepository` permite consultar por proveedor/tipo en un instante histórico y descarta tanto observaciones futuras como revisiones que todavía no se habían recibido en ese instante. `EcbFxProvider` consulta el endpoint SDMX oficial del ECB para tipos diarios de referencia EUR contra otras divisas, normaliza las tasas al contrato `FxObservation`; `EcbFxSync` persiste el resultado mediante el repositorio neutral. El endpoint devuelve la versión actualmente publicada; cada sincronización registra el instante real de ingesta. Si ECB revisa una tasa y AportIQ vuelve a descargarla, la base conserva ambas versiones con sus timestamps de recepción. No se reconstruyen revisiones anteriores a la primera descarga de AportIQ. La sincronización HTTP es bloqueante y debe invocarse desde un worker/lifecycle fuera del hilo principal. ECB es solo referencia de reporting, nunca tipo de ejecución. `AportIqApplication` registra una tarea única de WorkManager al iniciar la app: refresco periódico de 24 horas con ventana flexible de 6 horas y requisito de conectividad. WorkManager decide el momento efectivo; no es un disparador exacto al cierre ni una garantía de ejecución a una hora concreta. Cada ejecución consulta USD y GBP en una ventana móvil de siete días naturales calculada en UTC, para recuperar días no laborables y revisiones recientes. Los fallos de red y HTTP 408/429/5xx se reintentan con backoff exponencial; errores de esquema/datos y respuestas HTTP no transitorias no se reintentan automáticamente. La sincronización es idempotente en la persistencia por la clave natural de observación y conserva revisiones por timestamp de recepción. El fallback entre fuentes y la persistencia de precios de mercado siguen pendientes.

### Cuentas de broker

Una cartera puede relacionarse con varias cuentas de broker mediante `portfolio_broker_accounts`. La atribución de cada evento es explícita: `ACCOUNT`, `PORTFOLIO` o `LEGACY_UNATTRIBUTED`. La proyección detallada reconstruye efectivo y posiciones consolidados, snapshots por cuenta y efectivo de cartera/legado por separado.

La conciliación de efectivo se valida de forma independiente para cada divisa:
`consolidado = suma(cuentas) + nivel_cartera + legado`.
Las transferencias internas reducen el efectivo de una cuenta y aumentan el de otra por el mismo importe, por lo que no alteran el consolidado. Las posiciones también se proyectan por cuenta y se contrastan con la proyección consolidada. Las consultas de movimientos por cuenta validan primero que la cuenta esté vinculada a la cartera y devuelven únicamente eventos con atribución `ACCOUNT`, en orden de fecha efectiva e inserción.

La atribución está implementada en el dominio y en Room v2. BUY/SELL requieren una cuenta vinculada a la cartera. DEPOSIT/WITHDRAWAL pueden atribuirse a una cuenta o al nivel de cartera. Para conservar el flujo manual de la UI, los nuevos movimientos sin cuenta explícita se atribuyen a una cuenta local «Manual» creada y vinculada automáticamente. Un evento puede marcarse explícitamente como `PORTFOLIO` para registrar una aportación/retiro no atribuido a una cuenta.

Los eventos históricos migrados desde v1 se marcan como `LEGACY_UNATTRIBUTED`, sin asignarles una cuenta por inferencia. Las nuevas escrituras no pueden crear eventos con esa atribución. Las transferencias internas se registran mediante una única operación transaccional que inserta las dos patas (salida/entrada), exige dos cuentas distintas vinculadas a la misma cartera, misma moneda, importe absoluto y fecha, y valida la proyección por cuenta y consolidada antes de persistir. Las patas no pueden escribirse individualmente ni compensarse por separado. Las transferencias entre carteras y FX quedan fuera de alcance.

Una corrección de transferencia se registra como una nueva pareja inversa (`TRANSFER_OUT` desde la cuenta receptora original y `TRANSFER_IN` hacia la cuenta emisora original), con un `transferId` propio y el mismo `reversesTransferId` apuntando a la transferencia original. Ambas patas se validan y persisten en una única transacción; la transferencia original permanece en el ledger y el historial identifica la relación. No se permite corregir una transferencia más de una vez ni corregir una pata individual.

La corrección se valida reproduciendo el ledger completo y exige que la cuenta que devuelve el efectivo disponga del saldo suficiente en la fecha efectiva de corrección. Si el efectivo ya se ha gastado o comprometido, la corrección se rechaza íntegramente: no se genera saldo negativo, no se altera la historia y no se registra una aportación ficticia para forzarla. Antes de reintentar, el usuario debe conciliar la situación con los movimientos reales de la cuenta. La UI ofrece la corrección desde el historial y exige confirmación explícita.

La UI de Foundation permite crear cuentas manuales adicionales vinculadas a la cartera; la cuenta reservada «Manual» se crea de forma idempotente para cada cartera y no puede duplicarse desde el formulario. BUY/SELL exigen seleccionar una cuenta. DEPOSIT/WITHDRAWAL permiten atribución explícita a una cuenta o al nivel de cartera. La opción TRANSFER exige seleccionar dos cuentas distintas de la misma cartera e introducir un importe positivo en la moneda base; la app construye ambas patas con un `transferId` común y llama a la API transaccional `appendTransfer`. El historial muestra cada pata con su cuenta y una referencia abreviada a la transferencia. La UI no permite FX, transferencias entre carteras ni correcciones de transferencias.

## Persistencia y esquema

La base de datos está en versión 2. La migración explícita v1 → v2 recrea `ledger_events` para añadir `brokerAccountId`, `accountAttribution`, `transferId` y `reversesTransferId`, además de la clave foránea compuesta hacia `portfolio_broker_accounts(portfolioId, brokerAccountId)` e índices de consulta. La migración conserva todas las columnas y filas existentes, marca las filas antiguas como `LEGACY_UNATTRIBUTED` y no inventa atribuciones. La prueba instrumentada parte de una base v1 real y comprueba la conservación de valores y el estado legado tras abrirla con Room v2.

Room exporta el esquema durante los workflows como artefacto de verificación. Cualquier cambio futuro de entidades debe incorporar una migración explícita y una prueba desde cada versión soportada.

La escritura se valida dentro de una transacción Room: existencia de cartera e instrumento, coherencia de moneda, unicidad de IDs, pertenencia de la cuenta a la cartera, reglas de compensación y proyección completa antes de insertar. La API de transferencias valida ambas patas y las inserta en una sola transacción; si falla cualquiera de las validaciones no se persiste ninguna. Las claves foráneas protegen la cartera, el instrumento y la pareja cartera-cuenta.

## Workflows y pruebas

Desde la raíz, con JDK 17 y Android SDK Platform 36:

- `./gradlew test`: pruebas unitarias de dominio y persistencia Room bajo Robolectric.
- `./gradlew :app:assembleDebug`: compilación de validación.
- `./gradlew :app:bundleRelease`: generación del AAB de distribución.
- `./gradlew :core:data:connectedDebugAndroidTest`: pruebas instrumentadas con dispositivo o emulador conectado, incluida la migración real v1 → v2 y persistencia tras reabrir la base de datos.

GitHub Actions separa las responsabilidades:

- **Android CI**: tests unitarios y compilación debug en cada PR y push a `main`; no arranca emulador ni genera el AAB.
- **Android Release Validation**: manual (`workflow_dispatch`) o al publicar un GitHub Release. Ejecuta tests, compilación debug y `bundleRelease`, y publica el AAB como artefacto descargable durante 30 días.
- **Android Nightly**: queda disponible solo bajo ejecución manual mientras se resuelve el entorno del emulador (Issue #48). No se considera validada la persistencia instrumentada hasta que `connectedDebugAndroidTest` se ejecute y pase.

El AAB se sube manualmente a Play Console. No se genera APK como entregable ni se publica automáticamente en Play Console. La firma release se configura mediante los cuatro secretos `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` y `ANDROID_KEY_PASSWORD`; sin ellos, el workflow puede generar un AAB no firmado que sirve para validar la compilación, pero no para distribuirlo en Play Console.
