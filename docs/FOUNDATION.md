# Foundation Android 0.1

## Estado

Foundation es una base Android local-first para una instancia monousuario con múltiples carteras. El scaffold inicial está implementado y la persistencia valida los eventos antes de incorporarlos al ledger. No debe considerarse todavía una contabilidad lista para producción.

## Módulos

- `:app`: Android, Jetpack Compose y presentación.
- `:core:domain`: lógica contable pura Kotlin/JVM, sin dependencias Android.
- `:core:data`: Room, entidades, DAO y repositorios.

## Persistencia v1

Room/SQLite almacena carteras, cuentas de broker, relación cartera-cuenta, instrumentos y eventos del ledger. Los importes, cantidades y precios se almacenan como texto decimal para evitar pérdida de precisión por REAL/Double.

El ledger es append-only a nivel de repositorio: las correcciones no deben sobrescribir eventos históricos. La tabla conserva el campo `reversesEventId` para identificar correcciones compensatorias cuando se incorpore el flujo de reversión completo.

El repositorio valida la proyección completa del ledger dentro de una transacción Room antes de insertar cada evento. También comprueba que las compras y ventas referencian instrumentos existentes y que la moneda de la operación coincide con la moneda del instrumento. Los eventos de efectivo no pueden referenciar instrumentos.

Los eventos se ordenan por fecha efectiva y, para timestamps iguales, por su ID persistente. El mismo libro produce así una proyección reproducible independientemente del orden de lectura.

## Motor contable inicial

`LedgerProjector` proyecta efectivo por divisa y posiciones con coste medio ponderado. El coste de compra incluye comisiones; los ingresos netos de venta descuentan comisiones. El coste de las unidades vendidas se retira proporcionalmente con escala 16 y redondeo HALF_EVEN.

La fiscalidad, corporate actions, FX de valoración, reversos automáticos y reconciliación externa quedan fuera de esta primera iteración. No se debe interpretar el coste medio como cálculo fiscal.

## Pruebas y compilación

Desde la raíz del repositorio, con JDK 17 y Android SDK Platform 36:

- `./gradlew test`: ejecuta pruebas unitarias del dominio y pruebas Room bajo Robolectric.
- `./gradlew :app:assembleDebug`: compila la aplicación Android para validación; no se publica como artefacto.
- `./gradlew :app:bundleRelease`: genera el Android App Bundle (AAB) de distribución.
- `./gradlew connectedDebugAndroidTest`: ejecuta pruebas instrumentadas si hay un emulador/dispositivo conectado.

GitHub Actions ejecuta tests, compilación debug y generación de AAB. El AAB queda disponible como artefacto descargable de la ejecución durante 30 días. No se genera ni publica un APK.

### Firma de release

Para obtener un AAB firmado, configura estos GitHub Actions Secrets en el repositorio:

- `ANDROID_KEYSTORE_BASE64`: contenido del keystore codificado en Base64.
- `ANDROID_KEYSTORE_PASSWORD`: contraseña del keystore.
- `ANDROID_KEY_ALIAS`: alias de la clave.
- `ANDROID_KEY_PASSWORD`: contraseña de la clave.

El workflow decodifica el keystore en el directorio temporal del runner y no lo guarda en el repositorio ni en los artefactos. Gradle firma el bundle cuando están presentes los cuatro valores. Si no se han configurado, se genera un AAB sin firmar para validar el proceso; ese archivo no se puede subir a Play Console. Si solo se configura una parte de los secretos, la compilación falla para evitar un falso resultado de release válido.

El versionado de CI usa el número de ejecución como `versionCode` y `0.1.<run_number>` como `versionName`. Para futuras versiones comerciales deberá establecerse una política de versionado estable y monotónica.

La subida a Google Play Console es manual. El workflow solo construye y conserva el AAB; no usa credenciales de Play Console ni publica automáticamente.

## Límites actuales

- La base de datos parte de la versión 1; aún no hay usuarios con datos que requieran migración desde una versión anterior.
- La relación cartera-cuenta de broker está modelada, pero la gestión de cuentas y asignaciones no forma parte de esta pantalla mínima.
- No hay gráficos, proveedores de mercado, broker conectado, ejecución ni automatización.
- No se habilita operación real.
