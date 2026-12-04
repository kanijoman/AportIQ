# Gestión del riesgo y guardas

## Principio

Los controles de riesgo son una capa independiente y obligatoria. Ninguna estrategia puede reducir, omitir o reconfigurar sus límites durante la generación de una señal. Ante fallo o información insuficiente, el comportamiento es fail-closed.

## Controles a diseñar

- exposición máxima por orden, instrumento, clase de activo, sector, divisa y cartera;
- concentración, correlación y exposición agregada entre carteras cuando corresponda;
- efectivo disponible, margen y reserva de seguridad;
- liquidez, volumen, spread y tipo de instrumento;
- frescura y calidad de precios, FX y calendario de mercado;
- precio límite/desviación máxima respecto al mercado;
- tamaño y frecuencia de órdenes, rotación y órdenes duplicadas;
- pérdida diaria/periódica, drawdown y límites de pérdida;
- restricciones por mercado, sesión, horario y estado del broker.

## Aprobación humana

En la primera etapa, toda orden real debe ser aprobada explícitamente por un usuario autorizado. La aprobación incluye una instantánea de instrumento, lado, cantidad, tipo, precio/límite, vigencia, costes estimados e impacto en cartera. Si cambia un dato material, la aprobación caduca.

## Kill switch e incidentes

Debe existir interruptor global y por cartera para impedir nuevas órdenes. Una discrepancia de conciliación, datos obsoletos, errores repetidos, comportamiento anómalo o pérdida de conectividad suspende la operativa. La recuperación exige revisión, motivo registrado y acción explícita.

## Perfiles

Los perfiles de riesgo se expresan mediante parámetros cuantitativos, rangos permitidos y límites duros. Un objetivo de beneficio nunca justifica sobrepasar exposición o pérdida máxima.
