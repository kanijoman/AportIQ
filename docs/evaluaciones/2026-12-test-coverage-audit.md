# Auditoría retrospectiva de tests — IP-53

**Fecha:** 2026-12-06  
**Base auditada:** `main` tras integrar PR #87  
**Alcance de las entregas integradas:** límites de reintento y validación de procedencia en precios EOD; parser CSV ECB; invariantes del ledger y transferencias; y validación de ventana temporal FX en ECB/Frankfurter.

## Inventario revisado

| Área | Tests existentes observados | Resultado de esta revisión |
|---|---|---|
| Rendimiento de cartera | `PortfolioPerformanceCalculatorTest` | Ya cubre P&L, comisiones, flujos y FX histórico/frescura. No duplicar en este lote. |
| TWR/MWR | `PortfolioReturnsCalculatorTest` | Casos manuales, flujos y escalas; ampliado en PR #79. |
| Ledger | `LedgerProjectorTest`, `AccountLedgerProjectorTest`, `LedgerMultiCurrencyReconciliationTest` | Cobertura funcional existente; auditoría más profunda separada. |
| Room / migraciones | `PortfolioRepositoryTest`, `PortfolioDatabaseMigrationTest` y pruebas instrumentadas | Hay cobertura de persistencia y migración; la ejecución instrumentada depende de resolver el entorno nightly pospuesto. |
| FX | `FxObservationRepositoryTest`, `EcbFxSyncTest`, `DailyFxRateProviderSyncTest` y `EcbFxSyncWorkerTest` | Persistencia, revisiones y sincronización tienen tests. Se amplía ahora la matriz del parser ECB con validación de dimensiones, fechas, divisas solicitadas y duplicados/conflictos. |
| Precios EOD | `MarketPriceObservationRepositoryTest`, `MarketPriceObservationSyncTest` | Se detectaron huecos concretos en agotamiento de reintentos, rechazo de observación futura y validación de procedencia del proveedor. |

## Cambios de esta entrega

Se añadieron tres tests de caracterización a `MarketPriceObservationSyncTest` (PR #81), cinco a `EcbFxSyncTest` (PR #82), dos a `LedgerProjectorTest` (PR #83) y cuatro a `AccountLedgerProjectorTest` (lote actual):

1. Una excepción retryable termina exactamente en `maxAttempts`, con una espera entre intentos y sin persistencia.
2. Una observación cuyo timestamp de mercado es posterior al instante de recepción actual se rechaza antes de escribir.
3. Una observación atribuida a un proveedor distinto del solicitado se rechaza antes de escribir.\n\nEn el parser ECB, los nuevos tests verifican rechazo de dimensiones inesperadas, moneda no solicitada y fecha inválida; además, comprueban deduplicación de filas idénticas y rechazo de valores contradictorios para la misma identidad.

Son tests exclusivamente de comportamiento ya implementado: no se modifica código de producción. Por ello no se espera una fase RED que revele un defecto; el objetivo es cerrar huecos de regresión en validaciones existentes y comprobar que el comportamiento actual permanece GREEN.

## Worker FX — clasificación de reintentos y cancelación

La revisión de `EcbFxSyncWorker` detectó que faltaba caracterizar la política de errores de Frankfurter/IO y la propagación de cancelación. Se añaden tests de caracterización para:
- Reintentar errores Frankfurter marcados como transitorios y excepciones `IOException`.
- No reintentar errores Frankfurter permanentes ni errores de validación (`IllegalArgumentException`).
- Propagar `CancellationException` sin convertirla en `Result.Failure` o `Result.Retry`, y sin persistencia.

La suite `FallbackFxRateProviderTest` ya cubría selección de snapshot completo, fallback por error transitorio o snapshot vacío, no fallback ante error permanente y ausencia de mezcla de snapshots; no se duplican esos casos.

## Corrección IP-54 — ventana de fechas FX

La validación de la ventana solicitada se ha separado de la validación point-in-time:
- ECB y Frankfurter rechazan cualquier fecha de observación anterior a `startDate` o posterior a `endDate`; ambos extremos son inclusivos.
- La validación se realiza durante el parseo completo, antes de que `EcbFxSync` invoque al repositorio, por lo que un lote mixto válido/inválido no deja persistencia parcial.
- Se conserva el control independiente `observedAt <= receivedAt`.
- Tests añadidos para ambos límites, límites inclusivos y ausencia de persistencia ante respuesta fuera de rango.

## Pendiente de auditoría

- Completar matriz de casos límite del parser CSV ECB (filas vacías y campos entrecomillados sin cierre quedan cubiertos en PR #86). La validación de la ventana solicitada se implementa en IP-54 (#85), con tests de ambos proveedores y de persistencia atómica.
- Completar revisión de invariantes del ledger y transferencias con casos combinatorios; ya se cubren IDs duplicados, reversiones retroactivas y límites de corrección de transferencias.
- Verificar migraciones Room en dispositivo/emulador compatible; el workflow nightly sigue pospuesto y no se considera sustituido por Robolectric.
- Completar la revisión de workers FX con casos de integración de fallback a nivel worker y cancelación en la frontera de ejecución del worker; la clasificación retryable/no retryable y la propagación de cancelación quedan caracterizadas en este lote. La selección de fallback ya tiene cobertura unitaria en `FallbackFxRateProviderTest`.

No se declara cobertura completa del repositorio ni se usa porcentaje global como criterio de calidad.
