# Foundation Android

## Estado

Foundation es una base Android local-first para una instalación monousuario con múltiples carteras. El ledger es la fuente de verdad; efectivo y posiciones se reconstruyen a partir de sus eventos. La contabilidad sigue siendo una base inicial y no debe considerarse lista para producción.

## Ledger y correcciones

Los eventos son append-only. Una corrección se registra como un nuevo evento con un ID propio y `reversesEventId` apuntando al evento original. El evento compensatorio debe pertenecer a la misma cartera y repetir exactamente sus campos económicos (tipo, instrumento, moneda, cantidad, precio, comisión e importe de efectivo). No se permite compensar una compensación ni compensar dos veces el mismo evento.

La proyección excluye el evento original y su compensación y reconstruye el ledger efectivo completo. La corrección se rechaza si el historial restante deja efectivo o posiciones en un estado inválido. Así se evita introducir una inversión sintética de compra/venta que falsee comisiones o coste medio. El evento original nunca se modifica ni elimina.

El orden contable es por fecha efectiva y, para fechas iguales, por orden de inserción persistido en SQLite (`rowid`). El proyector de dominio conserva el orden recibido para los empates. No se ordena por ID, ya que el orden lexicográfico podría anteponer una compra a la aportación que la financia.

La escritura se valida dentro de una transacción Room: existencia de cartera e instrumento, coherencia de moneda, unicidad de IDs, reglas de compensación y proyección completa antes de insertar. Las claves foráneas siguen protegiendo las relaciones.

## Persistencia y esquema

La versión de base de datos continúa en 1 porque el lote de integridad del ledger no cambió entidades ni columnas; `reversesEventId` ya existía. No se necesita una migración para esa corrección de comportamiento. Room exporta el esquema durante los workflows como artefacto de verificación. Antes de cambiar entidades o versión, debe incorporarse al repositorio el JSON generado de Room y una migración explícita probada desde cada versión soportada.

## Workflows y pruebas

Desde la raíz, con JDK 17 y Android SDK Platform 36:

- `./gradlew test`: pruebas unitarias de dominio y persistencia Room bajo Robolectric.
- `./gradlew :app:assembleDebug`: compilación de validación.
- `./gradlew :app:bundleRelease`: generación del AAB de distribución.
- `./gradlew :core:data:connectedDebugAndroidTest`: pruebas instrumentadas con dispositivo o emulador conectado.

GitHub Actions separa las responsabilidades:

- **Android CI**: tests unitarios y compilación debug en cada PR y push a `main`; no arranca emulador ni genera el AAB.
- **Android Release Validation**: manual (`workflow_dispatch`) o al publicar un GitHub Release. Ejecuta tests, compilación debug y `bundleRelease`, y publica el AAB como artefacto descargable durante 30 días.
- **Android Nightly**: queda disponible solo bajo ejecución manual mientras se resuelve el entorno del emulador (Issue #48). No se considera validada la persistencia instrumentada hasta que `connectedDebugAndroidTest` se ejecute y pase.

El AAB se sube manualmente a Play Console. No se genera APK como entregable ni se publica automáticamente en Play Console. La firma release se configura mediante los cuatro secretos `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` y `ANDROID_KEY_PASSWORD`; sin ellos, el workflow puede generar un AAB no firmado que sirve para validar la compilación, pero no para distribuirlo en Play Console.
