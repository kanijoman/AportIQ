# Diseño de atribución del ledger a cuentas de broker

**Estado:** propuesta de dominio para revisión; no implementada.
**Fecha:** 2026-12-05
**Issue:** [#51](https://github.com/kanijoman/AportIQ/issues/51)

## Problema

La cartera es la unidad de consolidación y el ledger actual solo identifica `portfolioId`. Aunque una cartera puede relacionarse con varias cuentas mediante `portfolio_broker_accounts`, hoy no se puede reconstruir el efectivo ni las posiciones de cada cuenta. La relación cartera-cuenta no atribuye por sí sola las operaciones.

El objetivo es poder proyectar el mismo historial a dos niveles:
- **Cartera:** efectivo y posiciones consolidados, sin duplicar flujos internos.
- **Cuenta:** efectivo y posiciones asignados a una cuenta concreta, para conciliación con el broker.

No se introduce multiusuario ni se guardan credenciales del broker en estas entidades.

## Propuesta de reglas de dominio

### Atribución de movimientos

Añadir a cada evento:
- `brokerAccountId: String?`: cuenta a la que se atribuye el movimiento.
- `accountAttribution: ACCOUNT | PORTFOLIO | LEGACY_UNATTRIBUTED`: significado explícito de la atribución.
- `transferId: String?`: identificador compartido por las dos patas de una transferencia interna.
- `reversesTransferId: String?`: referencia opcional para una pareja de transferencia compensatoria; ambas patas deben apuntar al mismo `transferId` original.

Reglas para eventos nuevos:

| Tipo | Atribución | Regla |
|---|---|---|
| `BUY`, `SELL` | `ACCOUNT` obligatoria | Requieren una cuenta vinculada a la cartera. Un fill no se puede asignar solo al nivel cartera. |
| `DEPOSIT`, `WITHDRAWAL` | `ACCOUNT` o `PORTFOLIO` | Cuenta cuando el movimiento pertenece a una cuenta de broker; nivel cartera cuando es un flujo externo aún no asignado a una cuenta. |
| `TRANSFER_OUT`, `TRANSFER_IN` | `ACCOUNT` obligatoria | Deben formar una pareja atómica con el mismo `transferId`. |

`PORTFOLIO` solo se permite para depósitos y retiradas. No representa una cuenta desconocida: significa deliberadamente que el efectivo pertenece al agregado de la cartera y no al saldo conciliable de ninguna cuenta.

`LEGACY_UNATTRIBUTED` se reserva a eventos históricos migrados. No se asignará retrospectivamente una cuenta por inferencia, proximidad temporal o ticker. Su saldo permanecerá visible como no atribuido hasta una conciliación/manualidad futura explícita.

La relación actual permite que una cuenta se vincule a varias carteras. Se conserva: cada evento debe validar la pareja exacta `(portfolioId, brokerAccountId)` en `portfolio_broker_accounts`; la proyección por cuenta suma los eventos atribuidos a esa cuenta a través de sus carteras vinculadas. No se cambia a una relación 1:N en este lote.

### Transferencias entre cuentas

Una transferencia interna no es un depósito ni una retirada externa. Se representa con dos eventos:
- `TRANSFER_OUT`: importe de efectivo negativo en la cuenta origen.
- `TRANSFER_IN`: el mismo importe positivo en la cuenta destino.

Las dos patas deben:
- Compartir `transferId`, cartera, moneda, fecha efectiva e importe absoluto.
- Referenciar cuentas distintas, ambas vinculadas a la misma cartera.
- Ser insertadas y validadas dentro de una única transacción.
- No contener instrumento, cantidad, precio ni comisión.
- No poder persistir individualmente ni quedar una pata huérfana.

La proyección consolidada de cartera suma ambas patas y su efecto neto es cero. La proyección por cuenta refleja la salida y entrada respectivas. No se admiten transferencias entre monedas distintas ni entre carteras distintas en esta primera versión; conversiones FX y transferencias inter-cartera quedan fuera de alcance.

Las comisiones de transferencia no se incluyen en las patas: requerirán un movimiento de gasto explícito y separado cuando se modele ese caso. No deben ocultarse reduciendo el importe recibido.

### Correcciones y auditoría

Se mantiene el ledger append-only. Una transferencia es una unidad lógica indivisible: nunca se permite compensar una sola pata con el mecanismo actual `reversesEventId`. Una corrección futura deberá registrar una pareja compensatoria atómica y enlazar ambas patas con el mismo `reversesTransferId`, apuntando al `transferId` original. No se permitirá compensar una transferencia dos veces ni compensar una sola pata. Las reglas de esa API se implementarán junto con las transferencias, no como una edición retroactiva de filas.

Para eventos normales se conserva el mecanismo actual de compensación, incluyendo la obligación de pertenecer a la misma cartera y reproducir los campos económicos.

## Proyección y conciliación

La proyección debe poder obtener:
1. Snapshot consolidado de cartera (comportamiento actual).
2. Snapshot de una cuenta, filtrando eventos atribuidos a esa cuenta.
3. Efectivo de nivel cartera no atribuido a cuenta.
4. Totales de control: suma de efectivo por cuenta + efectivo de nivel cartera = efectivo consolidado, por moneda.

Las transferencias deben cancelar en el agregado de cartera y mover efectivo entre cuentas sin alterar unidades, coste medio ni exposición de posiciones. Las posiciones se agrupan por instrumento dentro de cada cuenta y se consolidan sumando cantidades/costes de las cuentas.

La conciliación contra el broker queda limitada a efectivo y posiciones representados por eventos/fills confirmados. No se promete conciliación automática de operaciones corporativas, intereses, retenciones, FX o comisiones no modeladas.

## Persistencia y migración Room

La implementación prevista requiere incrementar Room de v1 a v2:
- Añadir `brokerAccountId` nullable, `accountAttribution` no nulo, `transferId` nullable y `reversesTransferId` nullable a `ledger_events`.
- Exportar y versionar el esquema Room v2 en el repositorio.
- Añadir una migración explícita v1 → v2, sin `fallbackToDestructiveMigration`.
- Marcar todas las filas existentes como `LEGACY_UNATTRIBUTED` y mantener `brokerAccountId = NULL`; no se inventan asignaciones.
- Añadir una clave foránea compuesta `(portfolioId, brokerAccountId)` hacia `portfolio_broker_accounts(portfolioId, brokerAccountId)`. La nulabilidad de `brokerAccountId` permite eventos legacy y de nivel cartera; las reglas de dominio determinan cuándo es admisible.
- Añadir índices para consultas por cuenta y fecha.
- Validar que la cuenta existe y está vinculada a la cartera antes de insertar.

La migración debe probarse con una base v1 que contenga cartera, varias cuentas, instrumentos, compras/ventas, flujos y compensaciones. Tras migrar, todos los eventos históricos deben seguir proyectando el mismo snapshot consolidado que antes.

## Pruebas necesarias antes de cerrar #51

- Atribución válida e inválida de BUY/SELL y cashflows.
- Rechazo de cuenta inexistente o no vinculada a la cartera.
- Migración v1 → v2 preservando todos los eventos y el snapshot consolidado.
- Eventos legacy sin cuenta conservados como `LEGACY_UNATTRIBUTED`.
- Pareja de transferencia válida, rechazo de pata única, duplicada, moneda distinta, misma cuenta, distinta cartera o cuenta no vinculada.
- Atomicidad: ante cualquier fallo no se persiste ninguna de las dos patas.
- Transferencia neutra a nivel cartera y correcta a nivel cuenta.
- Invariantes de conciliación por moneda y consistencia de posiciones consolidadas.
- Rechazo de compensación individual de una pata y de compensación duplicada de una transferencia completa.

## Fuera de alcance

- Integración con API de un broker, descarga de extractos o conciliación automática.
- Importación de fills, operaciones corporativas, intereses, impuestos o retenciones.
- Transferencias FX o entre carteras.
- Reparto porcentual de una cuenta entre carteras.
- Modificación de la UI de Foundation.
- Cambio de proveedor de datos o ejecución real.

## Secuencia de implementación propuesta

1. Aceptar/revisar estas reglas de dominio.
2. Añadir tipos y proyecciones puras en `core:domain`, con pruebas.
3. Implementar entidades, FK, índices y migración Room v2.
4. Añadir operaciones transaccionales de cashflow atribuido y transferencia emparejada.
5. Añadir pruebas Robolectric y, cuando se resuelva #48, pruebas instrumentadas.
6. Actualizar Foundation y cerrar #51 solo cuando todos los criterios estén implementados y probados.
