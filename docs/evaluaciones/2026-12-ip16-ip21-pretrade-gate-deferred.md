# IP-16 / IP-21 — alcance pendiente del control preoperación

Fecha: 2026-12-08

## Decisión

El lote original de la PR #190 no se completa en esta iteración. Se conserva únicamente la mejora de dominio que introduce una intención manual explícita y un gate fail-closed genérico. No se debe interpretar esa infraestructura como un control de riesgo conectado al flujo de ejecución.

La PR #190 no implementa ni garantiza que las órdenes paper pasen por el evaluador. Por tanto, hasta completar el trabajo descrito aquí, el modo paper no debe anunciarse como protegido por un gate preoperación obligatorio.

## Implementado y verificable

- `PreTradeIntent` es un contrato sellado que distingue señales de estrategia de órdenes manuales.
- `ManualTradeIntent` valida identidad, ámbito, vigencia, precio de referencia, moneda y motivo.
- `PreTradeRiskGate` convierte ausencia de contexto y errores de captura/evaluación en denegación; propaga la cancelación de corrutinas.
- Hay pruebas unitarias del contrato de intención manual y del comportamiento fail-closed.
- El CI Android del commit `0e61b3e6692ce12bae929a6fed88e7b45b1d3cf0` terminó correctamente.

## No implementado

1. Persistencia Room de guardrails globales y perfiles de riesgo con versión, activación validada e historial.
2. Proveedor de contexto preoperación autoritativo que reúna, para la cuenta y listing exactos, ledger/saldos/posiciones, valoración, cotización reciente, clasificación verificada y calidad de mercado.
3. Integración obligatoria del gate en `approveProposal` y reevaluación inmediatamente antes de `PaperBroker.submitOrder`.
4. Vinculación de la aprobación a la versión de política y huella del contexto; invalidación ante cambios materiales.
5. Auditoría durable de decisiones y transiciones del ciclo, con atomicidad/idempotencia y recuperación.
6. Pruebas de repositorio, migración y concurrencia que demuestren que ninguna ruta puede omitir el gate.

## Motivo para diferir

Los componentes actuales no proporcionan todavía un origen único y verificable para todos los datos requeridos por el evaluador. La captura periódica de valoración no prueba la vigencia de la cotización del listing exacto ni la calidad de mercado en el instante de ejecución. Conectar el gate usando datos parciales o valores por defecto daría una falsa garantía de seguridad.

No se deben inventar límites, inferir datos ausentes ni permitir un bypass para mantener operativa la aprobación o el envío.

## Criterios para retomar

Retomar IP-16/IP-21 como un lote funcional único cuando se pueda implementar y probar conjuntamente:
- repositorio versionado de políticas;
- contexto preoperación completo y fail-closed;
- gate obligatorio en aprobación y envío;
- auditoría transaccional/reconciliable;
- pruebas TDD de dominio, Room y repositorio.

La finalización requiere CI verde en el commit final. CodeRabbit no es un requisito de integración.
