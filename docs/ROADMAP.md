# Hoja de ruta

El backlog detallado vive en GitHub Issues. Este documento describe dependencias y criterio de salida, no sustituye a las Issues.

## Fase 0 — Fundamentos

Definir alcance, modelo de dominio, arquitectura lógica y metodología de trabajo. **Salida:** decisiones básicas documentadas; modelo capaz de representar varias carteras y eventos financieros.

## Fase 1 — Datos

Comparar proveedores gratuitos y sus limitaciones; definir universo negociable, normalización, FX y frecuencia EOD/intradía. **Salida:** fuente inicial reproducible con procedencia y controles de calidad.

## Fase 2 — Contabilidad de cartera

Implementar carteras, ledger, efectivo, posiciones, coste medio, comisiones, corporate actions y rentabilidad neta. **Salida:** casos manuales y pruebas de reconciliación correctos.

## Fase 3 — Estrategias, riesgo y backtesting

Definir contratos de señal, perfiles de riesgo, límites preoperación y marco de backtesting. **Salida:** estrategias reproducibles con costes realistas, comparación con baselines y validación fuera de muestra.

## Fase 4 — Paper trading y supervisión

Implementar paper broker, cola de órdenes, aprobaciones, notificaciones y auditoría. **Salida:** ciclo completo simulado, incluyendo fills parciales, errores y reconciliación.

## Fase 5 — Informes y broker

Definir benchmarks, TWR/MWR, métricas de riesgo; evaluar brokers y contratos de integración. **Salida:** informes verificables y decisión informada sobre si una integración real aporta valor.

## Fase 6 — Ejecución real supervisada

Solo tras validar fases anteriores, implementar integración limitada. **Salida:** sandbox probado, límites, kill switch, aprobación explícita, idempotencia y reconciliación.

## Fase 7 — Autonomía limitada

Evaluar, no presuponer, operaciones sin aprobación individual para subconjuntos muy acotados. Requiere evidencia prolongada, límites cuantitativos, monitorización y decisión go/no-go.

## Orden recomendado

Fundamentos → datos y normalización → ledger y costes → estrategia/riesgo/backtesting → paper trading → informes y broker → ejecución real supervisada → eventual autonomía.

Las prioridades P0/P1/P2 de Issues marcan importancia, no sustituyen las dependencias.

## Backlog

[Consultar las GitHub Issues de AportIQ](https://github.com/kanijoman/AportIQ/issues). Cada tarea incluye fase, prioridad y criterios de aceptación.
