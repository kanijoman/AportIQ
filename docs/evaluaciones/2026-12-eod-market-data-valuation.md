# Precios EOD y valoración de cartera

**Fecha:** 8 de diciembre de 2026  
**PR:** #168  
**Proveedor inicial:** EODHD

## Flujo operativo de la aplicación

1. El usuario guarda el token EODHD desde la pantalla de cartera. Se cifra con AES-GCM y una clave no exportable de Android Keystore; SharedPreferences conserva IV y ciphertext, nunca el token en claro.
2. El usuario selecciona un listing y registra explícitamente el símbolo y exchange exactos de EODHD. La confirmación del usuario queda como procedencia del mapping verificado. No se infiere un símbolo a partir del ticker local.
3. El usuario puede registrar un cierre extraordinario, cierre anticipado o suspensión para exchange/fecha, incluyendo el boletín HTTPS oficial del operador y, opcionalmente, el decreto gubernamental.
4. La acción manual «Sincronizar cierres EOD» y el worker periódico consultan el rango reciente (30 días) para mappings EODHD vigentes y verificados, validan las observaciones y las persisten en Room. Los replays de un cierre RAW sin cambios son idempotentes; un precio revisado para la misma sesión se conserva como nueva revisión.
5. La cartera muestra efectivo y valor de posiciones por divisa, usando únicamente observaciones RAW, listing-aware y recientes (máximo siete días).

## Reglas de valoración

- Cada posición requiere coincidencia exacta de instrumento, listing y moneda de negociación.
- Se multiplica la cantidad del ledger por el último precio RAW admisible.
- No se usan precios split-adjusted ni total-return-adjusted para valorar unidades reales del ledger.
- Se excluyen observaciones futuras, aún no recibidas o más antiguas que siete días.
- Si falta un precio o el movimiento histórico no tiene listing, la posición aparece como no valorada; no se sustituye por coste medio.
- Los subtotales se presentan por moneda. **No se suman monedas diferentes ni se convierte a la divisa base**, porque este flujo no incorpora todavía una selección FX de valoración.
- La valoración es una instantánea informativa; no envía órdenes ni ejecuta operaciones.

## Excepciones extraordinarias

El registro de excepciones es manual y append-only. El boletín del operador del mercado es la fuente operativa; el decreto es evidencia complementaria. Los overrides prevalecen sobre el calendario EODHD. Cierre total y suspensión sin cierre final confirmado excluyen la barra. Una hora de cierre anticipado se interpreta en la zona horaria IANA del listing.

No existe detección automática de decretos, lectura de boletines ni feed de incidencias extraordinarias. Si el usuario no registra la excepción, la aplicación no puede deducir con certeza que un cierre extraordinario ha ocurrido.

## Límites

- El usuario debe verificar manualmente símbolo y exchange del proveedor antes de confirmar el mapping.
- La sincronización automática WorkManager utiliza una ventana solapada de 30 días; no representa un backfill histórico completo.
- No hay conversión FX, rentabilidad TWR/MWR, benchmark ni valoración consolidada multi-divisa en esta primera pantalla.
- La antigüedad máxima de precio de siete días es una política conservadora inicial; puede marcar como no valorada una posición durante cierres prolongados o festivos extensos.
- El CI usa transporte simulado. No acredita conectividad real, disponibilidad de símbolos, cobertura de mercados, licencia de redistribución, plan comercial ni exactitud de datos del proveedor.
- La aplicación mantiene la sincronización manual y programa además una sincronización diaria flexible mediante WorkManager cuando hay conectividad. WorkManager no garantiza ejecución a una hora exacta.

## Trazabilidad de pruebas

- Adaptador EODHD y sync listing-aware: ciclo RED/GREEN inicial documentado en PR #168.
- Credenciales, migración Room y excepciones de sesión: tests y CI fast; el ajuste de Java/Robolectric y el test de migración se registran como incidencias de infraestructura/configuración de test, no como fallos de comportamiento de producción.
- La calculadora de valoración se añadió con tests de dominio antes de cerrar el código, pero no se ejecutó ni confirmó el RED antes de implementar. Se registra como desviación test-after/parcial, no como TDD estricto.
- La conexión de Android ViewModel/Compose se valida por compilación y CI fast; Compose UI Testing continúa en cuarentena. No se afirma que la interacción visual se haya probado automáticamente.
