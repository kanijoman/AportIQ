# Ejecución y ciclo de órdenes

## Etapas

1. **Research:** generación de señales sin órdenes.
2. **Paper:** simulación completa con fills y costes modelados; sin conectividad real.
3. **Real supervisado:** adaptador de broker separado; cada orden requiere aprobación humana vigente.
4. **Autonomía limitada:** fuera del alcance inicial y solo tras decisión documentada.

## Ciclo y estados

Una orden propuesta pasa por validación de riesgo, espera de aprobación, envío, aceptación/rechazo, fills parciales o completos, cancelación/expiración y reconciliación. Distinguir aceptación por broker de ejecución real.

## Idempotencia y fallos

Cada orden tiene identificador interno estable y clave idempotente. Ante timeout o resultado incierto, consultar primero al broker; no repetir a ciegas. Registrar la intención y la respuesta externa. Un fill parcial actualiza ledger como evento independiente.

## Aprobación humana

Mostrar cartera, instrumento, lado, cantidad, tipo, límite, precio observado, caducidad, comisión/spread/FX estimados, impacto y resultado de controles. La aprobación se liga a esa versión exacta y se invalida si cambian condiciones materiales. Rechazo o timeout nunca ejecuta.

## Paper broker

Debe ser imposible que el modo paper alcance endpoint, token o cuenta real. Los supuestos de fill, slippage, spread y latencia deben ser visibles y parametrizables. Probar rechazos, parciales, errores y cancelaciones.
