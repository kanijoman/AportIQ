# Decisiones tomadas (para Claude)

Lo decidido y no re-debatible, con su razón, fecha y excepciones; [CLAUDE.md](../CLAUDE.md) lleva una línea por decisión y apunta aquí. Una decisión nueva se añade aquí (la más reciente primero dentro de cada sección) y su línea allí. Si la evidencia cambia, se reabre explícitamente («Sustituye a …»), no se mantiene una convención obsoleta.

## Mapa del documento
- Producto y alcance -> qué es AportIQ, qué no hace y cómo opera (ejecución, fiscalidad, estrategias).
- Stack y arquitectura -> plataforma, persistencia, proveedores.
- Contabilidad -> modelo del ledger y atribución a cuentas.
- Datos -> frecuencia, proveedores, FX, universo.
- Proceso de desarrollo -> modelo de trabajo, ramas, calidad, revisión.
- Cuestiones abiertas -> lo que aún no está decidido (con issue).

## Producto y alcance
- **Estrategias: objetivo batir al mercado con criterio estadístico fijado de antemano (09/12/2026, #270).** El éxito es el exceso frente al benchmark de la cartera, tras costes reales (comisión del broker, spread, FX) y fuera de muestra. Una estrategia se aprueba solo si cumple a la vez: Deflated Sharpe Ratio ≥ 0,95 sobre el exceso, límite inferior del IC 95 % por block bootstrap del exceso anualizado > 0 y SPA de Hansen p < 0,05 contando todas las variantes probadas. Si ninguna pasa, se documenta y el motor se reorienta a riesgo y asignación. Razón: con datos EOD y costes minoristas el sobreajuste es el riesgo dominante. Descartado al inicio: aprendizaje automático (sobreajuste, explicabilidad). Investigación en Kotlin (`:tools:backtest-cli` sobre `:core:domain`), una sola implementación compartida con la app; descartado Python + port (dos implementaciones). Excepción: ninguna; el criterio no se relaja a posteriori.
- **Ejecución manual asistida; API real y autonomía diferidas (09/12/2026, #262, #273).** AportIQ propone, evalúa riesgo y registra la aprobación; el usuario ejecuta en su broker; el fill se importa y se concilia. Razón: Trade Republic (broker del usuario) no tiene API oficial de trading y prohibimos scraping o APIs no autorizadas; IBKR tiene API pero exige un gateway siempre encendido, incompatible con una app solo Android. Se investiga primero Trade Republic y después alternativas (#272); la ejecución por API se reabre solo con una decisión go/no-go basada en esa investigación.
- **Sin fiscalidad (09/12/2026).** AportIQ es solo gestión: no calcula ganancias patrimoniales ni genera información para la declaración. El coste medio del ledger no es coste fiscal (el IRPF usa FIFO por lotes). Se reabre solo si el usuario lo pide.
- **Instancia monousuario con varias carteras (04/12/2026, #1, #10).** Un propietario por instancia; varias carteras y cuentas de broker; sin usuarios, invitaciones ni roles. Otras personas usan instancias independientes. Se reabre con una necesidad real de compartir.
- **Aprobación humana obligatoria** para toda operación real en la primera etapa, ligada a la versión exacta de la orden.
- **Límites globales y políticas de riesgo como constantes versionadas en código (09/12/2026, #290).** `AportIqRiskPolicy` (`aportiq-risk-policy-1`) fija los techos globales y las políticas de calidad de mercado, exposición por divisa de cotización y por clase; valores en [RISK.md](RISK.md). El perfil del usuario, editable en la app, solo puede endurecerlos. Razón: un techo que el propio usuario puede subir deja de ser un techo. Descartado: configurarlos en la app. Cambiar un valor es un PR revisado con versión nueva y entrada aquí.
- **Origen explícito de cada propuesta: manual o de estrategia (09/12/2026, #201, #287).** Toda orden, también la paper creada a mano, pasa por el evaluador preoperación antes de la aprobación humana. Una propuesta `STRATEGY` exige su `StrategySignal` y todas sus comprobaciones; una `MANUAL` no lleva señal y omite solo esas comprobaciones, pero se le aplican todos los límites (kill switch, riesgo por operación, exposición, pérdida diaria, drawdown, frescura, desviación de precio y ritmo). El origen lo fija quien crea la propuesta y queda en la decisión persistida. Sin perfil de riesgo activo no se aprueba ninguna orden (fail closed). Descartado: fabricar una señal «manual» (comprobaciones vacías y auditoría engañosa).
- **Despliegue progresivo**: investigación → paper → real supervisado → posible autonomía limitada, cada paso con decisión explícita.
- **Informes frente a benchmarks** son funcionalidad central.

## Stack y arquitectura
- **Android nativo, local-first, Kotlin + Jetpack Compose + Room + WorkManager (12/2026, #2, #31).** Sustituye a los candidatos iniciales (Python, PostgreSQL/Supabase, React), que nunca se implementaron. Razón: uso personal en el móvil, datos solo en el dispositivo, sin servidor que operar. Módulos `:core:domain` (Kotlin puro) ← `:core:data` ← `:app`; DI manual. Consecuencias conocidas: sin copia de seguridad hoy (`allowBackup=false`; copia cifrada en #256); WorkManager no garantiza horas exactas; la ejecución por API de broker no cabe sin un componente siempre encendido.
- **Modernización coordinada del stack (09/12/2026, #255).** AGP 9.5 + Gradle 9.9 + Kotlin integrado + Compose BOM reciente + SDK 37 en un único cambio, después de la épica de integridad y antes de la de deuda. Razón: AGP 9 exige Gradle ≥ 9.6 y retirar el plugin `kotlin-android`; subir paquetes sueltos rompe el CI (Dependabot #39, #104, #107). Room 3 no se adopta por ahora (librería nueva, sin beneficio inmediato); se estudia junto con KMP.

## Contabilidad
- **Ledger por cuenta de broker con transferencias de dos patas (05/12/2026, #51).** Cada evento lleva `brokerAccountId`, `accountAttribution` (`ACCOUNT`/`PORTFOLIO`/`LEGACY_UNATTRIBUTED`), `transferId` y `reversesTransferId`; BUY/SELL y transferencias exigen `ACCOUNT`; `PORTFOLIO` solo para depósitos y retiradas. Transferencias como dos patas atómicas en la misma cartera y moneda, sin comisión; se valida la pareja exacta `(portfolioId, brokerAccountId)`; ledger append-only y una transferencia se corrige con una pareja inversa, nunca una pata suelta. Razón: la cartera consolida, pero conciliar con el broker exige efectivo y posiciones por cuenta. Persistencia (Room v2, 05/12/2026): migración explícita que marca el histórico como `LEGACY_UNATTRIBUTED` sin tocar importes, FK compuesta hacia `portfolio_broker_accounts`, alta manual sin cuenta en la cuenta local `MANUAL`, y proyección completa antes de insertar (una transferencia inválida no persiste ninguna pata). Descartadas: inferir la cuenta del histórico, relación 1:N, reparto porcentual de una cuenta entre carteras, transferencia como depósito + retirada, descontar comisión, revertir una pata, `fallbackToDestructiveMigration`. Excepción: transferencias con FX o entre carteras, fuera de alcance. Detalle vigente: [PORTFOLIOS.md](PORTFOLIOS.md).
- **Ledger como fuente de verdad** con eventos compensatorios; BigDecimal en todo importe; sin redondeo implícito (la política por divisa está pendiente, #210).

## Datos
- **EOD por mercado como frecuencia inicial (05/12/2026).** Intradía solo si una estrategia validada lo exige y conserva ventaja tras costes y latencia. Evaluación: [2026-12-05_data-providers-universe-design.md](evaluaciones/2026-12-05_data-providers-universe-design.md).
- **EODHD como proveedor de precios EOD y de cotizaciones retrasadas para paper (12/2026).** Integrado en `core/data` (barras EOD, bid/ask retrasado, calendario de bolsa). La PoC comparativa con Twelve Data sigue abierta (#5); hasta entonces no se contrata plan anual. Cotizaciones paper limitadas a XNAS/XNYS en USD.
- **BCE como FX de referencia con Frankfurter como respaldo (12/2026).** Solo informativo/contable; nunca sustituye el cambio y coste efectivos del broker.
- **Modelo de datos separado**: Instrument, Listing, ProviderMapping, observaciones de mercado y FX, acciones corporativas y calendario (#7, #119).
- **Universo inicial**: acciones líquidas US/Europa seleccionadas y ETC/ETP de oro y plata; LBMA es benchmark con licencia, no activo (#6, #8).

## Proceso de desarrollo
- **Modelo de trabajo de BasketLab (09/12/2026, #233).** CLAUDE.md terso + docs «para Claude» con «Mapa del documento» y estado vigente (historia en `evaluaciones/`), TDD con prueba de rojo, umbrales de calidad (300/500 líneas, 40 por función, anidación 3), backlog en épicas con sub-issues nativos y etiquetas `area:*`, un PR por bloque con un commit por issue, limpieza obligatoria tras integrar. Auditoría de partida: [2026-12-09_auditoria-toma-de-control.md](evaluaciones/2026-12-09_auditoria-toma-de-control.md).
- **Integración con merge commit; ramas borradas al integrar (09/12/2026).** Squash y rebase desactivados para conservar un commit por issue. `main` protegido por ruleset (sin borrado ni force-push; check requerido «Android (tests + detekt + lint)»).
- **Calidad con herramientas y baseline (09/12/2026, #224, #225, #226).** detekt, Kover y Android lint; la deuda existente queda en baseline y solo falla lo nuevo; Kover exige ≥ 82 % de líneas en `main` (medido 84,8 %). Descartado: solo convención (BasketLab), porque Kotlin permite automatizarlo barato.
  - detekt `dev.detekt` 2.0.0-alpha.7: la 1.23 no soporta Kotlin 2.5. Se aplica en el proyecto raíz sobre las fuentes de los tres módulos porque, aplicado por módulo, lee los source sets de Kotlin Android y Kotlin 2.5 lo rechaza como error de configuración. Solo reglas de estructura y complejidad (sin type resolution).
  - Sin ktlint/formatting: el wrapper de detekt 2.0 alpha falla con finales de línea CRLF en Windows. El estilo lo fija `.editorconfig`; reevaluar con detekt 2.0 estable.
- **CodeRabbit bajo demanda (09/12/2026, #223).** El repositorio no recibe revisiones automáticas (<10 estrellas); `auto_review` desactivado y un `@coderabbitai review` por PR de complejidad media o alta (OPERATIONS).
- **Entorno local por línea de comandos (09/12/2026).** JDK 17 + JDK 21 y Android SDK con cmdline-tools; Android Studio opcional; el APK de release se genera en Actions.

## Cuestiones abiertas
- Proveedor definitivo de datos tras la PoC (#5) y cobertura europea/BME/LSE (#78).
- ETC/ETP concretos por ISIN y listing (#6, #8).
- Broker: formatos de exportación de Trade Republic y alternativas (#272).
- Límites cuantitativos pendientes y kill switch completo (#16).
- Benchmarks por clase de activo, geografía y divisa más allá de la política actual.
