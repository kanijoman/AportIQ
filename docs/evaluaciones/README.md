# Evaluaciones e historia

Informes fechados que no describen el estado vigente: estudios, decisiones con su análisis, auditorías e historia archivada de los documentos de `docs/`. Lo que **es** vive en los documentos core ([CLAUDE.md](../../CLAUDE.md)); aquí queda por qué y cuándo.

## Convención
- Nombre: `AAAA-MM-DD_slug.md`, con la fecha real del estudio (primer commit o fecha declarada en el propio informe) y un slug en minúsculas con guiones. Si ayuda a localizarlo, el número de issue va al final del slug: `2026-12-07_exposure-limits-plan-16.md`.
- Un informe no se reescribe para reflejar el estado actual: se añade una nota fechada o se actualiza su línea de estado (p. ej. «integrado en `main` (PR #N)»). El estado vigente se documenta en el doc core correspondiente.
- Identificadores: issues como `#N`. Los informes anteriores al 09/12/2026 usan identificadores internos `IP-N`; equivalencias: IP-N = #N para N ≤ 48; IP-52 = #78; IP-53 = #80; IP-54..IP-61 = #115..#122; IP-62..IP-65 = #152..#155.
- Conservar los resultados negativos para no repetir experimentos.

## Tipos de informe
- **Spike o decisión**: pregunta, alternativas, fuentes, decisión y consecuencias. La decisión resumida va también a [DECISIONS.md](../DECISIONS.md).
- **Estudio medido**: pregunta, hipótesis, datos/fuentes, método, supuestos, resultados, limitaciones, conclusión e issue relacionado (proveedores, cobertura, backtests, validaciones de riesgo).
- **Auditoría**: revisión del código o de los tests contra reglas y contratos, con hallazgos convertidos en issues.
- **Historia archivada** (`AAAA-MM-DD_historia-<doc>.md`): el texto anterior de un documento core cuando se reescribió como estado vigente; cabecera `# Historia de <doc> (archivo)`.

## Índice

### Spikes, decisiones y estudios
- [2026-12-05_data-providers-universe-design.md](2026-12-05_data-providers-universe-design.md) — proveedores de datos, universo inicial (acciones y metales cotizados) y modelo de datos; recomendación de PoC EODHD vs Twelve Data (#5).
- [2026-12-06_index-coverage-matrix-78.md](2026-12-06_index-coverage-matrix-78.md) — matriz documental de cobertura de índices y vehículos cotizados (IBEX 35, S&P 500, Nasdaq, Nikkei); no es PoC autenticada (#78).
- [2026-12-06_returns-methodology-23.md](2026-12-06_returns-methodology-23.md) — metodología TWR y MWR (XIRR) y sus convenciones (#23).
- [2026-12-07_exposure-limits-plan-16.md](2026-12-07_exposure-limits-plan-16.md) — plan por etapas de límites de exposición por moneda de cotización y clase de activo (#16).
- [2026-12-07_fx-selection-policy.md](2026-12-07_fx-selection-policy.md) — política FX versionada y determinista para valoración y transacciones (PR #128, #129).
- [2026-12-07_room-listing-persistence-119.md](2026-12-07_room-listing-persistence-119.md) — Room v3: listings y mappings de proveedor sin reinterpretar el histórico (#119).
- [2026-12-07_listing-ledger-projection-119.md](2026-12-07_listing-ledger-projection-119.md) — posiciones y coste medio independientes por listing (#119).
- [2026-12-07_listing-aware-trade-entry-119.md](2026-12-07_listing-aware-trade-entry-119.md) — alta de operaciones con listing y moneda de negociación explícitos (#119).
- [2026-12-07_listing-aware-valuation-119.md](2026-12-07_listing-aware-valuation-119.md) — valoración y precios point-in-time separados por listing (#119).
- [2026-12-08_eod-market-data-valuation.md](2026-12-08_eod-market-data-valuation.md) — integración de precios EOD de EODHD y valoración de cartera (PR #168).
- [2026-12-08_eod-market-session-overrides.md](2026-12-08_eod-market-session-overrides.md) — cierres extraordinarios, cierres anticipados y suspensiones con boletín oficial.
- [2026-12-08_eod-scheduled-sync-169.md](2026-12-08_eod-scheduled-sync-169.md) — sincronización EOD programada, revisiones append-only y estado operativo (#169).

### Auditorías
- [2026-12-06_test-coverage-audit-80.md](2026-12-06_test-coverage-audit-80.md) — auditoría retrospectiva de cobertura de tests y estrategia por niveles (#80, #152..#155).
- [2026-12-07_dry-solid-refactor-audit-115.md](2026-12-07_dry-solid-refactor-audit-115.md) — auditoría DRY/SOLID y lotes de refactorización (#115..#122).
- [2026-12-09_auditoria-toma-de-control.md](2026-12-09_auditoria-toma-de-control.md) — auditoría de toma de control al adoptar el modelo de trabajo de BasketLab; origen de los bugs de integridad abiertos el 09/12/2026.

### Historia archivada
- [2026-12-09_historia-architecture.md](2026-12-09_historia-architecture.md) — texto anterior de ARCHITECTURE.md.
- [2026-12-09_historia-backtesting.md](2026-12-09_historia-backtesting.md) — texto anterior de BACKTESTING.md.
- [2026-12-09_historia-data-sources.md](2026-12-09_historia-data-sources.md) — texto anterior de DATA_SOURCES.md.
- [2026-12-09_historia-execution.md](2026-12-09_historia-execution.md) — texto anterior de EXECUTION.md.
- [2026-12-09_historia-operations.md](2026-12-09_historia-operations.md) — texto anterior de OPERATIONS.md.
- [2026-12-09_historia-reporting.md](2026-12-09_historia-reporting.md) — texto anterior de REPORTING.md (secciones por issue #22, #25, #26).
- [2026-12-09_historia-risk.md](2026-12-09_historia-risk.md) — texto anterior de RISK.md (plan inicial y secciones por issue #14, #16, #25, #118).
