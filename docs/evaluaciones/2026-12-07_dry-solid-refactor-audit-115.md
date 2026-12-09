# IP-54 (#115) — Auditoría DRY/SOLID y plan de refactorización

> Equivalencias de identificadores internos: IP-54..IP-61 = #115..#122, IP-53 = #80, IP-48 = #48.

**Fecha:** 2026-12-07  
**Base revisada:** `75544f9efd2ecc8232943f1769400b310b65b3bf`  
**Épica:** [IP-54](https://github.com/kanijoman/AportIQ/issues/115)  
**Plan de cobertura previo:** [IP-55](https://github.com/kanijoman/AportIQ/issues/116)

## Objetivo y método

La revisión contrasta los contratos de dominio, persistencia, aplicación y sus tests existentes. No propone reescribir el proyecto ni añadir capas genéricas sin necesidad. La prioridad es preservar invariantes financieros y temporales, reducir duplicación real y mejorar la separación de responsabilidades.

Se revisaron las implementaciones y tests de valoración/rentabilidad, FX y precios de mercado, evaluación/resolución de riesgo, clasificación de activos, ledger/Room, contrato de broker y la entrada Android. La auditoría inicial cubrió 19 archivos Kotlin de producción y 30 archivos de tests, además de documentación de arquitectura, contabilidad, riesgo, proveedores y ejecución.

## Matriz de cobertura previa al refactor

| Área | Cobertura ya existente | Gap o riesgo que debe cerrarse |
|---|---|---|
| Rendimiento | P&L, flujos, comisiones, FX histórico/inverso, frescura; test directo de FX recibido después de valoración | El calculador filtra precio por observedAt, pero no por receivedAt. El test de repositorio cubre el query as-of, no protege todos los caminos que reciben listas raw. |
| FX | Persistencia de revisiones, fuente/tipo, ventanas temporales y recepción futura; selección as-of | La clave admite revisiones, pero DAO usa REPLACE para colisiones exactas. Falta contrato para payload contradictorio con misma clave y política explícita de selección por tipo/fuente en el cálculo. |
| Riesgo | Límites por orden/instrumento/cartera, pérdida/drawdown, liquidez, spread, duplicados, moneda y clase | Estado no incluye portfolioId; clasificación verificada no identifica instrumento; defaults de market quality se crean en RiskProfileSnapshot y resolver no recibe política explícita. |
| Clasificación | Taxonomía versionada, fuente, timestamp, compatibilidad y frescura | No se puede verificar que la clasificación corresponda al instrumento propuesto. |
| Instrumentos/mercados | Contrato documental de Instrument/Listing/ProviderMapping y pruebas del ledger con monedas | Persistencia no modela Listing ni ProviderInstrumentMapping; UI usa moneda base de cartera al crear instrumento; no protege varios listings/monedas por activo. |
| Ledger/Room | Migración v1→v2, atomicidad, rollback, atribución por cuenta, aislamiento de efectivo/posiciones y transferencias | Falta bucket explícito de posiciones legacy no atribuidas y conciliación visible de cantidad/coste por cuenta + legacy. |
| Broker | Puerto neutral, idempotencia, resultado Unknown, aislamiento y validación de solicitudes | Respuestas de broker no tienen validación de invariantes reusable. |
| Aplicación | Pruebas de workers/policies y repositorios | MainActivity concentra UI, estado, operaciones, validación y mapping; revisar captura de CancellationException y ampliar tests de estado/UI. |
| Proveedores | Tests de parsers, errores, fallback, reintentos y workers | Transporte HTTP duplicado; fallback acoplado a proveedores concretos; retry no-op por defecto; cancelación real de HTTP bloqueante no demostrada. |

## Decisiones de secuencia

1. **Primero cobertura (IP-55).** Completar matriz producción → tests → gap → prueba, priorizando contratos que pueden romperse en los lotes A y B de la auditoría. Las pruebas sobre comportamiento ya integrado se etiquetarán como caracterización retrospectiva. No se afirmará RED histórico sin evidencia.
2. **Lote de integridad temporal y riesgo (IP-56 + IP-57).** Mantener separado el cambio de semántica FX del scope de riesgo, aunque ambos pueden compartir un ciclo funcional amplio si los tests permiten aislar los contratos.
3. **Modelo de instrumentos/listings (IP-58).** Tratarlo como migración funcional de dominio y persistencia. No inferir mercado, listing, moneda de cotización ni clase a partir de ticker, moneda base o assetType libre.
4. **Persistencia/ledger (IP-59).** Consolidar validadores y mappers solo cuando exista duplicación demostrada; preservar atomicidad en Room.
5. **Aplicación (IP-60).** Extraer responsabilidades incrementalmente, no reescribir la UI.
6. **Proveedores/broker (IP-61).** Extraer transporte común cuando exista una interfaz real útil; no sobrediseñar el BrokerPort antes del primer adapter.

## Lotes amplios previstos

- **T0 — Cobertura de regresión:** pruebas de point-in-time, FX, scope de riesgo, conflictos append-only, múltiples listings/monedas, respuestas broker y cancelación. Criterio: CI fast verde antes de modificar producción.
- **T1 — Integridad financiera y riesgo:** selección temporal y FX explícita, identificación de cartera/instrumento y market quality policy versionada.
- **T2 — Instrumentos y mercados:** Instrument, Listing y ProviderInstrumentMapping con migración Room conservadora, operaciones multi-moneda y mapping de proveedores.
- **T3 — Ledger/persistencia:** FX append-only, conciliación legacy y extracción de validadores/mappers duplicados.
- **T4 — Aplicación:** ViewModel/StateFlow, Compose screens, casos de uso y cancelación estructurada.
- **T5 — Adaptadores:** transporte HTTP común/cancelable, retry/fallback desacoplado y validadores de respuestas broker.

Se agruparán tareas dentro de cada lote siempre que compartan contratos y fixtures; se mantendrán PRs separados cuando el cambio de esquema, semántica temporal o UI haga difícil revisar y aislar regresiones.

## Riesgos y límites explícitos

- La moneda de cotización no equivale a exposición económica del emisor.
- La clasificación de activo requiere catálogo verificado; el campo histórico assetType es texto libre.
- La ausencia de FX, listing, política o clasificación necesaria debe fallar de forma cerrada cuando afecte a valoración o riesgo.
- No se activa ejecución real ni se inicia Paper Broker como consecuencia de estos refactors.
- Las pruebas instrumentadas siguen dependiendo de recuperar el entorno de emulador (IP-48); el CI fast y Robolectric son la puerta disponible, sin presentarlos como sustituto de device tests.
- IP-52 sigue condicionada a credenciales de proveedores para validar cobertura autenticada; no bloquea estos lotes.

## Épicas/issues

- IP-54 — [Refactorización DRY/SOLID](https://github.com/kanijoman/AportIQ/issues/115)
- IP-55 — [Cobertura previa](https://github.com/kanijoman/AportIQ/issues/116)
- IP-56 — [Point-in-time y FX](https://github.com/kanijoman/AportIQ/issues/117)
- IP-57 — [Scope de riesgo y políticas explícitas](https://github.com/kanijoman/AportIQ/issues/118)
- IP-58 — [Instrument/Listing/Provider mapping](https://github.com/kanijoman/AportIQ/issues/119)
- IP-59 — [Persistencia y ledger](https://github.com/kanijoman/AportIQ/issues/120)
- IP-60 — [Separación de aplicación](https://github.com/kanijoman/AportIQ/issues/121)
- IP-61 — [Proveedores y contrato broker](https://github.com/kanijoman/AportIQ/issues/122)
## IP-59 — Lote R1: mappers de dominio y persistencia

**Estado:** integrado en `main` (PR #151, commit `e2d74d9`). Rama de validación: `feature/ip59-domain-persistence-mappers`.

### Hallazgo confirmado

La conversión de Listing a ListingEntity estaba duplicada en PortfolioRepository.createInstrumentWithListing y registerListing. Las rutas almacenaban localSymbol de forma distinta: la primera aplicaba trim().uppercase() y la segunda persistía el texto original. La conversión inversa de listings, mappings de proveedor y eventos del ledger vivía como extensiones privadas en PortfolioDatabase.kt, separada de las conversiones de entrada del repositorio.

### Cambio del lote

- Centralizar conversiones Listing ↔ ListingEntity y ProviderInstrumentMapping ↔ ProviderInstrumentMappingEntity en PortfolioDataMappers.kt.
- Centralizar LedgerEventEntity → LedgerEvent y usarla en todas las proyecciones ejecutadas desde el DAO.
- Aplicar una única representación persistida para Listing.localSymbol (trim().uppercase()) en ambas rutas de alta.
- Mantener la validación de dominio en el repositorio y la validación de integridad dentro de las transacciones Room. No se elimina validación repetida entre capas: son límites distintos y el DAO debe seguir siendo seguro ante llamadas directas.
- No modificar entidades, esquema Room, migraciones, reglas contables, conciliación, ni la semántica de FX append-only.

### Evidencia TDD prevista

Los tests de PortfolioDataMappersTest se añadieron en el primer commit de la rama, antes de la implementación, para cubrir normalización y round-trip de Listing, round-trip de ProviderMapping y preservación de atribución/campos de LedgerEvent. PortfolioRepositoryTest añade una prueba de integración para demostrar que ambas rutas de alta de listing persisten el mismo símbolo canónico.

La fase RED se ha establecido por orden de commits, pero no se ha podido ejecutar localmente ni en GitHub Actions durante la incidencia de inicialización. No se declara RED observado ni GREEN hasta que el CI fast compile y ejecute la suite.

### Fuera de alcance preservado

No se extraen reglas de negocio del DAO que forman parte de sus transacciones, no se cambian constraints/foreign keys, no se crean backfills legacy ni se añaden capacidades de cartera o proveedores.

## Política de validación revisada — 7 dic 2026

La suite Compose UI Testing ha mostrado flakiness repetida en la selección de cartera, especialmente en `app:testReleaseUnitTest` (CI #667). Se adopta una política de validación por capas y riesgo:

- No añadir nuevos tests basados en `ComposeTestRule` por defecto ni seguir iterando sobre helpers UI inestables.
- Las reglas financieras y de persistencia se validan preferentemente en dominio, repositorios, Room y contratos; ViewModels/estado se prueban sin sincronización visual cuando sea posible.
- Los tests Compose existentes se mantienen como evidencia limitada, pero un fallo intermitente no relacionado no bloquea refactors de persistencia. El fallo debe quedar registrado y no se presenta la suite como garantía de ausencia de regresiones.
- No se declara IP-53 cerrada. La incertidumbre de UI y la ausencia de device/nightly tests siguen explícitas.
- Para R1, la evidencia relevante es el mapper round-trip y el test de integración de ambas rutas de alta de Listing. Debe ejecutarse el CI fast completo sobre el HEAD actualizado; el resultado antiguo #602 no es evidencia válida tras integrar las correcciones HTTP de PR #149 y la cobertura financiera de #158.

## Estado de R1 tras PR #158

PR #158 se integró en main mediante squash `126c0e663fb80404b6736d316521c2db5668335d`, con CI fast #668 verde. En ese momento PR #151 seguía abierto (se integró después, commit `e2d74d9`); su run #602 era anterior a los cambios recientes de main. Esta actualización documental provoca una nueva validación de la rama para revisar R1 sobre la base actual. No integrar R1 hasta comprobar el resultado del nuevo CI y revisar cualquier fallo real en las capas afectadas.


## IP-60 — R2, primer corte vertical de comandos financieros

**Rama:** `refactor/ip60-portfolio-operation-viewmodel`  
**Estado:** integrado en main mediante squash `a4c50d745c5a740929e8d8d0f7a2351a2c372504`; CI fast del PR #160 (run #678) y CI post-merge de `main` (run #679) verdes. Nota: #678/#679 son números de ejecución de GitHub Actions, no PRs.

- Se extrae `PortfolioOperationUseCase` de `MainActivity`. La composición de eventos DEPOSIT/WITHDRAWAL/BUY/SELL y las dos patas de TRANSFER deja de estar dentro del callback Compose.
- El caso de uso valida la selección de cuenta, atribución, instrumento/listing y calcula importes en un único punto. Conserva la divisa de trading del listing para BUY/SELL y el efectivo en la divisa seleccionada para depósitos, retiradas y transferencias.
- `PortfolioOperationGateway` mantiene el caso de uso desacoplado de `PortfolioRepository`; el adaptador se declara en `PortfolioViewModel`.
- Se introduce `PortfolioViewModel` con `StateFlow<PortfolioCommandState>` para mensajes y revisión del ledger. Las operaciones y correcciones se ejecutan en `viewModelScope`; `CancellationException` se propaga y no se transforma en un error de UI.
- `MainActivity` delega el registro de operaciones y la corrección de transferencias al ViewModel. Los campos de formulario siguen siendo estado efímero Compose; la carga de carteras, cuentas, instrumentos/listings y proyecciones todavía permanece en la Activity y queda como siguiente parte del refactor.
- Tests puros del caso de uso cubren BUY multi-divisa y su identidad, SELL neto de comisión, transferencia balanceada con cuentas de origen/destino, rechazo previo a persistencia y depósito atribuido a cartera.
- No se añaden tests Compose ni se cambia el comportamiento de producto.

**Siguiente corte R2:** completado en la rama `refactor/ip60-portfolio-screen-state`; véase la sección siguiente. Resta separar la composición visual en componentes Compose.


## IP-60 — R2, segundo lote: estado de pantalla y consultas fuera de Compose

**Rama:** `refactor/ip60-portfolio-screen-state`  
**Estado:** integrado en main mediante squash `88352f0f1b2206a238c90bfa83739e5ed2e2e9c7`; CI fast del PR #161 (#680) verde. CI post-merge (run #681) verde.

- `PortfolioScreenState` agrupa carteras, selección, cuentas, selección de cuenta, instrumentos/listings y selección, resúmenes contables, movimientos filtrados y transferencias corregibles.
- `PortfolioViewModel` observa carteras, carga instrumentos/cuentas/listings, gestiona selecciones, crea carteras/cuentas/listings y recalcula proyecciones y movimientos. Los accesos al repositorio y las operaciones suspendidas dejan de ejecutarse desde callbacks o efectos Compose.
- La selección de cartera limpia las selecciones dependientes de cuenta y el resumen anterior; la selección de instrumento limpia el listing anterior. Los resultados asíncronos de cartera/instrumento se aplican solo si la selección sigue vigente.
- El refresco del ledger usa un token de generación y verifica cartera/filtro antes de publicar, evitando que una consulta lenta sobrescriba el estado de una selección más reciente.
- La corrección/registro de operaciones refresca la proyección sin presentar un fallo de persistencia si lo que falla es únicamente la actualización del resumen.
- `MainActivity` conserva como estado local únicamente los campos efímeros de formulario y el estado del diálogo de confirmación. Renderiza datos desde StateFlow y delega las acciones al ViewModel.
- Tres tests deterministas cubren cambios de cartera, limpieza de listing al cambiar instrumento y selección del filtro de cuenta sin alterar otras selecciones.
- No se añaden tests Compose ni se cambia el modelo de persistencia o el comportamiento financiero.

La composición visual ya está separada de `MainActivity`; esta última queda como host Android. IP-60 completada conforme al alcance acordado. La cuarentena Compose (#159) sigue vigente y esta validación no acredita interacción visual instrumentada.


## IP-60 — R2, tercer lote: separación de pantalla y componentes Compose

**Rama:** `refactor/ip60-compose-screen-components`  
**Estado:** integrado mediante squash en `ce21e746b6096b5ca59522f6c53029f7a1702a7b`; CI fast del PR #162 (#682) verde. CI post-merge #683 verde.

- `MainActivity` queda reducida al host Android: obtiene el `PortfolioViewModel`, configura `setContent` y presenta `PortfolioScreen`.
- Se traslada la composición de pantalla a `PortfolioScreen.kt`, separada del ciclo de vida de la Activity.
- Se extraen composables específicos para cabecera, listado/selección de carteras, selección reutilizable de cuentas y resumen/filtrado del ledger.
- Se mantienen en el ámbito de pantalla los campos efímeros de formulario y confirmación; el estado persistente/observable y los comandos siguen en `PortfolioViewModel`.
- No se cambia navegación, textos, reglas financieras, validación, persistencia ni comportamiento de los botones. No se añaden tests Compose ni se reactiva la clase en cuarentena.
- La validación fast cubre tests unitarios deterministas y compilación Android; no acredita interacción visual instrumentada.

**Criterio de cierre IP-60:** Activity sin lógica de presentación/datos, UI separada en un screen composable y secciones con responsabilidades acotadas, ViewModel como frontera de estado/comandos, tests y compilación fast verdes. La cuarentena Compose (#159) y la ausencia de pruebas instrumentadas siguen siendo riesgos documentados, no se presentan como cobertura.


**Cierre IP-60 — 8 dic 2026**
- PR #162 integrado mediante squash: `ce21e746b6096b5ca59522f6c53029f7a1702a7b`.
- CI fast del PR #162 (#682): verde.
- CI post-merge de main (#683): verde; CI de actualización documental (#684): verde.
- Resultado arquitectónico: `MainActivity` es un host del ViewModel y `PortfolioScreen`; estado/consultas/operaciones residen en `PortfolioViewModel`; los elementos visuales reutilizables están extraídos en composables.
- Limitación aceptada: no hay cobertura automatizada de interacción Compose mientras #159 permanezca en cuarentena. No se afirma que la suite fast valide interacción visual.


## IP-61 — R3, lote 1: transporte HTTP común para FX

**Rama:** `refactor/ip61-shared-http-transport`  
**Estado:** integrado en `main` mediante squash en PR #163; CI fast #686/#687 y post-merge #689 verdes.

### Hallazgo confirmado
- Los transportes `UrlConnectionEcbFxTransport` y `UrlConnectionFrankfurterFxTransport` duplicaban la apertura de `HttpURLConnection`, GET, timeouts, Accept/User-Agent, lectura UTF-8, clasificación HTTP, tratamiento de errores y desconexión.
- Los dos adaptadores FX diarios son los únicos proveedores HTTP concretos de referencia presentes actualmente en `core/data`. No hay todavía un adaptador concreto de precios de mercado que pueda migrarse a este cliente.
- Los contratos externos siguen siendo distintos (`EcbFxTransport` / `FrankfurterFxTransport`) para conservar sus excepciones públicas y facilitar sustitución/fakes.

### Cambio del lote
- Añade `UrlConnectionTextHttpClient` como implementación común y acotada para GET de texto/CSV, con timeouts y User-Agent configurables.
- Centraliza lectura de cuerpo, cierre de conexión y clasificación de HTTP 408/429/5xx como transitorios; otros estados HTTP quedan como permanentes.
- Mantiene excepciones tipadas `EcbFxProviderException` y `FrankfurterFxProviderException`, preservando el mensaje del proveedor, el cuerpo de error truncado y el indicador retryable.
- Mantiene los parsers, URLs, parámetros, normalización, fallback y políticas actuales sin cambios.
- Amplía la prueba de transporte local real para ambos adaptadores: respuesta 200 y clasificación 503/400. Se conserva la prueba existente de cancelación de sync y ausencia de persistencia.

### Límites demostrados
- `EcbFxSync` ejecuta la llamada bloqueante en `Dispatchers.IO`; si se cancela el job, `withContext` impide continuar hacia persistencia una vez que la llamada retorna. La prueba existente verifica que no se persisten observaciones tras cancelar.
- Esto **no demuestra abortar inmediatamente el socket HTTP**: `HttpURLConnection` sigue siendo bloqueante y no tiene aquí una integración con el ciclo de cancelación de coroutine. No se afirma cancelación de transporte efectiva.
- No se cambia retry/fallback, no se añade backoff, no se introduce Ktor/OkHttp y no se crean proveedores de precios inexistentes.
- La validación de respuestas de broker queda fuera hasta que exista un adaptador que consuma un contrato de respuesta concreto.

### Validación e integración
- PR [#163](https://github.com/kanijoman/AportIQ/pull/163) integrado mediante squash.
- CI fast #686 y #687 verdes; CI post-merge #689 verde.
- La secuencia de commits fue test-after, no TDD estricto; la desviación queda documentada abajo.


## Política TDD operativa — 8 dic 2026

A partir del siguiente lote de desarrollo, TDD es el flujo por defecto y debe quedar demostrado, no inferido a partir de que existan tests o CI verde:

1. **Red:** añadir primero una prueba de comportamiento con precondiciones explícitas y resultado esperado independiente. Ejecutarla y confirmar que falla por la ausencia del comportamiento, no por compilación, configuración o defecto del test.
2. **Green:** implementar el cambio mínimo y ejecutar la prueba focalizada hasta que pase.
3. **Refactor:** mejorar diseño/duplicación sin cambiar el comportamiento y repetir las pruebas focalizadas.
4. **Regresión:** ejecutar la suite relevante y CI fast; documentar qué capas y escenarios valida realmente.
5. **Trazabilidad:** describir en el PR la prueba que precedió al cambio, el fallo RED observado, el cambio GREEN y la validación posterior. Cuando sea práctico, mantener commits separados para test RED y producción GREEN.

No se considera evidencia TDD: añadir tests después de terminar producción, un commit llamado `test:` posterior al de implementación, ni un CI verde por sí solo. Los cambios exploratorios, de diagnóstico o urgentes pueden desviarse, pero deben etiquetarse expresamente como excepción/test-after y no presentarse como TDD. No se debe fabricar un fallo artificial ni rebajar una aserción para simular RED.

### Desviación registrada — IP-61 lote 1 / PR #163

La secuencia de commits de PR #163 muestra que `UrlConnectionTextHttpClient` y la migración de ECB/Frankfurter se implementaron antes del commit `c31c5d3` que añadió la cobertura HTTP. Por tanto, este lote es **test-after, no TDD estricto**. El CI fast #686 valida el HEAD actual, pero no cambia esa clasificación. Se acepta como excepción de refactor acotado y se conserva la cobertura añadida; no se reescribe el historial ni se afirma que hubo una fase RED previa.

El siguiente lote deberá comenzar con tests de caracterización/comportamiento antes de cualquier cambio de producción. Si no puede demostrarse un RED válido, se detendrá el cambio productivo y se revisará el diseño de la prueba.


## IP-59 — R2: invariantes compartidas de parejas de transferencia

**Rama:** `refactor/ip59-ledger-transfer-validation`  
**Estado:** integrado en `main` mediante squash en PR #166; CI fast #696 y post-merge #697 verdes.

### Hallazgo
`PortfolioDao.appendValidatedTransfer` y `appendValidatedTransferCorrection` repetían las mismas comprobaciones de valor para dos patas: IDs distintos, cartera, dirección OUT/IN, ID de transferencia, cuentas distintas, moneda, timestamp y cantidades opuestas. La corrección añadía además la referencia obligatoria a la transferencia original y la prohibición de reutilizar su ID.

### Cambio
- Se extrae `LedgerTransferPairValidator`, una política pura de validación de la pareja.
- El DAO conserva dentro de cada `@Transaction` la comprobación de pertenencia de cartera/cuentas, existencia de instrumentos/listings, lookup de la transferencia original, proyección contable y ambos INSERT.
- Tanto la transferencia inicial como la corrección llaman al mismo validador para las invariantes compartidas; el validador mantiene las reglas adicionales de corrección.
- Se añade una batería unitaria de caracterización para parejas normales, correcciones, cantidades decimales, cuentas iguales, IDs duplicados, monedas y referencias de corrección incorrectas.
- No se cambia el esquema Room, el orden del ledger, la economía de las operaciones ni la atomicidad.

### TDD y validación
Es una extracción de lógica existente sin cambio de comportamiento. No se presenta como un RED/GREEN de una funcionalidad nueva: la cobertura de integración existente en `PortfolioRepositoryTest` ya protege transferencias atómicas, correcciones y rollback; la nueva prueba unitaria fija la política extraída.
- PR [#166](https://github.com/kanijoman/AportIQ/pull/166) integrado mediante squash: `b8d011df2256dccd0cbdacafe712945321b85ca3`.
- CI fast PR #696 completó `verify` en verde.
- CI post-merge de `main` #697 completó `verify` en verde.
- No hubo hilos de revisión pendientes al integrar.
- CI #694 detectó una aserción contradictoria en el test decimal; se corrigió sin tocar producción ni retirar aserciones. La validación corregida #696 pasó.

### Cierre IP-59
Los dos lotes R1 (mappers/normalización) y R2 (invariantes de pareja de transferencia) están integrados y validados. Se mantienen las pruebas existentes de migración, rollback, colisiones de IDs y conciliación multimoneda/legacy. No se ha cambiado esquema ni semántica contable. Los gaps cross-layer y E2E permanecen en IP-63/IP-64 y no se confunden con este refactor de persistencia. IP-59 queda completada dentro del alcance de refactor acordado.


## Cierre del bloque de housekeeping — 8 dic 2026

La prioridad se reorienta de forma explícita: no se realizarán más lotes generales de DRY/SOLID ni auditorías genéricas de tests por ahora. La deuda restante se conserva en issues específicas y no bloquea la entrega de funcionalidades.

### Refactors
- IP-58 (#119): completada; Instrument/Listing, persistencia, valoración y contratos listing-scoped ya integrados.
- IP-59 (#120): completada; mappers/normalización y validador compartido de parejas de transferencia integrados.
- IP-60 (#121): completada; casos de uso, ViewModel/StateFlow y extracción de pantalla/componentes integrados.
- IP-61 (#122): completada para los proveedores existentes. PR #163 extrajo el transporte HTTP común y PR #167 añadió cancelación efectiva; el handler desconecta la conexión activa y el test local verifica el cierre del socket antes de recibir respuesta. CI PR #167 #713 y post-merge #714 verdes.
- No queda un refactor DRY/SOLID general pendiente que justifique un PR independiente.

### Testing residual aceptado
- IP-62 (#152) e IP-65 (#155): cerradas.
- IP-63 (#153): permanece abierta para completar escenarios cross-layer prioritarios, pero ya hay evidencia para BUY/SELL listing-aware, efectivo, transferencias/correcciones y rechazos sin efectos parciales.
- IP-64 (#154): permanece abierta para el nivel Activity/proceso/device. Room persistente y recuperación ya se prueban bajo Robolectric.
- IP-53 (#80): se mantiene como inventario de deuda, no como puerta de desarrollo. Compose UI Testing continúa en cuarentena; no se reabrirá el ciclo de parches del helper ni se exigirá nightly/emulador para funcionalidades ajenas.
- CI fast debe seguir verde para los cambios deterministas del lote. La suite no se presenta como garantía total.

### Regla de trabajo a partir de ahora
- Priorizar lotes funcionales amplios y verticales (dominio, persistencia, UI, documentación y pruebas relevantes en el mismo lote).
- TDD RED → GREEN para comportamiento nuevo o corregido; refactors puros solo cuando acompañen una necesidad funcional o eliminen un riesgo concreto.
- No abrir PRs de housekeeping por limpieza estética, cobertura sin riesgo identificado o reactivación de Compose UI.
