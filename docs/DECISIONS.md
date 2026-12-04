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

## Cuestiones abiertas

- Frecuencia inicial: EOD o intradía (EOD es el candidato inicial).
- Broker y mercados soportados.
- Fuentes gratuitas de históricos y cotizaciones, incluyendo restricciones/licencias.
- Stack y persistencia (Python, PostgreSQL/Supabase y almacenamiento histórico son candidatos).
- Método de cálculo de coste medio y tratamiento fiscal según jurisdicción.
- Reglas de estrategia: la caída frente al coste medio es una hipótesis de señal, no una justificación suficiente para comprar.
- Perfiles de riesgo y límites cuantitativos.
- Benchmarks por clase de activo, geografía, divisa y estrategia.

## Cómo registrar una nueva decisión

Añadir fecha, contexto, decisión, alternativas descartadas, riesgos, impacto documental y condiciones de revisión. Si la evidencia cambia, reabrir la decisión en lugar de mantener una convención obsoleta.
