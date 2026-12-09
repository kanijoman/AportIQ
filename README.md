# AportIQ

**Herramienta privada de análisis, seguimiento y gestión asistida de inversiones.**

App Android local-first y monousuario por instancia: cada propietario gestiona sus carteras y cuentas de broker en su propio dispositivo. Universo: acciones y exposición a metales mediante instrumentos cotizados. No es un producto comercial ni ofrece asesoramiento.

> **Estado (diciembre de 2026):** contabilidad multicartera (ledger, efectivo, coste medio, FX), valoración EOD, controles de riesgo, paper trading supervisado, backtesting walk-forward e informes. **Ninguna estrategia está validada** y no hay conexión con un broker real: la ejecución será manual y asistida (AportIQ prepara y aprueba la orden; el usuario la ejecuta en su broker). AportIQ no hace cálculos fiscales.

La documentación técnica está en [`docs/`](docs/); el índice y las reglas de trabajo están en [CLAUDE.md](CLAUDE.md). El backlog vive en [GitHub Issues](https://github.com/kanijoman/AportIQ/issues), organizado en épicas.

## Requisitos

- JDK 17 (bytecode del dominio) y **JDK 21** para ejecutar Gradle y los tests (Robolectric con SDK 36 exige Java 21).
- Android SDK con `platforms;android-36` y `build-tools;36.0.0` (basta con las command-line tools; Android Studio es opcional).
- `local.properties` con `sdk.dir=...` (no se versiona).
- Python 3.10+ solo para los scripts de `scripts/` y la PoC de `tools/data-provider-poc`.

Instalación paso a paso, incluido Windows con rutas de usuario con espacios: [docs/OPERATIONS.md](docs/OPERATIONS.md).

## Arrancar

```powershell
.\gradlew.bat :app:assembleDebug        # APK debug en app/build/outputs/apk/debug/
```

El token de EODHD se introduce en la propia app y se guarda cifrado con Android Keystore; nunca en el repositorio.

## Tests

```powershell
.\gradlew.bat :core:domain:test :core:data:testDebugUnitTest :app:testDebugUnitTest
```

Todo cambio de código empieza por un test que falla (TDD). Antes de abrir un PR: `python scripts/pre_pr.py`. Detalle en [docs/TESTING.md](docs/TESTING.md).

## Principios

1. **Primero la contabilidad, después las señales**: el ledger es la fuente de verdad.
2. **La seguridad prevalece sobre la oportunidad**: datos obsoletos, costes desconocidos o controles incumplidos bloquean la operación.
3. **Simulación antes de dinero real**: backtesting y paper trading son obligatorios.
4. **Control humano**: ninguna orden sin aprobación vigente y ligada a su versión exacta.
5. **Trazabilidad completa** de datos, reglas y aprobaciones.

## Privacidad

No se suben al repositorio credenciales, tokens, extractos, saldos ni datos personales. Los datos financieros viven solo en el dispositivo del propietario.

## Aviso

AportIQ es una herramienta personal. Sus cálculos y señales no garantizan resultados ni sustituyen el criterio del titular; la decisión de inversión corresponde siempre al usuario.
