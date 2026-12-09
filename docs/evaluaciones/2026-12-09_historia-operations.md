# Historia de OPERATIONS.md (archivo)

Historia archivada: contenido de `docs/OPERATIONS.md` y `docs/DEPENDABOT.md` hasta el 09/12/2026 que suponía un despliegue en servidor o un estado del repositorio ya superado; el estado vigente está en [OPERATIONS.md](../OPERATIONS.md). `DEPENDABOT.md` se fusionó en OPERATIONS y se eliminó.

## Supuestos de despliegue en servidor

Antes de decidir la app Android local-first, OPERATIONS asumía una instancia que podía exponerse en red:

- Si se exponía en una red o servidor, debía existir una barrera de acceso privada (autenticación en el perímetro, VPN o equivalente); la UI no protegía endpoints.
- Configuración por variables de entorno documentadas en un `.env.example` sin valores reales, validadas al arrancar.
- Copias de la "base transaccional" con frecuencia, cifrado, retención y prueba de restauración.
- Remitía a una "Issue #2" para el modo de despliegue; esa referencia no correspondía a ninguna decisión vigente.

Con la app local-first no hay servidor, endpoints ni `.env` de aplicación; los secretos se guardan cifrados en el dispositivo.

## Dependabot antes del wrapper

`DEPENDABOT.md` (en inglés) indicaba que el repositorio no tenía Gradle Wrapper y que Dependabot no podía proponer actualizaciones de la distribución de Gradle. El wrapper (`gradlew`, `gradle/wrapper/gradle-wrapper.properties`) se añadió después. También describía actualizaciones Gradle sin agrupar, una por dependencia, para revisar AGP, Kotlin, KSP, Compose y Room por separado; la política vigente agrupa minor/patch e ignora mayores.
