# Foundation Android 0.1

## Estado

Foundation es una base Android local-first para una instancia monousuario con múltiples carteras. El scaffold inicial está implementado; la validación del motor contable y de la persistencia se completa de forma incremental mediante pruebas automatizadas. No debe considerarse todavía una contabilidad lista para producción.

## Módulos

- `:app`: Android, Jetpack Compose y presentación.
- `:core:domain`: lógica contable pura Kotlin/JVM, sin dependencias Android.
- `:core:data`: Room, entidades, DAO y repositorios.

## Persistencia v1

Room/SQLite almacena carteras, cuentas de broker, relación cartera-cuenta, instrumentos y eventos del ledger. Los importes, cantidades y precios se almacenan como texto decimal para evitar pérdida de precisión por REAL/Double.

El ledger es append-only a nivel de repositorio: las correcciones no deben sobrescribir eventos históricos. La tabla conserva el campo `reversesEventId` para identificar correcciones compensatorias cuando se incorpore el flujo de reversión completo.

El repositorio valida la proyección completa del ledger dentro de una transacción Room antes de insertar cada evento. Esto impide aceptar compras que excedan el efectivo disponible, ventas que excedan la posición o movimientos de efectivo incoherentes, incluso cuando hay escrituras concurrentes.

Los eventos se ordenan por fecha efectiva y, para timestamps iguales, por su ID persistente. El mismo libro produce así una proyección reproducible independientemente del orden de lectura.

## Motor contable inicial

`LedgerProjector` proyecta efectivo por divisa y posiciones con coste medio ponderado. El coste de compra incluye comisiones; los ingresos netos de venta descuentan comisiones. El coste de las unidades vendidas se retira proporcionalmente con escala 16 y redondeo HALF_EVEN.

La fiscalidad, corporate actions, FX de valoración, reversos automáticos y reconciliación externa quedan fuera de esta primera iteración. No se debe interpretar el coste medio como cálculo fiscal.

## Pruebas y compilación

Desde la raíz del repositorio, con JDK 17 y Android SDK Platform 36:

- `./gradlew test`: ejecuta pruebas unitarias del dominio y pruebas Room bajo Robolectric.
- `./gradlew :app:assembleDebug`: compila la aplicación Android.
- `./gradlew connectedDebugAndroidTest`: ejecuta pruebas instrumentadas si hay un emulador/dispositivo conectado.

Room exporta el esquema versionado en `core/data/schemas`; cualquier cambio de entidades debe revisar y versionar el esquema y añadir una migración explícita antes de cambiar la versión de base de datos.

## Límites actuales

- La base de datos parte de la versión 1; aún no hay usuarios con datos que requieran migración desde una versión anterior.
- La relación cartera-cuenta de broker está modelada, pero la gestión de cuentas y asignaciones no forma parte de esta pantalla mínima.
- No hay gráficos, proveedores de mercado, broker conectado, ejecución ni automatización.
- No se habilita operación real.
