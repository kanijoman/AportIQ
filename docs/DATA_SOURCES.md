# Fuentes de datos

## Objetivo

Seleccionar fuentes con cobertura adecuada, calidad, coste y condiciones de uso compatibles con una herramienta privada. La gratuidad por sí sola no es criterio suficiente. AportIQ debe conservar independencia respecto al proveedor y poder contrastar o sustituir fuentes.

La evaluación detallada, comparativa, fuentes y decisiones propuestas están en [Evaluación de proveedores, universo y modelo de datos](evaluaciones/2026-12-data-providers-universe-design.md).

## Tipos de datos

- Precios e históricos OHLCV, distinguiendo raw y adjusted.
- Cotizaciones y, si existe, bid/ask y profundidad.
- FX de referencia y FX efectivo de ejecución.
- Calendarios, horarios, festivos y sesiones especiales por mercado.
- Instrumentos, listings, identificadores y datos de mercado.
- Acciones corporativas y distribuciones.
- Benchmarks de metales y datos de los instrumentos cotizados usados para exponerse a ellos.

## Shortlist inicial (2026-12-05)

| Fuente | Uso propuesto | Límites / cautelas |
|---|---|---|
| EOD Historical Data (EODHD) | Primer candidato PoC EOD global | Gratis: 20 llamadas/día y 1 año. EOD All-World publicado a 19,99 USD/mes. Procedencia heterogénea: fuentes directas para algunos mercados y CFD/market makers para otras series; validar cada listing. |
| Twelve Data | Alternativa PoC | Basic: 8 créditos/minuto, 800/día y tres mercados. Grow desde 29 USD/mes incorpora EOD global de acciones/ETF y commodities. Planes individuales para uso personal/interno, no redistribución pública. |
| Alpha Vantage | Prototipo y contraste puntual | 25 llamadas/día; daily gratuito compacto de 100 observaciones; histórico full y datos US realtime/delayed son premium. |
| LSEG Delayed Market Data | Contraste para LSE/Turquoise | Datos de venue con 15 minutos de retraso; archivos específicos, no feed universal; términos y ausencia de garantía de exactitud. |
| ECB | FX de referencia EOD | Gratuito y programático; publicación normalmente alrededor de 16:00 CET en días TARGET. Solo informativo, no sustituye al FX de ejecución. |

No se considera que un plan gratuito sea automáticamente adecuado para producción. La shortlist no constituye una selección definitiva: EODHD y Twelve Data deben superar una prueba comparativa con los listings que finalmente permita el broker. No contratar plan anual antes de completar la prueba.

## Evaluación de proveedores

Para cada proveedor registrar: mercados y activos, granularidad, profundidad histórica, retraso, límites de API, disponibilidad, estabilidad, ajustes, zona horaria, identificadores, términos/licencia, atribución, límites de almacenamiento/redistribución, plan gratuito real y coste al escalar.

Separar explícitamente fuentes oficiales, gratuitas con retraso, planes de prueba y servicios de pago. Verificar los términos y la documentación del proveedor antes de integrar. No depender de scraping o endpoints no oficiales como fuente de producción.

## PoC obligatoria antes de elegir

Comparar EODHD y Twelve Data sobre el mismo conjunto de 15–25 instrumentos: acciones US, acciones Xetra/Euronext, LSE si procede, ETC de oro/plata y monedas EUR/USD/GBP.

Validar:
- resolución exacta de símbolo, listing y MIC;
- OHLCV raw, moneda, unidad y timestamps;
- al menos cinco años de histórico útil, sujeto a disponibilidad y licencia;
- dividendos, splits y semántica de precios ajustados;
- hora de sesión y disponibilidad real del dato;
- huecos, duplicados, correcciones y comparación independiente;
- límites al refrescar el universo completo;
- derechos de almacenamiento, backtesting y uso privado.

No aceptar una fuente que mezcle CFD/indicativos con precios de bolsa sin señalarlos, falle en un instrumento necesario o no permita el uso requerido. Si ambas fallan, reducir universo o evaluar otro proveedor; nunca degradar calidad silenciosamente.

## Calidad y procedencia

Cada observación conservará proveedor, símbolo externo, instrumento/listing canónico, hora de mercado, hora de ingesta, moneda, unidad, tipo de precio (raw/split-adjusted/total-return-adjusted), sesión y estado de calidad. Distinguir hora de cierre de hora de publicación/recepción. Detectar huecos, duplicados, outliers, datos obsoletos y correcciones retrospectivas.

Mantener las acciones corporativas como eventos separados. Los históricos ajustados pueden cambiar retroactivamente; versionar snapshots usados en cada backtest y registrar el instante de descarga.

## FX

Usar ECB como referencia EOD para reporting y conversión histórica consistente cuando exista la divisa. Registrar tipo de tasa y fecha/hora de publicación. Para una operación real, usar el cambio y coste efectivamente aplicado por el broker; ECB no es un tipo de ejecución. AportIQ conserva observaciones normalizadas con proveedor, tipo (`REFERENCE`, `MID`, `BID`, `ASK`, `EXECUTION`), hora de mercado y hora de recepción; las consultas históricas no usan datos recibidos después del instante valorado. `EcbFxProvider` ya consulta la API SDMX oficial del ECB para tasas diarias de referencia frente al EUR y `EcbFxSync` persiste las observaciones en la base FX aislada. El adaptador consulta la versión actualmente publicada y registra el momento real de descarga. Las revisiones se conservan únicamente desde que AportIQ observa cada nueva versión en sincronizaciones sucesivas; no se reconstruye el historial de revisiones anterior a la primera descarga. ECB no proporciona tipo de ejecución. La política de fallback y la planificación periódica de sincronización siguen pendientes.

## Metales

No confundir spot de oro/plata con ETF, ETC, futuros, acciones mineras u otros vehículos. Para la primera fase se propone estudiar ETC/ETP cotizados de oro y plata, identificados por ISIN y listing, sujetos a disponibilidad del broker y cobertura del proveedor. Platino/paladio, futuros, CFD, mineras y metal físico quedan fuera del primer universo.

LBMA es benchmark, no instrumento negociable. El acceso a históricos y el uso de datos LBMA para valoración/productos requiere revisar la licencia IBA. No construir históricos reutilizables a partir de tablas visibles en web sin comprobar derechos.

## Uso de datos en backtesting

Versionar snapshots/datasets usados en cada experimento y conservar los ajustes por corporate actions. Raw y adjusted no son intercambiables ni deben ajustarse dos veces. No mezclar series con metodologías incompatibles ni usar datos publicados después del instante simulado. Incluir correcciones, delistings disponibles y controles contra look-ahead/survivorship bias.
