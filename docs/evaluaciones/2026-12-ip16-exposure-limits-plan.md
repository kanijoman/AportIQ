# IP-16 — Límites de exposición por dimensiones

## Objetivo

Completar los controles preoperación con límites agregados por moneda de cotización y clase de activo. La exposición económica real por ingresos, costes y geografía del emisor queda como evolución posterior y no se inferirá a partir de la moneda de cotización.

## Etapas

### Etapa 1 — Exposición por moneda de cotización

- La dimensión será la moneda en la que cotiza el listing utilizado para la orden, no la moneda base de la cartera ni una estimación de la exposición económica del emisor.
- Los importes de exposición se expresarán en la moneda base de la cartera, convertidos mediante FX validado.
- El snapshot de valoración deberá aportar la exposición proyectada agregada por moneda después de incorporar la propuesta.
- El evaluador comprobará el límite de la moneda de la orden contra el patrimonio neto de la cartera.
- Ausencia de política, moneda inválida, exposición no calculable o FX ausente/obsoleto implica rechazo (fail-closed).
- Se conservará la moneda de cotización original como clave de agrupación; no se mezclarán monedas ni se convertirán claves.

### Etapa 2 — Exposición por clase de activo

- La clase debe proceder de metadatos canónicos y verificados del instrumento, nunca inferirse del ticker, nombre o proveedor de precios.
- Taxonomía inicial explícita y versionada: `aportiq-1`, con clases `EQUITY`, `FIXED_INCOME`, `COMMODITY`, `CASH`, `REAL_ESTATE`, `FUND`, `DERIVATIVE` y `CRYPTO_ASSET`; no se admite una categoría genérica para desconocidos.
- La clasificación debe conservar identificador de fuente y fecha de verificación, y no superar la antigüedad máxima de datos aplicable.
- El snapshot aportará la exposición proyectada por clase, en moneda base, después de incorporar la propuesta.
- La taxonomía será explícita y versionable. Los valores desconocidos o no clasificados no se asignarán silenciosamente a una clase genérica.
- Ausencia de clasificación, política o exposición agregada requerida implica rechazo (fail-closed).
- La migración de persistencia, si resulta necesaria, conservará los registros existentes sin inventar una clasificación histórica. El campo histórico `InstrumentEntity.assetType` es texto libre y no se tratará como clasificación canónica ni se migrará automáticamente; la conexión con un catálogo de instrumentos verificado queda como dependencia explícita.

### Etapa 3 — Exposición económica real (posterior)

- Se mantendrá separada de la moneda de cotización y de la clase de activo.
- Requerirá datos fundamentales verificables sobre distribución geográfica de ingresos/costes u otra metodología aprobada, con fuente, fecha, cobertura y calidad.
- No se habilitará un límite operativo hasta disponer de datos suficientes y una metodología reproducible.
- Datos incompletos o desactualizados no se sustituirán por la moneda de cotización.

## Reglas comunes

- Los límites globales son duros; los perfiles de cartera/estrategia solo pueden ser más restrictivos.
- Las exposiciones son posteriores a la operación propuesta y se calculan sobre el mismo instante de valoración que el resto de la cartera.
- Todas las cantidades monetarias son BigDecimal y se expresan en moneda base; las claves de dimensión conservan su moneda/clase canónica.
- Los datos deben ser coherentes temporalmente. La antigüedad de valoración incluye los datos FX necesarios.
- La evaluación sigue siendo pura: no reserva efectivo, persiste órdenes ni interactúa con brokers.
- APPROVED significa únicamente que los controles de esta capa no detectaron infracciones; no sustituye aprobación humana ni autorización de ejecución.

## Estado de implementación

- **Etapa 1 — moneda de cotización: implementada e integrada.** PR #110; CI del PR y CI de `main` en verde (run 47804433299, commit `d7d293b`).
- **Etapa 2 — clase de activo: en implementación.** Se ha fijado la taxonomía canónica `aportiq-1` y la entrada exigirá clasificación verificada con procedencia y fecha; el PR actual añade la guarda fail-closed y sus pruebas. No se considera completada hasta integrar el cambio y confirmar CI de `main`.
- **Etapa 3 — exposición económica real: posterior**, pendiente de datos fundamentales verificables y metodología reproducible.

## Secuencia TDD y evidencia

Para cada etapa:
1. Añadir pruebas que especifiquen el caso válido, exceso de límite, dato ausente, dato inválido y dimensión desconocida.
2. Confirmar que las pruebas nuevas fallan por la razón esperada (RED).
3. Implementar el modelo y el control mínimo necesario (GREEN).
4. Ejecutar el conjunto de pruebas del módulo y CI.
5. Actualizar `docs/RISK.md` y esta nota con el alcance realmente integrado, decisiones y limitaciones.
6. No integrar el PR mientras haya checks rojos o revisiones bloqueantes.

## Dependencias identificadas

El modelo de persistencia actual mantiene `InstrumentEntity.currency` y `InstrumentEntity.assetType`; el contrato de integración de proveedores distingue `Instrument.assetClass` de `Listing.tradingCurrency`. Por tanto, la moneda del instrumento no debe tratarse como moneda universal de todos sus listings. La implementación debe basarse en la moneda de cotización del listing seleccionado y en la clase canónica del instrumento. Si la capa de dominio aún no recibe esos metadatos, se ampliará el contrato de entrada antes de activar la guarda.
