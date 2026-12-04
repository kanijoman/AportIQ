# Testing

## Principios

Las reglas de contabilidad, riesgo y ejecución se prueban antes de implementarse (TDD). Los ejemplos financieros se contrastan con cálculos manuales independientes. Una prueba debe verificar el resultado y los invariantes, no repetir la implementación.

## Áreas críticas

- ledger: compras, ventas parciales, fees, flujos, dividendos, splits, FX y redondeos;
- posiciones: coste medio, cantidades, ventas superiores a la posición y eventos compensatorios;
- rentabilidad: TWR/MWR, flujos externos, moneda base, benchmark y periodos incompletos;
- datos: duplicados, huecos, timestamps, ajustes retrospectivos y obsolescencia;
- backtesting: look-ahead, survivorship, walk-forward y fills/costes;
- riesgo: límites en los bordes, datos faltantes, correlación, efectivo y kill switch;
- ejecución: idempotencia, aprobación caducada, parciales, timeouts, cancelación y reconciliación;
- permisos: aislamiento entre carteras y usuarios.

## Casos financieros de referencia

Crear fixtures sintéticos sin datos personales. Documentar input, pasos, resultados esperados y convención aplicada. Usar decimal exacto, múltiples monedas y escenarios de redondeo.

## Antes de integrar

- Ejecutar las pruebas nuevas y las de módulos afectados.
- Verificar cálculos con ejemplos independientes.
- Confirmar que no se han incluido secretos ni saldos personales.
- Actualizar los documentos afectados.
- Para cualquier cambio en ejecución real, revisar explícitamente el modo fail-closed y los tests del kill switch.
