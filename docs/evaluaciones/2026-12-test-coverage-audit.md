# Auditoría retrospectiva de tests — IP-53

**Fecha:** 2026-12-06  
**Base auditada:** `main` tras integrar PR #91  
**Alcance de las entregas integradas:** límites de reintento y validación de procedencia en precios EOD; parser CSV ECB; invariantes del ledger y transferencias; validación de ventana temporal FX en ECB/Frankfurter; y clasificación de reintentos/cancelación del worker FX.

## Inventario revisado

| Área | Tests existentes observados | Resultado de esta revisión |
|---|---|---|
| Rendimiento de cartera | `PortfolioPerformanceCalculatorTest` | Ya cubre P&L, comisiones, flujos y FX histórico/frescura. No duplicar en este lote. |
| TWR/MWR | `PortfolioReturnsCalculatorTest` | Casos manuales, flujos y escalas; ampliado en PR #79. |
| Ledger | `LedgerProjectorTest`, `AccountLedgerProjectorTest`, `LedgerMultiCurrencyReconciliationTest` | Cobertura funcional existente; auditoría combinatoria más profunda pendiente. |
| Room / migraciones | `PortfolioRepositoryTest`, `PortfolioDatabaseMigrationTest` y pruebas instrumentadas | Hay cobertura de persistencia y migración; la ejecución instrumentada depende de resolver el entorno nightly pospuesto. |
| FX | `FxObservationRepositoryTest`, `EcbFxSyncTest`, `DailyFxRateProviderSyncTest` y `EcbFxSyncWorkerTest` | Persistencia, revisiones y sincronización cubiertas. Se añaden casos de fallback integrado en worker y cancelación durante la llamada al proveedor. |
| Precios EOD | `MarketPriceObservationRepositoryTest`, `MarketPriceObservationSyncTest` | Se cubren agotamiento de reintentos, rechazo de observación futura y validación de procedencia del proveedor. |

## Cambios de esta auditoría

Se añadieron tests de caracterización exclusivamente sobre comportamiento ya implementado:

- PR #81: tres tests en `MarketPriceObservationSyncTest` para agotamiento de reintentos, observación futura y procedencia.
- PR #82: cinco tests en `EcbFxSyncTest` para dimensiones SDMX, divisas no solicitadas, fechas inválidas, deduplicación y conflictos.
- PR #83: dos tests en `LedgerProjectorTest` para IDs duplicados y reversiones retroactivas.
- PR #84: cuatro tests en `AccountLedgerProjectorTest` para límites de corrección de transferencias.
- PR #86: dos tests de casos límite del CSV ECB: filas sin valor y campos entrecomillados sin cierre.
- PR #88: clasificación de reintentos para Frankfurter/IO y propagación de cancelación desde el worker.
- PR #89: test de integración del fallback ECB→Frankfurter en el worker, persistencia exclusiva del snapshot alternativo y cancelación lanzada durante la llamada al proveedor.
- PR #90: caracterización de la reversión de una compra atribuida a una cuenta de broker, comprobando la reconstrucción simultánea de efectivo y posiciones en las proyecciones consolidada y por cuenta.
- PR #91: rechazo de una reversión de operación cuya cuenta de broker no coincide con la del evento original.

La suite `FallbackFxRateProviderTest` ya cubría selección de snapshot completo, fallback por error transitorio o snapshot vacío, no fallback ante error permanente y ausencia de mezcla de snapshots. `DailyFxRateProviderSyncTest` cubría la persistencia del snapshot alternativo a nivel de sincronización; el nuevo test del worker cierra la capa de integración superior.

Estos tests son de caracterización: no modifican código de producción. Para esta auditoría retrospectiva, el objetivo es proteger los contratos existentes y verificar que los tests fallan ante regresiones de esos contratos; no se atribuyen correcciones de producción ni evidencia RED de un defecto ya corregido.

## Corrección IP-54 — ventana de fechas FX

La validación de la ventana solicitada se ha separado de la validación point-in-time:

- ECB y Frankfurter rechazan cualquier fecha de observación anterior a `startDate` o posterior a `endDate`; ambos extremos son inclusivos.
- La validación se realiza durante el parseo completo, antes de que `EcbFxSync` invoque al repositorio, por lo que un lote mixto válido/inválido no deja persistencia parcial.
- Se conserva el control independiente `observedAt <= receivedAt`.
- Tests añadidos para ambos límites, límites inclusivos y ausencia de persistencia ante respuesta fuera de rango.

## Pendiente de auditoría

- Completar la revisión combinatoria de invariantes del ledger y transferencias; ya se cubren IDs duplicados, reversiones retroactivas, límites de corrección de transferencias, reversión de una compra atribuida a cuenta y rechazo de reversiones que cambian de cuenta.
- PR #92 amplía la caracterización de migración v1→v2: preserva los campos de una compra legacy y verifica además su efecto en efectivo consolidado/legacy y en la posición reconstruida (cantidad y coste medio con comisión). La ejecución instrumentada en dispositivo/emulador sigue pendiente porque el workflow nightly está pospuesto y Robolectric no la sustituye.
- Evaluar explícitamente la cancelación mientras una conexión HTTP bloqueante real está en curso. Los tests actuales prueban propagación de cancelación desde la frontera del proveedor, pero no afirman que `HttpURLConnection` sea interrumpible.
- Revisar la integridad y reconstrucción de proyecciones persistidas con casos de concurrencia y datos históricos, si la inspección de DAOs descubre huecos concretos.

No se declara cobertura completa del repositorio ni se usa porcentaje global como criterio de calidad.
