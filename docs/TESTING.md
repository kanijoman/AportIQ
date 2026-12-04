# Testing

## Principios

Las reglas de contabilidad, riesgo y ejecución se prueban antes de implementarse (TDD). El flujo obligatorio es:

1. **Rojo:** añadir un test que reproduzca el defecto o defina el comportamiento y comprobar que falla por la razón esperada.
2. **Verde:** implementar el cambio mínimo para superar el test.
3. **Refactor:** mejorar diseño sin alterar el comportamiento y volver a ejecutar las pruebas afectadas.
4. **Regresión:** mantener el test que documenta el caso y añadir escenarios límite relacionados.

Los ejemplos financieros se contrastan con cálculos manuales independientes. Una prueba debe verificar el resultado y los invariantes, no repetir la implementación.

## Ejecutar

Desde la raíz, con JDK 17 y Android SDK Platform 36:

- `./gradlew test`: tests unitarios de todos los módulos, incluidos tests Room/Robolectric.
- `./gradlew :app:assembleDebug`: compilación de la aplicación.
- `./gradlew connectedDebugAndroidTest`: tests instrumentados con un emulador o dispositivo conectado.
- CI debe ejecutar al menos `./gradlew test :app:assembleDebug` en cada PR.

## Áreas críticas

- ledger: compras, ventas parciales, fees, flujos, dividendos, splits, FX y redondeos;
- posiciones: coste medio, cantidades, ventas superiores a la posición y eventos compensatorios;
- persistencia: claves foráneas, índices, orden estable, atomicidad, rollback y migraciones Room;
- rentabilidad: TWR/MWR, flujos externos, moneda base, benchmark y periodos incompletos;
- datos: duplicados, huecos, timestamps, ajustes retrospectivos y obsolescencia;
- backtesting: look-ahead, survivorship, walk-forward y fills/costes;
- riesgo: límites en los bordes, datos faltantes, correlación, efectivo y kill switch;
- ejecución: idempotencia, aprobación caducada, parciales, timeouts, cancelación y reconciliación;
- permisos: aislamiento entre carteras y usuarios.

## Casos financieros de referencia

Crear fixtures sintéticos sin datos personales. Documentar input, pasos, resultados esperados y convención aplicada. Usar decimal exacto, múltiples monedas y escenarios de redondeo. Nunca usar Float/Double para dinero, precios, cantidades o resultados contables.

## Antes de integrar

- Ejecutar las pruebas nuevas y las de módulos afectados.
- Verificar cálculos con ejemplos independientes.
- Confirmar que no se han incluido secretos ni saldos personales.
- Actualizar los documentos afectados.
- Para cualquier cambio en ejecución real, revisar explícitamente el modo fail-closed y los tests del kill switch.
- No integrar si falla un check, hay una revisión pendiente o quedan comentarios de revisión sin resolver.
