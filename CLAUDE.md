# AportIQ — contexto para Claude
Doc solo para Claude: terso, sin duplicar el código. Humanos: [README.md](README.md).

## Identidad
Herramienta privada de análisis y gestión asistida de inversiones (acciones y exposición a metales). **Monousuario por instancia**: un propietario, varias carteras y cuentas de broker; sin usuarios, invitaciones ni roles. App Android local-first.
**Stack:** Kotlin 2.5.0 · AGP 8.13.2 · Gradle 8.14.9 · KSP 2.3.15 · Jetpack Compose (BOM 2025.10.01) · Room 2.8.5 · WorkManager 2.12 · JUnit4 + Robolectric 4.18 · SDK 36 (min 26) · bytecode JDK 17, Gradle/tests con **JDK 21** (Robolectric + SDK 36 lo exige).
Módulos: `:core:domain` (Kotlin puro, sin Android) ← `:core:data` (Room, proveedores, workers) ← `:app` (Compose, ViewModel). DI manual.
**Estado (09/12/2026):** ledger multicartera, FX, valoración EOD, riesgo, paper trading supervisado, backtesting walk-forward e informes implementados; **ninguna estrategia validada**, sin broker real. Fase actual: toma de control (épicas en GitHub, ver Backlog).

## Mapa de documentación (leer cuando…)
| Doc | Léelo cuando |
|---|---|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | toques módulos, paquetes, BD Room, proveedores, workers o DI |
| [docs/PORTFOLIOS.md](docs/PORTFOLIOS.md) | ledger, cuentas, posiciones, efectivo, coste medio, FX contable |
| [docs/RISK.md](docs/RISK.md) | perfiles, límites, guardas preoperación, kill switch |
| [docs/STRATEGY.md](docs/STRATEGY.md) | contrato de señal, estrategias, validación estadística |
| [docs/BACKTESTING.md](docs/BACKTESTING.md) | motor, datasets, walk-forward, métricas |
| [docs/EXECUTION.md](docs/EXECUTION.md) | paper broker, propuestas, aprobación, auditoría |
| [docs/BROKERS.md](docs/BROKERS.md) | puerto de broker, investigación de brokers |
| [docs/DATA_SOURCES.md](docs/DATA_SOURCES.md) | EODHD, BCE/Frankfurter, calendarios, procedencia |
| [docs/REPORTING.md](docs/REPORTING.md) | TWR/MWR, benchmarks, informes, informe de riesgo |
| [docs/TESTING.md](docs/TESTING.md) | escribes/ejecutas tests, CI, cobertura, checklist de esquinas |
| [docs/OPERATIONS.md](docs/OPERATIONS.md) | entorno local, builds, firma, secretos, Dependabot, CodeRabbit |
| [docs/UI.md](docs/UI.md) | marca, paleta, tipografía, iconos, splash, textos de UI |
| [docs/ROADMAP.md](docs/ROADMAP.md) | fases, épicas, deuda, límites conocidos |
| [docs/DECISIONS.md](docs/DECISIONS.md) | dudas sobre algo ya decidido (no re-debatir) |

Los docs no se leen enteros: `grep -n '^#' docs/X.md` da el índice (cada uno empieza con `## Mapa del documento`) y se lee solo la sección. La historia vive en `docs/evaluaciones/` (`AAAA-MM-DD_slug.md`, incluidas `2026-12-09_historia-*.md`): al documentar, el doc dice lo que **es**.

## Reglas no negociables
1. **TDD** para toda lógica (financiera y de riesgo sin excepción); toda corrección lleva test de regresión.
2. **BigDecimal, nunca Double/Float, para dinero**, con divisa, escala y `RoundingMode`/`MathContext` explícitos. Fechas y zonas inequívocas (`Instant`/epoch UTC, `Clock` inyectado).
3. **Ledger como fuente de verdad**: posiciones, coste medio y efectivo se reconstruyen desde eventos; correcciones por eventos compensatorios, nunca saldos editados.
4. **Separar señal, riesgo y ejecución**: una estrategia no anula controles ni habla con un broker.
5. **Fail closed**: dato ausente, obsoleto, discrepante o validación fallida ⇒ no hay orden.
6. **Aprobación humana** ligada a la versión exacta de la orden y caducable.
7. **Paper y real aislados** (endpoints, credenciales y libros).
8. **Sin look-ahead ni survivorship** en backtesting; datos, universo, costes y supuestos documentados.
9. **Sin secretos ni datos financieros personales** en Git, logs, fixtures ni URLs registradas.
10. **Decisiones documentadas** en el doc correspondiente y en DECISIONS.md.

## ❌ TDD ES OBLIGATORIO — NUNCA SALTAR ESTE PASO
> **Si modificas código sin haber escrito antes el test que falla → PARA. Escribe el test primero.**

1. Test que describe el comportamiento (`<Clase>Test.kt` en el módulo del código).
2. Ejecutarlo y confirmar **rojo** (un error de compilación por API inexistente cuenta como rojo).
3. Mínimo código para pasar → **verde**. Refactor con el test en verde.
4. **Prueba de rojo**: los tests nuevos deben fallar contra la base; `python scripts/red_proof.py` lo comprueba (compara commits: commitea antes); el CI la repite como job informativo.
5. Estado de test **alcanzable**: constrúyelo con los builders de dominio o jugando eventos por el ledger, no con entidades a mano que el sistema no puede producir.
**Bug → test de regresión** (`<síntoma>Regression` o el bug en el KDoc) que reproduce el fallo exacto y va en el mismo commit. No existe «fix pequeño» sin test.

## Reglas de implementación
- **Infer > ask**; **busca patrones** antes de crear; **adapta > duplica** (80 % de coincidencia ⇒ extiende); **DRY/SOLID**: un concepto, una implementación (FX, mappers, eventos efectivos, métricas).
- **Código, KDoc y comentarios en inglés; textos de UI y docs en español.**
- **Preguntar solo por**: umbrales financieros o de riesgo, alcance ambiguo, decisiones de producto.
- **Esperas largas (CI, builds)**: `Monitor` o `run_in_background` con latido cada 5 min y un mensaje al usuario por evento (estado, qué falta, fallos). Nunca `sleep` en primer plano.
- **Testing tras features**: guiado por el **checklist de esquinas de docs/TESTING.md**; sin tests de constantes sueltas; `assertThrows` comprobando el motivo, no `@Test(expected=…)`; fakes en las fronteras (red, BD), sin librerías de mocks. **No lances la suite completa en local si no hace falta**: ejecuta lo afectado y deja la completa al CI.

| Tocas… | Ejecuta (PowerShell; ver entorno en OPERATIONS) |
|---|---|
| `core/domain` | `.\gradlew.bat :core:domain:test --tests "*<Clase>*"` |
| `core/data` | `.\gradlew.bat :core:data:testDebugUnitTest --tests "*<Clase>*"` |
| `app` | `.\gradlew.bat :app:testDebugUnitTest --tests "*<Clase>*"` |
| entidad/migración Room | lo anterior + `*Migration*` y commitear `core/data/schemas/**/N.json` |
| docs o `CLAUDE.md` | `python scripts/docs_consistency.py` |
| `scripts/` | `python -m unittest discover -s scripts/tests` |

## Calidad (antes de escribir y cada ~100 líneas)
| Comprobación | Umbral | Acción |
|---|---|---|
| Líneas del archivo | >300 aviso · >500 **parar** | extraer clase/fichero **ahora** |
| Longitud de función | >40 | dividir antes de seguir |
| Duplicación | similar existente | reutilizar/extraer |
| Anidación / condicionales | >3 niveles o >5 | refactorizar |
**Refactor ANTES, no después.** Si el archivo ya supera límites (lista en ROADMAP «Deuda»), no añadas código sin avisar: *"Antes de implementar X, [archivo] tiene [problema]. ¿Procedo con 1) refactor + feature (recomendado) 2) solo feature (deuda) 3) solo refactor?"* detekt (`config/detekt/detekt.yml`, baseline en `config/detekt/baseline.xml`) hace cumplir función/anidación/condiciones; `python scripts/size_report.py` lista los ficheros grandes. **Nunca regeneres una baseline para tapar un hallazgo nuevo.**

## Backlog = GitHub Issues
**Antes de proponer o elegir tarea**: `gh issue list --state open --label bug --json number,title,createdAt`, luego `--label epic` y `--search "created:>=AAAA-MM-DD"` desde la última vez; `gh issue view N` de los candidatos. Prioridad: `bug` > bloqueantes del trabajo en curso > `prioridad:alta` > resto; avisa de issues nuevos. Referencia el issue en rama/commit/PR (`Closes #N`). **Épicas** (`epic`, sub-issues nativos de GitHub, etiquetas `area:*` y de tipo): una funcionalidad no está resuelta hasta cerrar sus sub-issues; no saltes de épica sin cerrar la activa (salvo acuerdo; `deferred` para lo aplazado). Hallazgo nuevo → **issue** (con `archivo:línea`, efecto y corrección), no una nota en docs.

## Flujo git
1. Antes de crear rama: `git fetch && git checkout main && git merge --ff-only origin/main`. Rama `tipo/<issue>-<slug>` (`feat`, `fix`, `test`, `refactor`, `docs`, `ci`). `main` protegido (ruleset): solo PRs; se integra con **merge commit**.
2. **Un bloque de funcionalidad = un único PR**, agrupado por naturaleza (misma épica/área/ficheros) con **un commit por issue** (`Closes #N` en cada uno, Conventional Commits en español: `fix(riesgo): …`) con su ciclo TDD y la sincronización de docs; propón el bloque antes de empezar y ábrelo al terminarlo. Pocos PRs, completos (~8-12 issues como máximo).
3. No mezcles naturalezas: bug urgente o cambio de CI van aparte; un cambio de reglas o docs viaja **dentro** del PR del bloque como un commit más.
4. **Nunca abras un PR mientras haya otro abierto** (cualquiera, no solo el que toca tus ficheros): prepara la rama y espera; `pre_pr.py` lo bloquea.
5. **Checklist previa al PR**: `python scripts/pre_pr.py`: rama ≠ main, rebase sobre `origin/main`, ningún otro PR abierto, detekt, docs; avisa de árbol sucio y prueba de rojo.
6. **Commit, push y PR sin preguntar si no hay ningún PR abierto** (`gh pr list`); con uno abierto, esperar a que se integre o a que se pida. Pie: `Co-Authored-By: Claude …`. PR de complejidad media/alta (lógica nueva, varias capas, contratos): **un** `@coderabbitai review` al completarlo (auto-review desactivado), vigilado con `Monitor`; aplica lo pertinente sin más rondas (OPERATIONS «CodeRabbit»). Nunca en docs, tests, config o arreglos pequeños.
7. Fallo de CI ajeno al código (red, runner): `gh run rerun --failed` y una línea al usuario. Un fallo real se arregla en el mismo PR.

- **CHANGELOG para el usuario**: un PR que cambia lo que el usuario nota añade una línea a `CHANGELOG.md` bajo «Sin publicar» (`- [Novedad|Mejora|Corrección] …`, español llano, sin issues ni jerga, ≤ 90 caracteres); es lo que lee la release (OPERATIONS «Release y firma»).

## Tras integrar un PR: limpieza obligatoria (antes de seguir)
1. **Git**: `git fetch --prune`, ff de `main`, borrar ramas locales integradas; comprobar `git branch -r` y `gh pr list`.
2. **Issues**: cerrar resueltos, comentar parciales (`Refs #N`), actualizar épicas y ROADMAP si cambió el estado, crear issues para hallazgos o trabajo diferido, revisar duplicados y los nuevos del usuario.
3. **CI en `main`**: `gh run list --branch main`; un fallo = arreglo o issue.
4. Resumir al usuario (ramas, issues, CI) y proponer la siguiente tarea.

## Definición de hecho (sincronizar docs — obligatorio)
Antes del commit/PR, actualiza (y borra lo que ya no sea cierto) los docs afectados:
| Si cambias… | actualiza |
|---|---|
| módulo, paquete, BD/entidad Room, proveedor, worker, DI | docs/ARCHITECTURE.md |
| ledger, eventos, efectivo, coste, FX contable | docs/PORTFOLIOS.md |
| guardas, perfiles, límites | docs/RISK.md |
| paper, aprobación, auditoría, broker | docs/EXECUTION.md / docs/BROKERS.md |
| motor de backtest, datasets, métricas | docs/BACKTESTING.md |
| señal, estrategia, validación estadística | docs/STRATEGY.md |
| proveedor, sincronización, calendario | docs/DATA_SOURCES.md |
| rentabilidad, benchmark, informes | docs/REPORTING.md |
| tests, CI, cobertura | docs/TESTING.md |
| entorno, build, firma, secretos, Dependabot | docs/OPERATIONS.md |
| marca, paleta, iconos, splash, estilo de UI | docs/UI.md |
| fase, épica, deuda, límite conocido | docs/ROADMAP.md |
| decisión, regla de trabajo, comando | DECISIONS.md / este archivo (≤ 170 líneas; el detalle va a docs/) |

## Patrones obligatorios
- Dinero: `BigDecimal` + `MathContext.DECIMAL128` en productos/divisiones encadenados; comparar con `compareTo`, no `equals`.
- Tiempo: `Clock` inyectado; nunca `System.currentTimeMillis()` ni `LocalDate.now()` en lógica.
- Corrutinas: relanzar `CancellationException`; nada de `runCatching`/`catch (Exception)` que la trague (en `app`, `runCatchingCancellable`).
- Room: cambio de esquema ⇒ nueva migración en la lista única de migraciones de la BD + `N.json` exportado + test de migración. Reglas de negocio en dominio, no en DAOs.
- Capas: repositorios devuelven tipos de dominio; la UI no conoce entidades Room; el ViewModel orquesta casos de uso, no calcula.

## Pitfalls
| ❌ No | ✅ Sí |
|---|---|
| `"\\n"` en textos Kotlin | `"\n"` |
| lista de migraciones copiada en tests | la constante única de la BD |
| FX sin dirección explícita | un único tipo FX con `convert(amount, from, to)` |
| token de proveedor en una URL que acaba en logs/excepciones | redactar `api_token=` al envolver errores |
| buscar overrides de sesión por código EODHD | clave por MIC |
| `JAVA_HOME` 17 para tests | JDK 21 (Robolectric + SDK 36) |
| ruta de usuario con espacios en Windows | `JAVA_TOOL_OPTIONS` de OPERATIONS «Entorno local» |

## Decisiones tomadas (no re-debatir; detalle en [docs/DECISIONS.md](docs/DECISIONS.md))
Android/Kotlin/Room local-first · EODHD (EOD y cotizaciones paper) · BCE + Frankfurter (FX) · modelo de trabajo BasketLab, merge commits · detekt/Kover/lint con baseline · CodeRabbit bajo demanda.
- **Ejecución**: manual asistida (orden aprobada → ejecución en el broker → importación → conciliación); API real y autonomía diferidas; investigación de brokers empezando por **Trade Republic** (sin API oficial de trading).
- **Sin fiscalidad**: solo gestión; el coste medio no es coste fiscal.
- **Estrategias**: objetivo batir al mercado; investigación en Kotlin (`:tools:backtest-cli`); aprobación solo con DSR ≥ 0,95, IC 95 % bootstrap del exceso > 0 y SPA p < 0,05, fijados de antemano.

## Comandos
```powershell
.\gradlew.bat :core:domain:test :core:data:testDebugUnitTest :app:testDebugUnitTest   # suite unitaria (JDK 21)
.\gradlew.bat :app:assembleDebug                                                       # APK debug
.\gradlew.bat detekt :app:lintDebug :core:data:lintDebug                              # calidad (como el CI)
python scripts/pre_pr.py                                                               # antes de gh pr create
gh issue list --label epic                                                             # épicas abiertas
```
Entorno (JDK 17/21, SDK 36, `local.properties`, rutas con espacios): docs/OPERATIONS.md. CI y cobertura: docs/TESTING.md.
