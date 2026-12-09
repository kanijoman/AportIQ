# Historia de ARCHITECTURE.md (archivo)

Historia archivada: partes de `docs/ARCHITECTURE.md` y `docs/FOUNDATION.md` hasta el 09/12/2026 que ya no describen el estado actual; el estado vigente está en [ARCHITECTURE.md](../ARCHITECTURE.md). `FOUNDATION.md` se fusionó en ARCHITECTURE y se eliminó.

## Stack antes de decidir Android local-first

Antes de construir Foundation, la arquitectura no tenía stack decidido y contemplaba una instancia desplegable en local o en remoto. Candidatos evaluados entonces:

| Capa | Candidatos | Criterios |
|---|---|---|
| Motor cuantitativo | Python | ecosistema científico, pruebas, rendimiento suficiente |
| Persistencia transaccional | PostgreSQL / Supabase | integridad, transacciones, RLS, coste y simplicidad operativa |
| Históricos | PostgreSQL, ficheros Parquet u object storage | volumen, consultas, coste y reproducibilidad |
| Frontend | React + TypeScript u opción equivalente | velocidad de desarrollo y experiencia de revisión |
| Ejecución programada | procesos/jobs gestionados | fiabilidad, idempotencia, observabilidad y coste |
| Broker | API oficial o flujo supervisado | mercados, costes, sandbox, términos y seguridad |

Se decidió una app Android local-first en Kotlin con Room y WorkManager (#31); Supabase/PostgreSQL, Python como motor y un frontend web quedaron descartados para la primera versión. El arnés Python de la PoC de proveedores (`tools/data-provider-poc/`) es el único resto de Python.

## Evolución de Foundation

- Foundation (#31) empezó con `aportiq.db` en v1: carteras, cuentas, instrumentos y ledger sin atribución por cuenta.
- v2 añadió la atribución por cuenta (`brokerAccountId`, `accountAttribution`, `transferId`, `reversesTransferId`) recreando `ledger_events`; las filas previas quedaron como `LEGACY_UNATTRIBUTED`. Decisiones de entonces: `docs/decisions/2026-12-broker-account-ledger-attribution.md` y `docs/decisions/2026-12-room-account-attribution-v2.md`.
- Las versiones 3–9 añadieron listings y mappings, clasificaciones, snapshots, paper, auditoría y backtesting (lista en ARCHITECTURE).
- FOUNDATION.md afirmaba entonces que la base estaba en v2, que la persistencia de precios de mercado y el fallback FX estaban pendientes y que el nightly esperaba a #48; solo lo último sigue siendo cierto.
