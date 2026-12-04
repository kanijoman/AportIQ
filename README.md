# AportIQ

**Herramienta privada de análisis, seguimiento y gestión asistida de inversiones.**

AportIQ nace como una aplicación de uso personal y, eventualmente, de un grupo reducido de personas de confianza. Su objetivo es analizar mercados, gestionar varias carteras, evaluar estrategias y preparar operaciones con controles explícitos. No se plantea inicialmente como producto comercial.

> **Estado del proyecto:** arquitectura y dominio v0.1 cerrados; implementación inicial de Foundation Android en curso. No existe todavía una estrategia validada ni ejecución real conectada a un broker. Toda estrategia deberá demostrar su comportamiento antes de utilizar capital real.

## Objetivos

- Analizar oportunidades de inversión en acciones y exposición a metales, con posibilidad de ampliar el universo de instrumentos.
- Gestionar varias carteras independientes dentro de una instancia monousuario, con sus posiciones, efectivo, flujos, operaciones, costes y divisa base.
- Reconstruir posiciones y coste medio desde un libro de operaciones verificable.
- Evaluar señales de compra y venta, perfiles de riesgo y objetivos configurables.
- Validar estrategias con datos históricos y simulación en papel antes de operar.
- Exigir aprobación humana explícita para toda operación real en la primera etapa.
- Comparar la rentabilidad de cada cartera con benchmarks apropiados para distinguir resultados propios de la evolución general del mercado.

## Principios de diseño

1. **Primero la contabilidad, después las señales.** El ledger y los movimientos de efectivo son la fuente de verdad.
2. **La seguridad prevalece sobre la oportunidad.** Datos obsoletos, costes desconocidos o controles incumplidos bloquean la operación.
3. **Simulación antes de dinero real.** Backtesting y paper trading son fases de validación obligatorias.
4. **Control humano por defecto.** Ninguna orden real se envía sin aprobación vigente y ligada a la versión exacta de la orden.
5. **Trazabilidad completa.** Se debe poder reconstruir qué datos, reglas y aprobaciones llevaron a cada decisión.
6. **Decisiones técnicas basadas en evidencia.** Stack, proveedores y broker se evaluarán; no se presuponen.

## Alcance inicial a estudiar

El universo inicial comprende acciones y metales. Se investigarán vehículos negociables concretos (acciones, ETF/ETC u otros instrumentos disponibles), sin asumir que una referencia spot sea directamente invertible. EOD será el candidato natural para la primera operativa; intradía queda como posible evolución condicionada a datos, costes, latencia, liquidez y validación.

## Foundation Android\n\nLa implementación inicial se desarrolla en la rama [`feature/foundation-android`](https://github.com/kanijoman/AportIQ/tree/feature/foundation-android). El estado, módulos, modelo Room y tareas pendientes están descritos en [docs/FOUNDATION.md](docs/FOUNDATION.md). El proyecto aún no se considera validado hasta completar la compilación y las pruebas en CI.\n\n## Documentación

| Documento | Contenido |
|---|---|
| [CLAUDE.md](CLAUDE.md) | Contexto de trabajo y reglas para asistentes |
| [Arquitectura](docs/ARCHITECTURE.md) | Componentes, flujos y alternativas técnicas |
| [Hoja de ruta](docs/ROADMAP.md) | Fases, dependencias y estado |
| [Decisiones](docs/DECISIONS.md) | Decisiones confirmadas y cuestiones abiertas |
| [Estrategias](docs/STRATEGY.md) | Hipótesis y señales |
| [Carteras](docs/PORTFOLIOS.md) | Ledger, posiciones y costes |
| [Riesgo](docs/RISK.md) | Límites y controles |
| [Fuentes de datos](docs/DATA_SOURCES.md) | Calidad, cobertura, coste y licencias |
| [Brokers](docs/BROKERS.md) | Evaluación e integración |
| [Backtesting](docs/BACKTESTING.md) | Validación histórica |
| [Ejecución](docs/EXECUTION.md) | Paper trading, aprobaciones y órdenes |
| [Informes](docs/REPORTING.md) | Rentabilidad y benchmarks |
| [Testing](docs/TESTING.md) | Estrategia de pruebas |
| [Operaciones](docs/OPERATIONS.md) | Configuración, secretos y recuperación |
| [Evaluaciones](docs/evaluaciones/README.md) | Registro de estudios cerrados |

## Desarrollo

El backlog vive en **GitHub Issues**. Las tareas iniciales están organizadas por fases y prioridad P0/P1/P2. Antes de empezar una funcionalidad, revisar issues abiertos y los documentos especializados.

No añadir al repositorio credenciales de broker, tokens, extractos, saldos reales ni datos personales. Cada instancia corresponde a un único propietario; otras personas utilizan sus propias instancias independientes. Los datos financieros privados deben permanecer fuera de Git y separados por instancia/cartera.

## Aviso

AportIQ es una herramienta personal de análisis y gestión. Sus cálculos y señales no garantizan resultados ni sustituyen el criterio del titular. Antes de cualquier operación real deben verificarse el software, los datos, los costes, los controles de riesgo y las condiciones del broker. La decisión final de inversión corresponde siempre al usuario.

## Backlog

El seguimiento del trabajo se realiza en [GitHub Issues](https://github.com/kanijoman/AportIQ/issues), organizado por fases y prioridades.
