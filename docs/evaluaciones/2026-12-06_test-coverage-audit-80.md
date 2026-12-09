# Auditoría retrospectiva de tests — IP-53 (#80)

> Equivalencias de identificadores internos: IP-53 = #80, IP-54 = #115, IP-55..IP-61 = #116..#122, IP-62..IP-65 = #152..#155, IP-48 = #48.

**Fecha:** 2026-12-07  
**Base auditada:** `main` tras integrar PR #113  
**Alcance de las entregas integradas:** límites de reintento y validación de procedencia en precios EOD; parser CSV ECB; invariantes del ledger y transferencias; validación de ventana temporal FX en ECB/Frankfurter; clasificación de reintentos/cancelación del worker FX; preservación de operaciones legacy en migraciones Room; aislamiento por cuenta; y contrato neutral de broker.

## Inventario revisado

| Área | Tests existentes observados | Resultado de esta revisión |
|---|---|---|
| Rendimiento de cartera | `PortfolioPerformanceCalculatorTest` | Ya cubre P&L, comisiones, flujos y FX histórico/frescura. No duplicar en este lote. |
| TWR/MWR | `PortfolioReturnsCalculatorTest` | Casos manuales, flujos y escalas; ampliado en PR #79 y #100. |
| Ledger | `LedgerProjectorTest`, `AccountLedgerProjectorTest`, `LedgerMultiCurrencyReconciliationTest` | Cubre IDs, reversiones, transferencias emparejadas/corregidas, conciliación multimoneda y aislamiento de efectivo/posiciones por cuenta. |
| Room / migraciones | `PortfolioRepositoryTest`, `PortfolioDatabaseMigrationTest`, `PortfolioDatabaseTransactionTest` y pruebas instrumentadas | Persistencia, atomicidad del par de transferencia, rollback del segundo INSERT y migración v1→v2 caracterizados. La ejecución instrumentada depende de resolver el entorno nightly pospuesto. |
| FX | `FxObservationRepositoryTest`, `EcbFxSyncTest`, `DailyFxRateProviderSyncTest` y `EcbFxSyncWorkerTest` | Persistencia, revisiones, validación temporal, fallback, clasificación de errores y cancelación en la frontera del proveedor cubiertos. |
| Precios EOD | `MarketPriceObservationRepositoryTest`, `MarketPriceObservationSyncTest` | Se cubren agotamiento de reintentos, rechazo de observación futura y validación de procedencia del proveedor. |
| Broker | `BrokerPortContractTest` | PR #114 amplía idempotencia, recuperación de envío ambiguo, aislamiento por cuenta, filtrado de órdenes y validación de solicitudes. |

## Cambios de esta auditoría

- PR #100 (lote 2): añade caracterización de límites TWR/MWR no cubiertos por la suite actual y reconstrucción exacta de posición/coste/efectivo al revertir una venta parcial. No cambia producción.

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
- PR #92: migración v1→v2 preserva una compra legacy y su efecto en efectivo consolidado/legacy y posición (cantidad y coste medio con comisión).

La suite `FallbackFxRateProviderTest` ya cubría selección de snapshot completo, fallback por error transitorio o snapshot vacío, no fallback ante error permanente y ausencia de mezcla de snapshots. `DailyFxRateProviderSyncTest` cubría la persistencia del snapshot alternativo a nivel de sincronización; el test del worker cierra la capa de integración superior.

Estos tests son de caracterización: no modifican código de producción. Para esta auditoría retrospectiva, el objetivo es proteger los contratos existentes y verificar que los tests fallan ante regresiones de esos contratos; no se atribuyen correcciones de producción ni evidencia RED de un defecto ya corregido.

## Corrección IP-54 — ventana de fechas FX

La validación de la ventana solicitada se ha separado de la validación point-in-time:

- ECB y Frankfurter rechazan cualquier fecha de observación anterior a `startDate` o posterior a `endDate`; ambos extremos son inclusivos.
- La validación se realiza durante el parseo completo, antes de que `EcbFxSync` invoque al repositorio, por lo que un lote mixto válido/inválido no deja persistencia parcial.
- Se conserva el control independiente `observedAt <= receivedAt`.
- Tests añadidos para ambos límites, límites inclusivos y ausencia de persistencia ante respuesta fuera de rango.

## Lote 3 — invariantes de ledger por cuenta y transferencias

En esta entrega de caracterización (solo tests, sin cambios de producción) se amplía la cobertura de:

- Reconciliación independiente de efectivo por moneda entre cuentas, nivel cartera y eventos legacy no atribuidos.
- Corrección de transferencias a través de `PortfolioRepository.correctTransfer`: una pareja inversa válida restaura el efectivo de ambas cuentas y mantiene el consolidado.
- Rechazo de una corrección cuando la cuenta destino ya ha consumido parte del efectivo; el ledger persistido permanece idéntico tras el fallo.
- Aislamiento de consultas por cuenta cuando una misma cuenta de broker está vinculada a varias carteras, y rechazo de consultas con una cuenta no vinculada.

Los nuevos tests caracterizan contratos ya implementados. No se afirma que un test retrospectivo produzca un RED previo al cambio histórico ni que la cobertura instrumentada haya sido ejecutada en dispositivo.

## Lote 4 — aislamiento de efectivo y posiciones por cuenta

En esta entrega de caracterización (solo tests, sin cambios de producción) se añaden tres escenarios que no estaban cubiertos explícitamente por la matriz anterior:

- Una compra en una cuenta sin efectivo disponible se rechaza aunque otra cuenta de la misma cartera tenga efectivo suficiente.
- Una retirada en una cuenta sin efectivo se rechaza aunque otra cuenta tenga saldo.
- Una venta se rechaza cuando el instrumento solo está en otra cuenta del mismo portfolio; la posición consolidada no puede ocultar la falta de posición en la cuenta operadora.

Estos casos verifican que la proyección consolidada no permita compensar efectivo o posiciones entre cuentas de broker. Los tests esperan el rechazo al proyectar las vistas por cuenta y no modifican producción. Son caracterización retrospectiva: no se afirma un RED histórico.

## Lote 5 — contrato neutral de broker

PR #114 amplía exclusivamente `BrokerPortContractTest` y el fake en memoria; no cambia producción:

- El mismo `clientOrderId` queda aislado por cuenta broker, y las consultas no cruzan órdenes entre cuentas.
- Una respuesta `Unknown` tras un envío ambiguo se resuelve al repetir la misma clave: se devuelve la orden existente y no se duplica el envío.
- `listOrders` respeta simultáneamente cuenta y estado.
- La matriz de validación cubre identificadores obligatorios, divisa ISO de tres letras, cantidad positiva y coherencia de precios con MARKET/LIMIT/STOP.
- El resultado inyectado en el fake se consume una sola vez, evitando que una respuesta ambigua simulada contamine reintentos posteriores.

Son pruebas de caracterización del contrato integrado en PR #113; no se afirma RED histórico ni se altera el comportamiento de producción.

## Pendiente de auditoría

- La revisión de proyecciones y transferencias ha cubierto IDs, reversiones, parejas/correcciones, rollback transaccional, conciliación multimoneda y aislamiento por cuenta. No se declara cobertura combinatoria exhaustiva.
- Ejecutar en dispositivo/emulador los tests instrumentados de persistencia y migración cuando se resuelva el nightly (#48). El CI rápido no ejecuta esos tests.
- Evaluar explícitamente la cancelación mientras una conexión HTTP bloqueante real está en curso. Los tests actuales prueban propagación de cancelación desde la frontera del proveedor, pero no afirman que `HttpURLConnection` sea interrumpible.
- La cobertura autenticada de mercado/FX continúa bloqueada por la falta de secretos EODHD/Twelve Data (#78); no se puede certificar cobertura real del proveedor sin esas credenciales.
- La ejecución real de brokers permanece fuera de alcance: PR #113 solo introduce el puerto y el fake de pruebas.

No se declara cobertura completa del repositorio ni se usa porcentaje global como criterio de calidad.


## Actualización de cierre IP-53 — 7 dic 2026

**Base:** `main` tras PR #148; PR #149 sigue abierto y pendiente de CI fast.

### T1 — Ledger, cuentas y motor financiero: revisión completada

La revisión adicional de `LedgerProjectorTest`, `AccountLedgerProjectorTest`, `ListingLedgerProjectionTest`, `PortfolioRepositoryTest` y de `LedgerProjector` confirma cobertura explícita de:

- Orden estable de eventos con el mismo timestamp, coste medio ponderado, ventas parciales y liquidación total.
- Rechazo de efectivo insuficiente, ventas sin posición/cantidad suficiente, fees negativos y movimientos BUY/SELL que no cuadran con el efectivo.
- IDs duplicados, reversión desconocida/duplicada/retroactiva o con economía/atribución/listing alterados.
- Transferencias incompletas, duplicadas, mal orientadas, entre la misma cuenta, con moneda/importe/fecha no coincidentes, y correcciones inválidas o no financiables.
- Conciliación de efectivo por moneda, separación entre cuentas, cartera y legacy, aislamiento de posiciones por cuenta y listing, y agregación consolidada posterior a la proyección por cuenta.
- Contratos de repositorio para pertenencia de cuentas a cartera, persistencia, atomicidad y reversión/corrección.

PR #143 añadió un caso de regresión real para ventas de una cuenta sin redistribuir el coste de las demás. No se ha identificado otro hueco crítico de T1 que justifique añadir tests redundantes en este cierre. Esto no equivale a cobertura combinatoria exhaustiva ni a una certificación formal del motor financiero.

### T2 — Room: completado

PRs #144–#147 cubren la migración directa v2→v3 y la ruta histórica v1→v3, conservación de datos legacy, claves foráneas/restricciones, rollback real de transacciones, idempotencia de cuenta manual y atomicidad de reversión/transferencias. Los tests son Room/Robolectric ejecutables en el CI unitario; no sustituyen la ejecución instrumentada en dispositivo/emulador, que sigue pospuesta junto con nightly (#48).

### T3 — Aplicación y transporte: pendiente de validación

- PR #148 añadió pruebas Compose/Robolectric de flujos de cartera, efectivo, cuentas, transferencias/correcciones y operaciones BUY/SELL con listing, además de la frontera HTTP real y cancelación durante lectura bloqueante. Se integró por decisión explícita, pero no tuvo CI fast: GitHub Actions falló antes de crear jobs.
- PR #149 corrige los hallazgos de revisión (import Compose, reemplazo de campos, aserciones exactas, acciones de AlertDialog y dispatcher IO para el test HTTP). Su código está pendiente de ejecución real; no se considera T3 cerrado hasta que compile y pase.
- La prueba de cancelación caracteriza que el test no bloquea el dispatcher de la coroutine; no demuestra que `HttpURLConnection` sea interrumpible en producción.

### Matriz de estado y evidencia

| Bloque | Comportamiento protegido | Evidencia integrada | Estado |
|---|---|---|---|
| T1 | Ledger, cuentas, posiciones, listings, efectivo, reversión y transferencias | PRs #81–#93, #100, #125–#143; CI fast verde en #143 | Revisado; sin gap crítico adicional identificado |
| T2 | Migraciones, FK, restricciones, atomicidad, rollback e idempotencia Room | PRs #144–#147; CI fast verde en #144–#147 | Completado |
| T3 | Flujos Compose y cancelación en transporte HTTP | PR #148 sin CI; reparaciones en PR #149 sin CI por incidencia de Actions | Pendiente de CI fast |
| T4 | Matriz comportamiento→test→evidencia y limitaciones | Este documento | Actualizado; cierre condicionado a T3 |

### Limitaciones que permanecen

- El CI fast ejecuta `./gradlew test :app:assembleDebug`; no ejecuta `connectedDebugAndroidTest` ni sustituye device/emulator tests.
- Nightly/emulador (#48) sigue pospuesto.
- La cancelación de una llamada HTTP bloqueante real no se declara garantizada.
- Los tests autenticados de EODHD/Twelve Data y la ejecución real de brokers siguen fuera de este alcance.
- Los fallos de arranque de GitHub Actions (#591–#593) son fallos de infraestructura sin jobs; no constituyen resultados de compilación o tests.

**Criterio de cierre IP-53:** T1 revisado, T2 completado, T3 pendiente de validación de PR #149 y T4 documentado. No iniciar los refactors DRY/SOLID hasta validar T3 cuando Actions se recupere.


## Estrategia de testing por niveles y cobertura entre capas — IP-53/IP-54

**Decisión acordada: 7 dic 2026.** La cobertura se evalúa por niveles complementarios; una capa aislada no demuestra que el recorrido completo funcione.

### Niveles de prueba

1. **Unit tests:** reglas de dominio, cálculos, validadores, políticas y transformaciones puras.
2. **Component/integration tests:** colaboración de componentes concretos, especialmente repositorios, DAOs, Room, transacciones, migraciones y proyecciones.
3. **Contract tests:** compatibilidad de interfaces y contratos entre módulos: identidad de instrumentos/listings, divisas, errores, idempotencia, ventanas temporales, cancelación y formatos.
4. **Cross-layer integration tests:** recorrido de datos y control entre capas, por ejemplo UI/ViewModel → caso de uso/repositorio → Room/ledger → proyección/estado observable.
5. **UI integration tests:** interacción Compose real con formularios, selección de cartera/cuenta/listing, acciones, navegación y feedback. Deben comprobar efectos de negocio, no solo presencia de controles o mensajes.
6. **End-to-end tests:** journeys críticos desde la acción del usuario hasta el resultado persistido y recuperado, incluyendo reinicio/recreación de la Activity o reapertura de la aplicación cuando sea relevante.

No se exige que todos los escenarios tengan E2E. La estrategia es una pirámide equilibrada: muchos unit tests, integración suficiente para las fronteras entre componentes/capas y un conjunto pequeño de journeys E2E de alto valor.

### Reglas de cobertura

- Ninguna operación financiera crítica se considera protegida únicamente por unit tests: requiere al menos una prueba de integración entre capas que valide el efecto contable y su persistencia.
- Los journeys críticos deben comprobar resultado observable y estado persistido; cuando aplique, también la recuperación posterior.
- No basta con comprobar que se invocó una función o apareció un snackbar genérico. Se verifican cantidad, coste, efectivo, divisa, cuenta, listing y estado resultante según corresponda.
- La matriz cruza escenario funcional × nivel de prueba y registra test/clase, capa, resultado esperado, evidencia CI y limitaciones.
- La ausencia de una prueba en un nivel se declara explícitamente; no se infiere cobertura por tener pruebas en niveles adyacentes.
- No se persiguen porcentajes globales como objetivo aislado ni se duplican tests sin valor adicional.
- Los tests E2E no sustituyen los tests unitarios/contractuales; cada nivel localiza fallos con distinta precisión y coste.
- El CI fast actual ejecuta tests unitarios/Robolectric y assembleDebug; no equivale a instrumented tests en dispositivo/emulador. Mantener esta limitación visible mientras nightly/emulador (#48) siga pospuesto.

### Matriz funcional inicial obligatoria

| Escenario | Unit | Component / contract | Cross-layer / UI | E2E |
|---|---|---|---|---|
| Crear cartera/cuenta | Validaciones e invariantes | Repositorio, Room, FK y atomicidad | Formulario → repositorio → estado | Crear, reabrir y recuperar cartera/cuenta |
| Crear instrumento/listing | Identidad, moneda y normalización | Repositorio/Room y constraints | Selección y alta desde UI | Recuperar listing y usarlo en una operación |
| BUY | Cantidad, coste, comisión, divisa y límites | Ledger/repositorio/Room | Selección listing/cuenta → BUY → saldo y posición | Registrar BUY, recrear app y comprobar saldo/posición |
| SELL | Cantidad, coste realizado y comisión | Ledger/repositorio/Room | SELL → saldo, cantidad y coste restante | BUY + SELL y recuperación de resultado |
| Efectivo/transferencia | Signos, moneda y límites | Atomicidad y conciliación entre cuentas | Formulario → ambas cuentas y consolidado | Transferir, reabrir y comprobar ambos saldos |
| Corrección/reversión | Reglas de reversión | Idempotencia, referencias y rollback | Confirmación UI → ledger actualizado | Corregir/revertir y comprobar persistencia |
| Errores y cancelación | Clasificación y propagación | Contratos de transporte/repositorio | Estado UI recuperable y sin éxito falso | Journey solo donde el entorno sea determinista |

La matriz es un inventario inicial, no una afirmación de que todos los cruces estén ya cubiertos. Cada celda debe enlazar a evidencia real o marcarse como gap/no aplicable con justificación.

### Issues de seguimiento

- IP-62: estrategia, inventario y matriz por niveles.
- IP-63: integración entre capas para operaciones financieras críticas.
- IP-64: journeys E2E críticos y persistencia/recuperación.
- IP-65: auditoría y cobertura de contratos en fronteras entre módulos.

### Orden y alcance

- Mantener T3 (#80) como trabajo inmediato: reparar y validar los tests Compose/HTTP ya incorporados; diagnosticar el BUY con el árbol semántico y no cambiar producción sin identificar el fallo.
- IP-62 formaliza la matriz y evidencia; IP-63 e IP-65 completan los gaps de integración/contrato existentes dentro del alcance IP-53.
- IP-64 define y añade un conjunto acotado de E2E de máximo valor, priorizando BUY/SELL, efectivo/transferencias, recuperación de cartera y reversión.
- Todo este trabajo protege comportamiento ya existente. No introducir funcionalidades, proveedores, adaptadores, ejecución real de brokers ni rediseño.
- IP-54 Fase 2 (IP-59–IP-61) no empieza hasta que IP-53 esté cerrada con evidencias y limitaciones explícitas.


## Refuerzo de calidad de los tests — 7 dic 2026

La revisión del flujo UI BUY/SELL en PR #149 ha descubierto dos defectos del propio escenario de prueba, sin defecto de producción:

- El primer test intentaba comprar un listing USD desde una cartera EUR sin financiar efectivo USD. El ledger rechazó correctamente el BUY por efectivo insuficiente; el test no había satisfecho la precondición económica. Se corrigió ingresando 200 USD antes de la compra.
- La siguiente ejecución completó BUY y SELL, pero falló al buscar exactamente `1 uds.`. La UI presenta la posición dentro de una línea contextual con instrumento, listing, moneda, cantidad y coste medio. La aserción exacta no reflejaba el contrato de presentación. Se reemplazó por una comprobación contextual: `USD: 1 uds. · coste medio 50.5`.

Estos incidentes obligan a añadir los siguientes controles a la revisión de calidad:

1. **Precondiciones explícitas:** cada test documenta y prepara estado inicial, fondos por moneda, cuenta, listing, permisos y cualquier otra condición necesaria. Una operación rechazada por otra precondición no valida la regla negativa que el test pretendía cubrir.
2. **Resultado completo:** para operaciones financieras, comprobar el efecto observable en saldo, cantidad, coste medio, moneda, cuenta y listing, según aplique. Un mensaje de éxito no basta.
3. **Aserciones ligadas al contrato real:** contrastar las cadenas y estructuras esperadas con el modelo/UI real. Evitar tanto coincidencias demasiado amplias (falsos positivos) como coincidencias exactas que ignoran contexto legítimo.
4. **Pruebas negativas con causa:** verificar no solo que la operación falla, sino que falla por la razón esperada y que no deja persistencia ni efectos parciales.
5. **Revisión de sensibilidad:** cuando sea práctico, aplicar mutaciones controladas a reglas críticas (por ejemplo, coste medio, efectivo o atribución por cuenta) y comprobar que la suite detecta el cambio. No se convierte en una meta de porcentaje ni bloquea el cierre si la infraestructura no lo soporta; se documentan alcance y evidencia.

### Checklist mínimo antes de aceptar un test financiero

- [ ] Estado inicial y precondiciones de negocio válidos y explícitos.
- [ ] Cuenta, listing y moneda de negociación identificados sin inferencias implícitas.
- [ ] Cantidades, importes, comisiones y resultados esperados calculados independientemente del código bajo prueba.
- [ ] Se comprueban tanto el resultado observable como el estado persistido cuando el nivel de prueba lo permite.
- [ ] Las aserciones no admiten prefijos/sufijos que oculten resultados incorrectos y tampoco contradicen el formato real del contrato.
- [ ] En pruebas negativas, se comprueba la causa del rechazo y la ausencia de cambios parciales.
- [ ] La prueba falla ante una regresión representativa, no solo ante una ausencia accidental de UI.

Este checklist se aplica progresivamente al inventario IP-62 y a los nuevos tests IP-63/IP-64/IP-65. La revisión de mutaciones se usa de forma selectiva en reglas críticas, no como sustituto de la matriz escenario × nivel.


---

## Auditoría detallada IP-62 + IP-65 — 7 dic 2026

**Base:** `main` en `ce28f420c199a19d5eafe07abc966487d8c65873`.  
**CI:** workflow `Android CI / verify`, tarea `./gradlew test :app:assembleDebug`. Esta tarea ejecuta los tests unitarios/Robolectric de los módulos y ensambla la app; no ejecuta instrumented/device tests.

### Estado T3 post-merge

La incidencia del run main #629 no se reprodujo al reintentar el job `verify`: el reintento terminó en `success`. Por tanto, los tests T3 de PR #149 han pasado CI fast post-merge. Se registra como intermitencia no reproducida; no se atribuye causa raíz ni se afirma que la intermitencia esté eliminada. El nightly/emulador (#48) sigue pospuesto.

### Inventario de evidencia por nivel

| Nivel | Evidencia actual en main | Qué demuestra | Límite |
|---|---|---|---|
| Unit | `LedgerProjectorTest`, `AccountLedgerProjectorTest`, `ListingLedgerProjectionTest`, `PortfolioPerformanceCalculatorTest`, `PortfolioReturnsCalculatorTest`, `PreTradeRiskEvaluatorTest`, `RiskProfileResolverTest`, `RiskProfileValidatorTest`, `InstrumentListingContractTest` | Reglas de dominio, cálculos, atribución, identidad y validaciones puras. | No demuestra persistencia, UI ni recorrido completo. |
| Component / integration | `PortfolioRepositoryTest`, `PortfolioAccountOperationsTest`, `PortfolioDatabaseTransactionTest`, `PortfolioDatabaseLedgerAtomicityTest`, `PortfolioDatabaseMigrationTest`, `PortfolioDatabaseManualAccountTransactionTest`, `PortfolioDatabaseDeviceTest`, `PortfolioDatabaseMigrationDeviceTest`, `InstrumentListingPersistenceTest`, `FxObservationRepositoryTest`, `MarketPriceObservationRepositoryTest` | Colaboración de repositorio/DAO/Room, constraints, transacciones, migraciones, rollback, idempotencia y persistencia de observaciones. | Los tests `androidTest` instrumentados no forman parte del workflow fast actual; su ejecución depende del entorno device/nightly. |
| Contract | `InstrumentListingContractTest`, `BrokerPortContractTest`, `EcbFxProviderBoundaryTest`, `EcbFxProviderTest`, `FrankfurterFxProviderTest`, `MarketPriceObservationSyncTest`, `ListingScopedMarketPriceObservationSyncTest`, `UrlConnectionEcbFxTransportTest` | Contratos explícitos de identidad/listing/mapping, broker neutral, formatos y ventanas FX, procedencia de precios, respuesta HTTP, reintentos y cancelación. | Los contratos de un fake no certifican un broker real; las pruebas locales HTTP no certifican servicios externos ni cancelabilidad general de `HttpURLConnection`. |
| Cross-layer integration | `MainActivityUiFlowTest` (flujos Compose → repositorio → Room/ledger → estado visible); `EcbFxSyncWorkerTest` (worker → proveedor/fallback → persistencia). | Algunos recorridos entre capas existentes con resultado observable y/o persistido. | No cubre exhaustivamente todas las operaciones críticas ni todos los estados; los huecos restantes pertenecen a IP-63. |
| UI integration | `MainActivityUiFlowTest.cashOperationsAndTransferCorrectionRemainAvailableThroughTheUi` y `MainActivityUiFlowTest.listingAwareBuyAndSellUseTheTradingCurrencyAndKeepThePosition`. | Interacción Compose real en Robolectric para efectivo/transferencias/correcciones y BUY/SELL listing-aware. | No es ejecución en dispositivo; no confundir con instrumented UI tests. |
| End-to-end | **Gap explícito.** No se identifica actualmente un journey E2E que demuestre de extremo a extremo acción de usuario, persistencia, recreación/reapertura y recuperación. | — | Se planifica y cubre en IP-64, no se atribuye a los tests Compose actuales. |

### Matriz escenario × nivel: estado y referencias

| Escenario | Unit | Component / contract | Cross-layer / UI | E2E |
|---|---|---|---|---|
| Crear cartera/cuenta | Validaciones de dominio donde aplican | `PortfolioRepositoryTest`, `PortfolioAccountOperationsTest`, `PortfolioDatabaseTransactionTest` | UI de cartera/cuentas en `MainActivityUiFlowTest`; evidencia parcial | Gap: IP-64 |
| Instrumento/listing/mapping | `InstrumentListingContractTest` | `InstrumentListingPersistenceTest`, `PortfolioRepositoryTest`, constraints Room | Alta/selección usada por el flujo BUY/SELL UI | Gap: IP-64 |
| BUY/SELL y posición/coste | `LedgerProjectorTest`, `AccountLedgerProjectorTest`, `ListingLedgerProjectionTest` | `PortfolioRepositoryTest`, `InstrumentListingPersistenceTest` | `MainActivityUiFlowTest.listingAwareBuyAndSellUseTheTradingCurrencyAndKeepThePosition` comprueba flujo y resultado UI; cobertura cross-layer adicional sigue en IP-63 | Gap: recuperación E2E en IP-64 |
| Efectivo/transferencia/corrección | `AccountLedgerProjectorTest`, `LedgerProjectorTest` | `PortfolioAccountOperationsTest`, `PortfolioDatabaseLedgerAtomicityTest`, `PortfolioDatabaseTransactionTest` | `MainActivityUiFlowTest.cashOperationsAndTransferCorrectionRemainAvailableThroughTheUi` | Gap: recuperación E2E en IP-64 |
| FX y selección temporal | Tests de política/selección FX y cálculos de dominio | `FxObservationRepositoryTest`, `EcbFxSyncTest`, `DailyFxRateProviderSyncTest` | `EcbFxSyncWorkerTest` cubre worker/proveedor/persistencia | No aplica como journey principal de usuario; device/nightly pendiente |
| Precios/listing/provider | Reglas de validez/identidad en dominio | `MarketPriceObservationRepositoryTest`, `MarketPriceObservationSyncTest`, `ListingScopedMarketPriceObservationSyncTest` | Integración de sincronización acotada; no flujo de usuario completo | Gap no prioritario para E2E; no se afirma cobertura |
| Errores/cancelación | Clasificación y políticas de retry | `EcbFxProviderBoundaryTest`, `FrankfurterFxProviderTest`, `UrlConnectionEcbFxTransportTest` | `EcbFxSyncWorkerTest` y pruebas de flujo UI cubren estados seleccionados | No aplica a todos los errores; journeys deterministas se priorizan en IP-63/IP-64 |
| Broker neutral | `BrokerPortContractTest` | Fake contractual en memoria | Sin integración de broker real | No aplicable: ejecución real fuera de alcance |

Las referencias anteriores identifican clases/métodos reales presentes en `main`. Las celdas que indican gap no se contabilizan como cubiertas por tests de niveles adyacentes.

### IP-65 — auditoría de contratos por frontera

| Frontera | Evidencia revisada | Resultado |
|---|---|---|
| Instrument ↔ Listing ↔ ProviderInstrumentMapping | `InstrumentListingContractTest`, `InstrumentListingPersistenceTest`, `PortfolioRepositoryTest` | Cubiertos identidad económica/listing múltiple, mercado/divisa, ventanas, estado, mapping verificado/no verificado, procedencia, FK y asociación del trade con listing/divisa. Se amplían casos inválidos de metadatos abajo. |
| Portfolio/account/listing/currency ↔ ledger/DAO | `PortfolioRepositoryTest`, `PortfolioAccountOperationsTest`, `PortfolioDatabaseLedgerAtomicityTest`, `PortfolioDatabaseTransactionTest`, `AccountLedgerProjectorTest`, `ListingLedgerProjectionTest` | Cobertura existente de pertenencia, atribución, aislamiento, incompatibilidades, idempotencia, restricciones, atomicidad y ausencia de efectos parciales. |
| Provider ↔ sync ↔ repository (FX) | `EcbFxProviderTest`, `EcbFxProviderBoundaryTest`, `FrankfurterFxProviderTest`, `EcbFxSyncTest`, `DailyFxRateProviderSyncTest`, `EcbFxSyncWorkerTest` | Cobertura de formatos, dimensiones, divisas solicitadas, fechas, límites inclusivos, snapshot completo, fallback, retry, procedencia, persistencia y cancelación propagada. |
| Provider ↔ sync ↔ repository (precios) | `MarketPriceObservationSyncTest`, `ListingScopedMarketPriceObservationSyncTest`, repositorio de observaciones | Cobertura de listing/instrument/divisa, provider, batch completo, datos no solicitados, frescura/tiempo, retry e idempotencia. |
| Transporte HTTP | `UrlConnectionEcbFxTransportTest` | Respuesta correcta, clasificación 400/503 y cancelación durante lectura bloqueante en servidor local; no garantiza interrupción inmediata de toda llamada HTTP real. |
| UI/application ↔ dominio | `MainActivityUiFlowTest` | Flujos UI actuales cubiertos para efectivo/transferencias/correcciones y BUY/SELL listing-aware. Estados y errores no cubiertos exhaustivamente: seguimiento IP-63; no duplicar aquí. |
| BrokerPort | `BrokerPortContractTest` | Capabilities, paper/live guard, idempotencia, conflicto de payload, scope por cuenta, envío ambiguo, retry, cancelación, filtrado y errores tipados. Sin adaptador real. |

### Gaps contractuales encontrados y tests añadidos

La auditoría detectó que `InstrumentListingContractTest` comprobaba varios rechazos de listing/mapping, pero no recorría de forma explícita los campos de identidad y metadatos obligatorios de los tres modelos. Se amplía con tres pruebas de contrato:

- `rejectsInstrumentWithMalformedStableIdentityOrMissingMetadata`: ID mal formado, nombre/tipo vacíos e ISIN/issuer vacíos.
- `rejectsListingWithMalformedIdentityOrMissingTradingMetadata`: ID/instrumentId mal formados, símbolo/zona horaria/calendario vacíos y límites de validez negativos.
- `rejectsProviderMappingWithMalformedIdentityOrValidityMetadata`: identificadores/proveedor/símbolo/mercado vacíos, fechas negativas y ventana invertida.

Estas pruebas ejercitan validadores ya existentes; no cambian producción. Su evidencia de ejecución queda condicionada al CI del PR que las incorpora.

### Hallazgo diferido: normalización en registro de listing

En `PortfolioRepository` se observa una diferencia entre `createInstrumentWithListing` (normaliza `localSymbol` con `trim().uppercase()`) y `registerListing` (persiste el valor recibido sin esa normalización). No se altera en este lote porque el cambio está incluido en el refactor pendiente PR #151 y no debe mezclarse ni adelantarse mientras IP-53 siga abierto. Se conserva como hallazgo explícito para resolver y probar al desbloquear IP-59; no se declara cerrado el contrato de normalización hasta entonces.

### Clasificación de gaps que permanecen fuera de IP-62/IP-65

- **IP-63:** completar integración entre capas para cada operación financiera crítica, especialmente evidencia persistida completa y estados de error/cancelación.
- **IP-64:** journeys E2E con recreación/reapertura y recuperación real.
- **Device/nightly (#48):** ejecución instrumentada pendiente; CI fast/Robolectric no la sustituye.
- **Broker real / proveedores autenticados:** fuera del alcance aprobado.

### Criterio de aceptación de este lote

IP-62 queda documentado con inventario y matriz basada en evidencia concreta; IP-65 queda auditado con pruebas adicionales para los huecos de validación de metadatos. Los gaps de IP-63/IP-64 y la normalización pendiente se mantienen visibles y no se contabilizan como cobertura. El cierre definitivo de IP-62/IP-65 requiere CI fast verde para el PR y `main` tras integración.


## IP-63 — integración entre capas de flujos financieros (en curso)

**PR de trabajo:** `test/ip63-cross-layer-financial-flows`.  
**Alcance de esta primera entrega:** reforzar los flujos Compose/Robolectric ya existentes para que no terminen en el mensaje de UI: después de operar, consultar el Room persistido y volver a proyectar el ledger mediante el `LedgerProjector` real.

### Escenarios reforzados

- **BUY/SELL multimoneda y listing:** verificar que depósito, compra y venta quedan persistidos en USD y atribuidos a la misma cuenta; que BUY/SELL mantienen el mismo instrumentId/listingId; que el listing persistido corresponde al símbolo seleccionado; y que la proyección desde las filas Room reproduce efectivo USD 158, una unidad y coste medio 50.5.
- **Rechazo de BUY sin efectivo suficiente:** desde el estado anterior, intentar comprar cuatro unidades a 50 USD más comisión; comprobar el error de insuficiencia y que no aparecen eventos nuevos ni cambian efectivo/posición.
- **Efectivo, transferencia y corrección:** después del flujo UI, comprobar en Room los eventos DEPOSIT/WITHDRAWAL, las dos patas originales y las dos patas inversas de corrección; verificar la referencia reversesTransferId y que la proyección reconstruida devuelve 90 EUR en la cuenta origen, 0 EUR en destino y 90 EUR consolidados.

### Evidencia y límites

Estas pruebas atraviesan Compose → lógica de aplicación/repositorio → Room → eventos persistidos → proyección de dominio. Son cross-layer/UI integration ejecutadas en Robolectric; no se etiquetan como E2E porque no recrean la aplicación para probar recuperación tras cierre/reapertura. La ejecución CI fast y el resultado real de los asserts quedan pendientes hasta completar el PR.

### IP-63 — lote 2: rechazos financieros y aislamiento entre cuentas

**PR de trabajo:** `test/ip63-negative-financial-flows`.

Se añade un único flujo Compose/Robolectric que verifica tres rechazos de negocio desde la UI hasta Room y la proyección del ledger:

- **Retirada superior al efectivo disponible:** con 10 EUR persistidos, se intenta retirar 11 EUR; se exige el motivo específico `Insufficient cash for withdrawal` y que no aparezca ningún evento adicional.
- **BUY en una cuenta sin efectivo propio:** la cuenta `Manual` dispone de 200 USD, pero la compra se intenta desde una segunda cuenta sin fondos. Se exige `Insufficient cash`, sin permitir que el efectivo de otra cuenta financie la operación ni persistir el BUY.
- **SELL sin posición en la cuenta operadora:** se intenta vender una listing sin posición atribuida a esa cuenta; se exige `Cannot sell an unowned instrument listing` y ausencia de efectos parciales.

Al final se vuelven a consultar las filas Room y se reconstruye la proyección completa: permanecen 200 USD y 10 EUR, no existe posición y el efectivo USD sigue atribuido exclusivamente a la cuenta financiada. El test no se limita al texto de error: compara los IDs del ledger antes y después de cada rechazo y comprueba el estado financiero final.

**Límites:** sigue siendo integración UI/cross-layer en Robolectric; no acredita cierre/reapertura de Activity ni device instrumentation. No cambia producción ni amplía funcionalidades.

**Ajustes del propio test y evidencia CI:**

- La ejecución #641 detectó que `Manual` aparece dos veces en el árbol Compose (selector de cuenta de operación y filtro de movimientos). Se intentó seleccionar la primera coincidencia.
- La ejecución #643 no llegó a ejecutar el escenario: falló la compilación del test porque `SemanticsNodeInteractionCollection` no expone `onFirst()`. Es un error del helper de test, no una regresión productiva ni un fallo de infraestructura.
- Se sustituyó `onFirst()` por el acceso indexado `[0]` a la colección Compose, conservando el selector y todas las aserciones financieras.
- La ejecución CI fast #645 falló al compilar: `[0]` no es sintaxis válida para indexar la colección en esa posición de Kotlin. Se corrigió usando `.get(0)`, el acceso explícito de `SemanticsNodeInteractionCollection`.
- Nueva ejecución PR CI #647 sobre el commit `ebb982f9a64992e91f944df7d40a5cb08082f48e`; pendiente de resultado. No se considera validado el lote hasta que compile y pase.


- CI fast #647 y #648 alcanzó a ejecutar el nuevo escenario, pero ambos fallaron antes de sus aserciones financieras: `createPortfolio()` esperaba texto genérico del nombre, que podía seguir presente en el campo de entrada mientras la creación asíncrona seguía en curso; después buscaba inmediatamente una fila clicable que aún no estaba en el árbol semántico.
- Run #648 (ID `47928303156`, job `147009518102`) confirmó el punto exacto: `performScrollTo()` no encontró el nodo `hasText(name) and hasClickAction()`. Es un defecto de sincronización del helper de test, no un fallo productivo ni de infraestructura.
- Corrección: `createPortfolio()` ahora espera explícitamente con `waitUntil` a que exista la fila que satisface simultáneamente `hasText(name)` y `hasClickAction()`, y solo entonces la desplaza y pulsa. No se amplían timeouts ni se relajan aserciones financieras.
- Commit de corrección: `8f4787f9987678b018a8560a820a008ccccf047e`. CI de validación pendiente.


- CI fast #650 falló en compilación por importar `androidx.compose.ui.test.onAllNodes`, API que no está disponible en la versión Compose del proyecto. Este error se introdujo en la corrección anterior; no llegó a ejecutar el escenario.
- Corrección: eliminar esa dependencia y esperar al nodo mediante `onNode(matcher).fetchSemanticsNode()` dentro de `waitUntil`, usando APIs que ya utiliza el test. Commit `3b94253451596c3a0ef1f405adc0d543e632a3f4`.
- Cambio de proceso: no introducir nuevas APIs de Compose en helpers sin comprobar su disponibilidad en la versión fijada; revisar el helper completo y su secuencia asíncrona antes de relanzar CI. Validación pendiente.


- CI fast #651 (run ID `47929889821`) ya compiló y ejecutó la suite, pero falló en `createPortfolio()` esperando el texto `Seleccionada`. El mismo fallo apareció en dos tests que comparten el helper, incluido el flujo previo de efectivo; por tanto, el bloqueo es la expectativa semántica común, no los nuevos rechazos financieros.
- La fuente de UI muestra que `Cuentas de la cartera` solo se compone cuando `selected != null`; ese encabezado es el estado observable que necesitan los pasos siguientes. Se elimina la espera redundante de `Seleccionada` (texto interno del `ListItem`, sujeto a merge semántico) y se espera directamente el encabezado condicional. Se mantienen la selección de la fila y todas las aserciones contables. Commit `921c631b92896463db8b754531e1684abf93dfd3`; CI de validación pendiente.
- No se hará otro ajuste ciego de APIs Compose: si este cambio no resuelve el helper, se separará la preparación de datos del recorrido UI y se mantendrá UI solo donde aporte evidencia de interacción.


- CI fast #653 (run ID `47930726982`) volvió a fallar en `createPortfolio()`: el matcher con `waitUntil` encontró inicialmente el nodo, pero `performScrollTo()` ya no pudo resolverlo; otro test tampoco observó el estado seleccionado. El problema fue introducido por la modificación del helper en este PR.
- Se comparó con `main`, donde permanece la implementación exacta que pasó los CI #639 y #640 de PR #157: esperar el nombre, localizar la fila con `hasText(name) and hasClickAction()`, pulsarla y esperar `Seleccionada` y `Cuentas de la cartera`. Se restaura esa implementación probada en commit `4c41a1e9085a324881cc266478c69f9b562be351`.
- Esta reversión evita seguir experimentando con APIs y sincronización Compose. El fallo #653 no demuestra un defecto del flujo financiero nuevo: el test se detuvo en la preparación de cartera. CI de validación del commit restaurado pendiente.


### CI #655 — diagnóstico y endurecimiento de sincronización

- CI fast #655 (run ID `47931630737`, job `147021301891`) compiló correctamente y ejecutó los tres tests UI. Fallaron dos: el nuevo escenario observó solo un `DEPOSIT` donde esperaba dos; el flujo de efectivo anterior volvió a expirar esperando `Seleccionada` en `createPortfolio()`.
- El primer fallo evidencia que esperar el texto genérico `Operación registrada` no garantiza que la segunda operación haya terminado: el mensaje de éxito de la primera podía seguir visible. Se reemplaza esa sincronización por una espera sobre el número real de filas persistidas en Room antes de comprobar el estado inicial de dos depósitos.
- Para la selección de cartera, se elimina el scroll entre la consulta del nodo y el clic. El helper espera a la fila realmente clicable y la pulsa directamente; después espera el encabezado condicional `Cuentas de la cartera`, no el texto interno `Seleccionada`.
- Commit `dec5f470e83701e3e9914008c58cd244be61bd14`. La nueva ejecución CI debe demostrar que la preparación completa y los tres rechazos pasan. No se modificó producción ni se redujeron las aserciones financieras.


### CI #657/#658 — inestabilidad reproducible del helper de selección

- CI #657 (run ID `47932731999`) pasó con commit `dec5f470e83701e3e9914008c58cd244be61bd14`.
- CI #658 (run ID `47932811800`) falló con commit `70eb0a13526684fe2eb33fd702d4da5eb649d010`. La comparación entre ambos commits confirma que el único cambio intermedio fue documentación; el código de test era idéntico.
- En #658 se completaron 17 tests y falló exclusivamente `rejectsCrossAccountBuyUnfundedSellAndOverdrawnWithdrawalWithoutPartialPersistence`: `createPortfolio()` expiró esperando `Cuentas de la cartera` después de pulsar la fila. Los otros dos tests de `MainActivityUiFlowTest` pasaron.
- La ejecución no llegó a ninguna de las aserciones financieras del escenario nuevo. El fallo demuestra que el helper de selección no es determinista; el log de CI no incluye el árbol semántico que el test intenta imprimir, por lo que la causa exacta de que el clic no cambie `selected` sigue sin estar establecida.
- Interpretación: #657 verde no certifica estabilidad. Mismo código de prueba pasa una ejecución y falla la siguiente; no se clasifica como defecto de producción ni como fallo de infraestructura.
- Decisión: no aplicar otro parche especulativo al selector ni integrar PR #158. Primero recuperar diagnóstico suficiente del estado Compose en el fallo y rediseñar la preparación UI/datos para reducir dependencia del helper compartido. Las aserciones financieras permanecen intactas.


### Diagnóstico CI — captura de árbol Compose en el propio informe JUnit

- En #658 se comprobó que `printToLog()` no bastaba: el workflow solo publica XML JUnit y los logs de Gradle no contenían el árbol semántico completo.
- Commit `387185b3258aae5e8c514ce75d37197b3c8762a2`: el helper `awaitText()` ahora serializa recursivamente el árbol Compose no fusionado (`config` y límites) y lo incorpora al mensaje de `AssertionError`. Así la evidencia viaja dentro del informe XML que ya se publica como artefacto `unit-test-reports`.
- Este commit es exclusivamente diagnóstico; no cambia sincronización, selectores, producción ni asserts financieros. Se espera a CI para confirmar que compila y que el siguiente fallo deja evidencia útil.
- Próximo paso tras el resultado: usar el árbol para identificar el nodo realmente clicado y el estado de selección; después separar la preparación de cartera/cuentas del recorrido UI financiero, manteniendo UI solo donde sea parte del comportamiento bajo prueba.


### Separación de responsabilidades del lote negativo IP-63

- La ejecución #660 (run ID `47934361002`) confirmó que el intento de recorrer `SemanticsNode` directamente no compila con la API Compose expuesta por la versión fijada. No se repite ese enfoque.
- Se elimina el escenario financiero negativo del test Compose `MainActivityUiFlowTest`: preparar cartera, cuentas y listing mediante UI no es el comportamiento que ese escenario pretende validar.
- Los tres rechazos se trasladan a `PortfolioRepositoryTest`, con Room en memoria bajo Robolectric y repositorio real: retirada superior al saldo EUR, BUY desde una cuenta sin efectivo aunque otra tenga USD, y SELL desde una cuenta sin posición.
- Cada rechazo verifica el motivo exacto y que el ledger conserva los mismos IDs; al final se reconstruyen saldos por cuenta y consolidados y se comprueba que no hay posiciones. El nuevo test no usa mensajes UI ni espera visual como sincronización.
- Se mantiene el test Compose para flujos donde la interacción UI sí es el objeto de prueba. Esto reduce acoplamiento, no reduce cobertura financiera.
- El helper UI mantiene una captura diagnóstica más acotada: nodos coincidentes con etiquetas relevantes se serializan en el mensaje JUnit; no se afirma que sea un volcado completo del árbol.
- Validación del nuevo diseño pendiente del CI más reciente. PR #158 permanece abierto y no se integra hasta que pase.


### CI #666/#667 — resultado del test financiero y flakiness restante

- #666 (run ID `47934920263`, SHA `ee11e1eef1b2d964638d69687ade3df7870677c4`) pasó `verify`.
- El HEAD actual del PR es `ccfc60d3040d594504a0ebc988c9ae39bb832ef5`. La comparación con el SHA de #666 muestra un único commit intermedio que solo modifica esta documentación.
- #667 (run ID `47935074907`) falló en `app:testReleaseUnitTest`: `cashOperationsAndTransferCorrectionRemainAvailableThroughTheUi` expiró esperando `Cuentas de la cartera` dentro de `createPortfolio()`.
- El nuevo test `rejectsOverdrawnWithdrawalCrossAccountBuyAndUnownedSellWithoutPartialPersistence` pasó en Debug y Release. También pasaron los dos tests Compose en Debug; el fallo Compose apareció en Release, lo que apunta a inestabilidad del helper/entorno Robolectric por variante, no a un fallo de la regla financiera recién cubierta.
- El diagnóstico JUnit de #667 muestra cero nodos para `Cuentas de la cartera` y `Seleccionada`, y sí nodos para el formulario de creación de cartera. La causa inmediata es que la selección no se refleja en el estado Compose; no hay evidencia de un defecto contable.
- Se ha relanzado el job fallido de #667 sin cambios de código para comprobar si el mismo SHA reproduce el fallo o si es intermitente. No integrar hasta tener resultado.


## Cuarentena temporal de Compose UI Testing — 7 dic 2026

**Decisión:** se deshabilita temporalmente la clase completa `MainActivityUiFlowTest` mediante `@Ignore` de JUnit. No se elimina el archivo ni sus escenarios; quedan conservados como referencia para una futura estrategia de UI testing.

**Motivo:** la clase falla de forma no determinista en la selección de cartera y sincronización semántica Compose bajo Robolectric. Ejemplos recientes: #667 y #672 fallaron esperando `Cuentas de la cartera`, mientras ejecuciones cercanas sobre el mismo código pasaron. Estos fallos ocurren antes de alcanzar varias aserciones funcionales y consumen iteraciones sin aportar evidencia estable.

**Qué cambia:**
- Los métodos de `MainActivityUiFlowTest` dejan de ejecutarse en `./gradlew test`; la clase sigue compilándose.
- El CI conserva compilación, ensamblado Android y los tests de dominio, repositorios, Room y demás módulos.
- No se añaden nuevos tests `ComposeTestRule` por defecto.
- No se eliminan escenarios ni se afirma que la interacción visual esté cubierta.

**Cobertura que debe permanecer fuera de UI:**
- BUY/SELL multi-divisa, cantidades, coste medio, comisiones y efectivo.
- Depósitos, retiradas, transferencias, correcciones y reversos.
- Rechazos por saldo insuficiente, cuenta incorrecta o posición inexistente, sin persistencia parcial.
- Identidad portfolio/account/instrument/listing/currency y recuperación desde ledger/Room.

Estas comprobaciones deben residir en tests deterministas de dominio, repositorio, Room y estado/ViewModel, según corresponda. Antes de retirar definitivamente el archivo, se revisará cada escenario para confirmar que su comportamiento relevante tiene evidencia no visual.

**Riesgo aceptado:** durante esta cuarentena no hay cobertura automatizada fiable de journeys visuales Compose en CI fast. La compilación de la app no demuestra que navegación, accesibilidad, layout o interacción funcionen. La verificación visual queda manual/selectiva hasta que exista una alternativa estable.

**Reactivación:** solo cuando haya una estrategia reproducible, con sincronización determinista, diagnóstico útil y una prueba pequeña que demuestre estabilidad repetida. No se reactivará la clase completa por defecto ni se relajarán aserciones para conseguir CI verde.


## IP-64 — recuperación persistente de journeys financieros (PR #165 integrado)

Se añade una primera prueba de recuperación mediante Room persistente, sin Compose ni emulador:

- **Journey positivo combinado:** crear cartera y dos cuentas, crear instrumento/listing, depositar USD, BUY y SELL listing-aware, depositar EUR, transferir entre cuentas y corregir la transferencia. Cerrar la instancia de Room, abrir la misma base de datos con una nueva instancia de repositorio y reconstruir la proyección desde el ledger recuperado.
- **Resultado tras recuperación:** verificar identidad de cartera/cuentas, eventos y referencias de corrección; efectivo USD 158, efectivo EUR restaurado a 100 en origen y 0 en destino; una unidad del listing USD con coste medio 50.5.
- **Journey negativo:** reabrir una cartera con 10 EUR, rechazar una retirada de 11 EUR y comprobar que el ledger persistido y el efectivo permanecen idénticos.

PR #165 se integró mediante squash en `8e39fa2739ba1f03e079217c97c95d74eaac04b1`. CI fast del PR #165 (#692) y CI post-merge de `main` (#693) completaron `verify` en verde. La entrega prueba persistencia y recuperación a nivel Room/repositorio bajo Robolectric. No es un E2E completo de aplicación: no recrea Activity, proceso Android ni interacción visual; tampoco sustituye connectedDebugAndroidTest/device. La cuarentena Compose y el nightly/emulador #48 siguen siendo limitaciones explícitas. IP-64 permanece abierta para el ciclo de vida de aplicación/dispositivo.
