# Sincronización EOD programada y estado operativo

**Fecha:** 8 de diciembre de 2026  
**Issue:** #169  
**Proveedor inicial:** EODHD

## Programación

- `AportIqApplication` registra un único trabajo periódico `eodhd-market-price-sync` con `ExistingPeriodicWorkPolicy.KEEP`.
- Cadencia nominal de 24 horas con ventana flexible de 6 horas y requisito de conectividad.
- WorkManager puede aplazar la ejecución por batería, sistema o conectividad. No representa una orden de sincronización exacta al cierre de cada bolsa.
- Se conserva el botón manual de sincronización.
- La programación periódica no depende de que haya token o mappings en el momento de crearla; así, configurar EODHD más tarde no exige reinstalar ni recrear el trabajo.

## Comportamiento del worker

1. Lee el token desde Android Keystore a través de `EodhdCredentialStore`; nunca lo copia a `WorkData` ni a preferencias de estado.
2. Si no hay credencial, registra `NOT_CONFIGURED` y termina esa ejecución sin retry inmediato. El trabajo periódico permanece programado.
3. Resuelve listings activos con mappings EODHD verificados y vigentes a través de `EodhdMarketPriceSyncUseCase`.
4. Consulta una ventana solapada de 30 días para recuperar retrasos, festivos y revisiones.
5. Los errores transitorios de proveedor y de transporte solicitan `Result.retry()` con backoff exponencial. Errores permanentes y ausencia de mappings se registran sin reintento inmediato, pero no cancelan el ciclo periódico.
6. La cancelación de coroutine se propaga.

## Idempotencia y revisiones

La identidad del precio de mercado incluye instrumento, listing, moneda, timestamp de sesión, fuente y base de ajuste.

- Si se vuelve a descargar el mismo cierre con el mismo valor numérico y otro timestamp de recepción, no se inserta una fila adicional.
- Si el proveedor corrige el valor de una sesión, se añade una revisión append-only con un timestamp de recepción posterior.
- La consulta as-of sigue devolviendo la última revisión que ya se había recibido en el instante consultado.
- El DAO valida e inserta el lote dentro de una transacción; no se ocultan revisiones con el mismo valor ni se sobrescriben observaciones históricas.

## Estado persistido

SharedPreferences de aplicación guarda solo:
- timestamp del último intento;
- timestamp de la última sincronización correcta;
- número de observaciones de la última sincronización correcta;
- resultado (`NOT_CONFIGURED`, `SUCCEEDED`, `EMPTY`, `RETRYABLE_FAILURE` o `PERMANENT_FAILURE`);
- nombre de clase de error, nunca el mensaje ni la URL.

El estado se restaura al abrir la pantalla. Un fallo conserva la última sincronización correcta y el número de cierres de esa ejecución. Tanto la sincronización manual como la programada actualizan el mismo estado.

## Validación TDD

- Worker: test-first, RED de comportamiento en CI #812 (seis escenarios fallan contra el scaffold); GREEN tras implementar el worker, clasificación de errores y estado persistido.
- Scheduler: prueba de idempotencia de `schedule()` y unicidad de `WorkManager` en CI #820 (verde).
- Replay EOD: RED en CI #821: el replay idéntico con nueva recepción desplazaba indebidamente la revisión visible (expected receipt 105, actual 120).
- GREEN: DAO consulta la última revisión por identidad de sesión, omite replays de igual valor numérico y conserva como nueva fila una corrección real. Validación final pendiente en CI del HEAD de esta rama.
- Se mantienen fuera de alcance los Compose UI tests, en cuarentena.

## Límites

- WorkManager es eventual, no exacto.
- No se ejecutan órdenes ni se sincroniza intradía.
- La validación autenticada real con una cuenta EODHD sigue pendiente.
- No se valida aquí cobertura, licencia o plan comercial del proveedor.
- La ventana solapada es de 30 días; no constituye un backfill completo.