# AportIQ — contexto de desarrollo

Documento operativo para asistentes de desarrollo. Mantenerlo breve: describe reglas y mapa, no duplica el detalle de `docs/`.

## Identidad y estado

AportIQ es una herramienta privada para análisis y gestión asistida de inversiones. La primera versión es monousuario por instancia: un propietario puede gestionar varias carteras y sus cuentas de broker; no hay usuarios adicionales, invitaciones ni roles internos. Cada usuario que la utilice tendrá su propia instancia. Universo a estudiar: acciones y exposición a metales. Estado: definición/diseño; no asumir estrategias validadas ni integración de broker real.

## Mapa documental

| Documento | Leer cuando… |
|---|---|
| [ARCHITECTURE.md](docs/ARCHITECTURE.md) | se cambien componentes, contratos, persistencia o stack |
| [STRATEGY.md](docs/STRATEGY.md) | se diseñen señales, reglas, horizontes o perfiles |
| [PORTFOLIOS.md](docs/PORTFOLIOS.md) | se toque ledger, posiciones, efectivo, costes o FX |
| [RISK.md](docs/RISK.md) | se cambien límites, validaciones o kill switch |
| [DATA_SOURCES.md](docs/DATA_SOURCES.md) | se integre o sustituya una fuente de datos |
| [BROKERS.md](docs/BROKERS.md) | se evalúen brokers o APIs |
| [BACKTESTING.md](docs/BACKTESTING.md) | se implementen simulaciones o métricas |
| [EXECUTION.md](docs/EXECUTION.md) | se toque ciclo de órdenes, paper o aprobaciones |
| [REPORTING.md](docs/REPORTING.md) | se cambien rentabilidades o benchmarks |
| [TESTING.md](docs/TESTING.md) | se escriban o ejecuten pruebas |
| [OPERATIONS.md](docs/OPERATIONS.md) | se configure entorno, secretos, backups o despliegue |
| [ROADMAP.md](docs/ROADMAP.md) | se planifiquen fases o se cambie el alcance |
| [DECISIONS.md](docs/DECISIONS.md) | exista una duda sobre algo ya acordado |

Los documentos describen el estado vigente. Las hipótesis, estudios y resultados fechados se guardan en `docs/evaluaciones/`.

## Reglas no negociables

1. **TDD para lógica financiera y de riesgo.** Escribir primero el caso que falla, demostrar rojo y después implementar. Toda corrección contable debe incluir prueba de regresión.
2. **Decimal, nunca float, para dinero.** Definir moneda, precisión y reglas de redondeo explícitas. Fechas y zonas horarias siempre inequívocas.
3. **Ledger como fuente de verdad.** Posiciones, coste medio y efectivo se reconstruyen desde eventos; no se modifican saldos silenciosamente.
4. **Separar señal, riesgo y ejecución.** Una estrategia nunca puede anular los controles de riesgo ni comunicarse directamente con un broker.
5. **Fail closed.** Si falta dato, hay discrepancia, el precio está obsoleto o una validación falla, no se envía la orden.
6. **Aprobación humana obligatoria en real.** La aprobación debe quedar vinculada a la versión exacta de la orden y caduca ante cambios materiales.
7. **Paper y real aislados.** El modo paper no debe poder alcanzar endpoints ni credenciales reales.
8. **No look-ahead ni survivorship bias** en backtesting; documentar datos, universo, costes y supuestos.
9. **No secretos ni datos financieros personales en Git.** Nunca copiar tokens, extractos, posiciones reales ni datos identificables a logs o fixtures.
10. **Documentar las decisiones.** Si cambia una convención de costes, riesgo, contabilidad, broker o arquitectura, actualizar el documento correspondiente y DECISIONS.md.

## Flujo de trabajo

- El backlog oficial está en GitHub Issues. Antes de elegir tarea, revisar bugs y prioridades abiertas.
- Una tarea debe tener alcance verificable y criterios de aceptación.
- Buscar patrones existentes antes de duplicar código.
- Mantener módulos pequeños y contratos explícitos.
- Ejecutar las pruebas afectadas y las comprobaciones financieras independientes.
- Actualizar los documentos como parte de la definición de hecho.
- No activar dinero real ni autonomía sin una decisión explícita, pruebas y revisión de seguridad.
