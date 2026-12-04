# Foundation Android 0.1

## Estado

Scaffold inicial en la rama `feature/foundation-android`. Esta entrega establece Gradle, módulos, el primer modelo Room y una pantalla mínima para crear carteras y registrar aportaciones, retiradas, compras y ventas, con consulta de efectivo y posiciones proyectadas. No debe considerarse todavía una contabilidad validada ni una versión lista para producción.

## Módulos

- `:app`: Android, Jetpack Compose y presentación.
- `:core:domain`: lógica contable pura Kotlin/JVM, sin dependencias Android.
- `:core:data`: Room, entidades, DAO y repositorios.

## Persistencia v1

Room/SQLite almacena carteras, cuentas de broker, relación cartera-cuenta, instrumentos y eventos del ledger. Los importes, cantidades y precios se almacenan como texto decimal para evitar pérdida de precisión por REAL/Double.

El ledger es append-only a nivel de repositorio: las correcciones deberán registrarse como eventos compensatorios; no se ofrece actualización de eventos históricos.

## Motor contable inicial

`LedgerProjector` proyecta efectivo por divisa y posiciones con coste medio ponderado. El coste de compra incluye comisiones; los ingresos netos de venta descuentan comisiones. La fiscalidad, corporate actions, FX de valoración y reconciliación externa quedan fuera de esta primera iteración.

## Abrir el proyecto

Abrir la raíz del repositorio en Android Studio con JDK 17 y Android SDK Platform 36. Sincronizar Gradle y ejecutar la configuración `app` en un emulador Android API 26 o superior.

## Pendiente antes de aceptar Foundation

- Completar el wrapper Gradle con la versión elegida desde Android Studio o con `gradle wrapper`.
- Generar y versionar el esquema Room exportado.
- Añadir migraciones explícitas y pruebas instrumentadas de persistencia.
- Ampliar las pruebas del motor contable: orden estable, reversos, precisión y redondeos.
- Añadir pruebas instrumentadas de persistencia, relaciones y restricciones.
- Ejecutar build y tests en entorno Android SDK real; este scaffold no se declara compilado hasta disponer de esa evidencia.
