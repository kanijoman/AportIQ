# Fuentes de datos

## Objetivo

Seleccionar fuentes con cobertura adecuada, calidad, coste y condiciones de uso compatibles con una herramienta privada. La gratuidad por sí sola no es criterio suficiente.

## Tipos de datos

- precios e históricos OHLCV;
- cotizaciones y, si existe, bid/ask y profundidad;
- FX;
- calendarios, horarios y festivos;
- instrumentos, identificadores y datos de mercado;
- acciones corporativas y distribuciones;
- referencias de metales y datos de los instrumentos cotizados usados para exponerse a ellos.

## Evaluación de proveedores

Para cada proveedor registrar: mercados y activos, granularidad, profundidad histórica, retraso, límites de API, disponibilidad, estabilidad, ajustes, zona horaria, identificadores, términos/licencia, atribución, límites de almacenamiento/redistribución, plan gratuito real y coste al escalar.

Separar explícitamente fuentes oficiales, gratuitas con retraso, planes de prueba y servicios de pago. Verificar los términos y la documentación del proveedor antes de integrar.

## Calidad y procedencia

Cada observación conservará proveedor, símbolo externo, instrumento canónico, hora de mercado, hora de ingesta, moneda, unidad, tipo de precio (ajustado/no ajustado), sesión y estado de calidad. Detectar huecos, duplicados, outliers, datos obsoletos y correcciones retrospectivas.

## Metales

No confundir spot de oro/plata con ETF, ETC, futuros, acciones mineras u otros vehículos. Cada instrumento tiene horarios, divisa, estructura, riesgo de emisor/contraparte, costes y tracking distintos; documentarlos por separado.

## Uso de datos en backtesting

Versionar snapshots/datasets usados en cada experimento y conservar los ajustes por corporate actions. No mezclar series con metodologías incompatibles ni usar datos publicados después del instante simulado.
