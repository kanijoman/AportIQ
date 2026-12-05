# Decisiones y cuestiones abiertas

Registrar aquí las decisiones que condicionan el diseño. Cada entrada debe incluir fecha, decisión, motivo, alternativas consideradas y consecuencias. No convertir hipótesis en decisiones confirmadas.

## Decisiones confirmadas

- **Nombre del proyecto:** AportIQ.
- **Uso previsto:** herramienta privada, inicialmente personal y potencialmente para un grupo reducido; no se plantea inicialmente como producto comercial.
- **Universo a estudiar:** acciones y metales. La vía de exposición a metales deberá concretarse por instrumento negociable.
- **Instancia monousuario con múltiples carteras (04/12/2026, Issue #1):** cada instancia de AportIQ corresponde a un único propietario, que gestiona sus propias cuentas y activos. Dentro de la instancia puede mantener varias carteras independientes. No se implementan usuarios adicionales, invitaciones, compartición ni roles/permisos multiusuario en el MVP. Si la instancia es accesible por red, el acceso a la instancia y sus secretos debe protegerse según su modo de despliegue. Una eventual evolución multiusuario se reconsiderará cuando exista una necesidad real.
- **Aprobación:** toda operación real requiere aprobación humana explícita en la primera etapa.
- **Despliegue progresivo:** investigación → paper trading → real supervisado → posible autonomía limitada, sujeta a decisión posterior.
- **Informes:** comparación de rentabilidad de cartera frente a benchmarks pertinentes es una funcionalidad central.

## Propuestas derivadas de la evaluación de datos (05/12/2026)

Estas propuestas se documentan para revisión y no fijan todavía proveedor, contrato ni listings concretos. El análisis y sus fuentes están en [Evaluación de proveedores, universo y modelo de datos](evaluaciones/2026-12-data-providers-universe-design.md).

| ID | Propuesta | Motivo / condición |
|---|---|---|
| DATA-01 | Adoptar EOD por mercado como frecuencia inicial; no usar una hora global. | Menor complejidad y coste; intradía solo si una estrategia validada lo exige y mantiene ventaja neta tras costes y latencia. |
| DATA-02 | Comparar EODHD EOD All-World como primer candidato PoC con Twelve Data Grow como alternativa. | Planes gratuitos insuficientes para el universo global; verificar listings, procedencia, ajustes, licencia y límites antes de elegir. |
| DATA-03 | Usar ECB como referencia diaria de FX para reporting EOD cuando exista cobertura. | Publicación informativa diaria; no sustituye al cambio ni a los costes reales del broker. |
| DATA-04 | Limitar el primer universo a acciones líquidas US/Europa seleccionada y ETC/ETP cotizados de oro/plata. | Evitar “todo el mundo” sin datos y broker confirmados; posponer futuros, CFD, mineras, spot como posición y otros metales. |
| DATA-05 | Separar Instrument, Listing, ProviderMapping, MarketObservation, FXObservation, CorporateAction y MarketCalendar. | Evitar colisiones de ticker, mezclar moneda/sesión/precio adjusted y perder procedencia/frescura. |
| DATA-06 | Tratar LBMA como benchmark con licencia, no como activo negociable. | Las tablas históricas y el uso de benchmark requieren revisar licencia IBA. |

## Propuesta de diseño de ledger por cuenta (05/12/2026, Issue #51)

Propuesta pendiente de validación e implementación; detalle en [Diseño de atribución del ledger a cuentas de broker](decisions/2026-12-broker-account-ledger-attribution.md).

- BUY/SELL nuevos requieren una cuenta vinculada a la cartera.
- DEPOSIT/WITHDRAWAL pueden atribuirse a una cuenta o quedar explícitamente a nivel de cartera. Los eventos históricos se marcan LEGACY_UNATTRIBUTED durante la migración; no se infiere su cuenta.
- Las transferencias entre cuentas se registran como dos patas atómicas (salida/entrada), con importe y moneda iguales, mismo portfolio y cuentas distintas. El efecto consolidado es cero; cada cuenta refleja su movimiento.
- Se conserva la relación cartera-cuenta actual; cada evento valida la asociación exacta.
- La implementación exige migración Room v1 → v2, proyecciones por cuenta y cartera y pruebas de atomicidad/conciliación.

## Cuestiones abiertas

- Broker y listings exactos que puede negociar la cuenta.
- Resultado de la PoC autenticada EODHD vs Twelve Data sobre 15–25 instrumentos reales; ningún proveedor queda seleccionado todavía.
- Confirmación de cobertura de BME y LSE en función del broker y de la calidad/licencia de los datos.
- Identificación de ETC/ETP concretos por ISIN y listing, tras verificar estructura, gastos, spread, proveedor y broker.
- Contrato definitivo del calendario de mercado y estrategia de actualización de festivos/sesiones especiales.
- Stack y persistencia (Python, PostgreSQL/Supabase y almacenamiento histórico son candidatos).
- Método de cálculo de coste medio y tratamiento fiscal según jurisdicción.
- Reglas de estrategia: la caída frente al coste medio es una hipótesis de señal, no una justificación suficiente para comprar.
- Perfiles de riesgo y límites cuantitativos.
- Benchmarks por clase de activo, geografía, divisa y estrategia.

## Cómo registrar una nueva decisión

Añadir fecha, contexto, decisión, alternativas descartadas, riesgos, impacto documental y condiciones de revisión. Si la evidencia cambia, reabrir la decisión en lugar de mantener una convención obsoleta.
