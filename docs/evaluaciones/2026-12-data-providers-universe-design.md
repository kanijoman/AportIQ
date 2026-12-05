# Evaluación de proveedores, universo y modelo de datos

**Fecha de corte:** 2026-12-05  
**Ámbito:** AportIQ privado, monousuario, primera versión EOD, acciones y exposición cotizada a metales.  
**Estado:** propuesta de diseño; la selección definitiva del proveedor queda condicionada a una prueba de cobertura y calidad con instrumentos concretos.

## 1. Resumen ejecutivo

1. **Primera versión EOD.** No se justifica intradía antes de validar una estrategia que lo necesite y demostrar que su beneficio esperado supera spread, comisiones, deslizamiento, conversión FX y coste/licencia de datos.
2. **No hay un proveedor global de producción suficientemente completo y fiable en los planes gratuitos examinados.** Los niveles gratuitos son útiles para prototipos, no para respaldar señales y backtests de forma continua.
3. **Candidato principal para una prueba EOD: EOD Historical Data (EODHD), plan EOD All-World.** Precio publicado consultado: 19,99 USD/mes o 199 USD/año. Ofrece histórico EOD global, acciones/ETF/fondos/índices, splits/dividendos y FX. Su limitación crítica es la procedencia heterogénea: declara fuentes directas para EE. UU. y Cboe Europe, pero también datos de CFD y market makers. No debe darse por hecho que todo símbolo/mercado es precio de bolsa.
4. **Alternativa: Twelve Data Grow.** Publica EOD global para acciones y ETF, commodities y cobertura de más de 20 mercados desde el nivel Grow; el primer nivel publicado es 29 USD/mes. Su Basic gratuito es limitado a tres mercados, 8 créditos/minuto y 800/día. Los planes individuales permiten uso personal/interno, no redistribución pública.
5. **Alpha Vantage** queda como alternativa de desarrollo/contraste: 25 llamadas diarias gratuitas; el endpoint diario gratuito ofrece una ventana compacta de 100 observaciones, mientras que el histórico completo requiere premium. El dato US en tiempo real o con 15 minutos de retraso también es premium.
6. **FX de referencia:** ECB como fuente gratuita para valoración EOD, no para simular ni sustituir el tipo de cambio real de una ejecución.
7. **Metales:** tratar oro y plata inicialmente mediante instrumentos cotizados concretos (ETC/ETP), no como posiciones spot ficticias. La cotización de cada ETC es la serie operable; el benchmark LBMA es una referencia separada y su uso de datos requiere licencia.
8. **Diseño:** separar instrumento económico, listing/mercado, alias por proveedor, observación de mercado, acción corporativa, tipo de cambio y calendario de mercado.

## 2. Comparativa de proveedores

Los precios son los publicados en las páginas consultadas a fecha de corte y pueden cambiar. Todos los planes y términos deben revisarse antes de contratar o desplegar.

| Fuente | Nivel gratuito / disponibilidad | Cobertura y granularidad relevantes | Coste de referencia | Evaluación para AportIQ |
|---|---|---|---|---|
| **EODHD** | 20 llamadas API/día; 1 año de histórico EOD; plan declarado para uso personal | Plan EOD All-World: acciones, ETF, fondos, índices, FX y cripto; históricos EOD, splits y dividendos. La cobertura real debe validarse por MIC/símbolo. | EOD All-World: 19,99 USD/mes o 199 USD/año. EOD + intradía: 29,99 USD/mes. | **Candidato principal para PoC EOD**, por coste, amplitud EOD y acciones corporativas. Riesgo: fuentes mixtas; parte de datos globales procede de CFD/market makers. Confirmar que cada instrumento crítico procede de mercado adecuado y no de precio indicativo OTC. |
| **Twelve Data** | Basic: 8 créditos/minuto y 800/día; 3 mercados; WS de prueba | Basic incluye acciones/ETF US en tiempo real, FX y cripto. Grow añade EOD global de acciones/ETF, commodities y más de 20 mercados. Los créditos consumidos dependen del endpoint y símbolos. | Grow desde 29 USD/mes (55 créditos/minuto en la tabla consultada); niveles superiores disponibles. | **Alternativa principal** si la cobertura de listings europeos y ETCs supera la prueba. Basic no cubre por sí solo el universo global EOD deseado. Planes individuales: uso personal/interno; no redistribución a usuarios externos. |
| **Alpha Vantage** | 25 peticiones/día para la mayoría de datasets; uso ilimitado solo para proyectos open-source/educativos verificados | Acciones globales; OHLC diario raw y adjusted; semanal/mensual; intradía. En daily, el nivel gratuito ofrece compact (100 observaciones); full histórico requiere premium. US realtime y delayed 15 min son premium. | Premium según niveles publicados en la web; precio exacto a confirmar al contratar. | Útil para prototipo, comparación puntual y endpoints auxiliares. **No recomendado como única fuente gratuita de producción** para un universo amplio e histórico. |
| **LSEG Delayed Market Data** | Descargas públicas de datos retrasados, con condiciones propias | Archivos de datos pre/post-trade con 15 minutos de retraso para LSE, Turquoise y Turquoise Europe; UTC; no es una API universal de OHLC EOD ni cubre todo el universo. | Acceso web gratuito según sus condiciones; licencia necesaria para ciertos usos de redistribución/servicio de valor añadido. | Fuente oficial complementaria para validación/contraste de datos de esos venues, no proveedor principal multipaís. |
| **ECB** | Gratuito, descargas CSV/XML y API SDMX | Tipos de referencia EUR frente a divisas publicadas, normalmente días hábiles TARGET; no es un feed de FX transaccional. | Gratis | **Recomendado para valoración EOD y referencia histórica**, con timestamp y tipo de tasa explícitos. No usar como fill FX ni para costes reales de conversión. |

### 2.1 Hallazgos que afectan a la selección

- EODHD indica que sus datos EOD/delayed de EE. UU. proceden de Nasdaq Cloud API y los europeos de Cboe Europe Equities para mercados occidentales y orientales; también declara que otras series EOD/delayed proceden de CFDs y market makers. Su documentación advierte que los datos CFD/FX pueden ser indicativos y diferir del precio real de mercado. La procedencia debe quedar asociada a cada mercado/serie.
- EODHD distingue OHLC raw de `adjusted_close` ajustado por splits y dividendos. El volumen se ajusta por splits. Los valores ajustados pueden cambiar retroactivamente al incorporarse nuevas acciones corporativas; hay que volver a descargar/versionar series para backtesting reproducible.
- Twelve Data separa explícitamente el uso individual/interno del uso comercial/externo. Si AportIQ se convierte en servicio público, se necesita licencia business; no se puede asumir que una licencia personal permite mostrar datos a terceros.
- Alpha Vantage advierte de las obligaciones de licencias de bolsas para datos US realtime/delayed. Un endpoint accesible no implica permiso para cualquier uso o redistribución.
- Los datos públicos retrasados de LSEG se ofrecen “as is” y no deben interpretarse como feed garantizado ni como consolidado de todos los mercados.
- No se recomienda depender de endpoints no oficiales o scraping de páginas financieras como fuente de producción. Si se estudia una fuente adicional, se debe documentar API soportada, estabilidad y licencia.

## 3. Recomendación de proveedor y plan de validación

### Recomendación

Mantener una arquitectura multi-proveedor y realizar primero una **prueba de concepto comparativa EODHD vs Twelve Data**. EODHD es el primer candidato por precio de entrada y profundidad EOD; Twelve Data es la alternativa por cobertura declarada de EOD global y commodities. No fijar un proveedor único en el dominio ni en el esquema.

No contratar todavía un plan anual. Para el PoC, usar planes mensuales o pruebas gratuitas donde sea posible. El plan gratuito sirve para verificar autenticación, formato y flujo, pero no demuestra cobertura suficiente.

### Matriz mínima de PoC

Probar el mismo conjunto de 15–25 instrumentos en ambos proveedores, con al menos:
- acciones líquidas de EE. UU. (NYSE/Nasdaq);
- acciones de Europa continental (Xetra y Euronext);
- una muestra de LSE si entra en el universo del broker;
- ETF/ETC de oro y plata negociados en Europa;
- instrumentos cotizados en EUR, USD y GBP.

Para cada símbolo verificar:
1. resolución de símbolo y exchange/MIC sin ambigüedad;
2. OHLCV raw y moneda correctos;
3. histórico mínimo útil para la estrategia (objetivo inicial: 5 años, sujeto a disponibilidad/licencia);
4. dividendos/splits y semántica de precios ajustados;
5. hora de mercado, sesión y retraso real de publicación;
6. huecos, duplicados, correcciones y consistencia con una fuente contrastable;
7. límites de llamadas al refrescar todo el universo;
8. derechos de almacenamiento, backtesting, visualización privada y uso futuro.

**Criterio de selección:** ningún proveedor se acepta si falla en un instrumento necesario, mezcla CFD/indicativos con precios de bolsa sin señalarlos, no permite el uso requerido o no mantiene trazabilidad. Si ambos fallan, se reduce el universo o se evalúa un proveedor de pago adicional; no se degrada silenciosamente la calidad.

## 4. Metales: benchmark frente a instrumento negociable

### 4.1 Benchmark

LBMA publica referencias de oro, plata, platino y paladio en subastas de Londres. Los precios se publican con retraso hasta medianoche de Londres. La consulta de tablas históricas en el portal requiere la licencia correspondiente de IBA; el uso de datos LBMA real-time o históricos para valoración, productos o transacciones también requiere licencia.

Por tanto:
- el precio spot/LBMA puede figurar como referencia analítica separada;
- no se debe tratar como cotización negociable ni como valor de una posición;
- no se debe construir un histórico de backtesting a partir de tablas visibles en web sin comprobar derechos de uso;
- para la primera versión, priorizar el precio del instrumento cotizado que realmente podría comprarse/venderse.

### 4.2 Vías de exposición

| Vía | Qué representa | Datos y costes que hay que modelar | Alcance inicial |
|---|---|---|---|
| ETC/ETP respaldado físicamente | Valor de un título cotizado cuyo rendimiento sigue un metal, sujeto a estructura, gastos y tracking | Listing, ISIN, moneda, MIC, spread, volumen, comisión de gestión, custodia, emisor/garantías y tracking | **Candidato inicial para oro y plata**, si broker y proveedor cubren el listing. |
| ETF/ETP basado en futuros | Exposición a una cesta/estrategia de futuros; puede diferir del spot por roll yield y estructura | Serie del vehículo, calendario, vencimientos/roll, gastos y tracking | Fuera del MVP inicial salvo necesidad concreta. |
| Futuros de metales | Contrato estandarizado con vencimiento, tamaño, margen y liquidación | OHLC/volumen/open interest, calendario, vencimiento, roll, multiplicador, tick, margen y datos licenciados | Excluido inicialmente por complejidad operativa y de riesgo. |
| Acciones mineras | Capital de una empresa relacionada con extracción; no replican directamente el metal | Datos de equity, corporate actions, fundamentales y riesgo empresarial | No se consideran sustituto del metal; fuera del primer universo de metales. |
| Metal físico | Tenencia física con primas, custodia, seguro y logística | Precio de compra/venta, prima, spread, custodia y valoración independiente | Fuera del MVP de trading automatizado. |

En Europa, algunos productos comercializados informalmente como “gold ETF” son jurídicamente ETC/certificados de deuda, no fondos UCITS. Debe conservarse la estructura legal real del instrumento y no inferirla del nombre comercial.

### 4.3 Alcance propuesto

- Primera fase: oro y plata mediante uno o varios ETC/ETP europeos identificados por ISIN y listing exacto, sujetos a disponibilidad del broker y cobertura del proveedor.
- Platino y paladio: posponer hasta verificar liquidez, instrumentos y datos.
- Spot LBMA: referencia independiente, no posición.
- No soportar futuros, CFD, apalancados/inversos ni mineras en el MVP inicial.

La selección de productos concretos se hará después de decidir broker y comprobar que el instrumento es comprable para la cuenta/mercado elegidos. Esta sección define clases de activo, no recomienda comprar un producto concreto.

## 5. Universo inicial de mercados e instrumentos

### Propuesta acotada

| Dimensión | Incluido en primera fase | Fuera inicialmente |
|---|---|---|
| Acciones | Acciones ordinarias líquidas de NYSE/Nasdaq y mercados europeos seleccionados | OTC/pink sheets, microcaps ilíquidas, opciones, warrants y derivados |
| Metales | ETC/ETP cotizados de oro y plata, con ISIN y listing verificados | Spot como activo negociable, futuros, CFD, mineras, metal físico, apalancados/inversos |
| Mercados candidatos | EE. UU. (NYSE/Nasdaq); Europa continental (Xetra y Euronext); LSE solo si proveedor y broker lo justifican | “Todo el mundo” sin prueba de cobertura; mercados sin calendario o datos fiables |
| Monedas iniciales | EUR, USD, GBP | Otras divisas hasta justificar cobertura y FX |
| Frecuencia | EOD por sesión/mercado | Intradía en la primera versión |

El alcance definitivo de las bolsas europeas y de los listings concretos depende del broker elegido. BME se puede añadir si el proveedor ofrece datos verificables y el broker permite operar esos instrumentos; no se presume cobertura por estar en España.

### Identificación de instrumentos

- Usar ISIN como identificador de referencia cuando exista, sin asumir que identifica por sí solo un listing concreto.
- Usar MIC (ISO 10383) para identificar el mercado/venue de cada listing.
- Mantener símbolo local y alias de cada proveedor/broker como referencias externas, no como clave primaria.
- Una misma acción puede tener varios listings, monedas y calendarios; no fusionarlos por ticker.
- Para ETC/ETP guardar emisor, tipo legal, metal/subyacente, moneda, custodio/garantía cuando aplique, gastos y estructura.

## 6. Modelo normalizado de datos

Separar, como mínimo, las siguientes entidades lógicas:

### 6.1 Instrument

Identidad económica del activo:
- `instrument_id` interno estable;
- `asset_class` (equity, ETP, future, FX, etc.) y `instrument_type`;
- ISIN u otro identificador global, si existe;
- nombre, emisor y subyacente;
- moneda de denominación/base cuando aplique;
- estado y fechas de validez.

### 6.2 Listing

Representa dónde y cómo cotiza un instrumento:
- `listing_id`, `instrument_id`;
- MIC, bolsa/venue y símbolo local;
- moneda de negociación;
- zona horaria IANA y `market_calendar_id`;
- unidad de precio, tamaño de lote y multiplicador si aplica;
- fechas de inicio/fin de vigencia.

Una acción cotizada en Xetra y en NYSE tiene dos listings aunque el emisor sea el mismo.

### 6.3 ProviderInstrumentMapping

Vincula listing/instrumento con el proveedor:
- proveedor y código de símbolo externo;
- exchange code del proveedor;
- identificador externo;
- vigencia temporal;
- método/fecha de verificación y calidad del mapeo.

Los alias no deben inferirse solo por coincidencia de ticker.

### 6.4 MarketObservation

Cada observación conserva:
- instrumento/listing y proveedor;
- `event_time` o fecha/hora de sesión de mercado;
- `received_at` (instante de recepción/ingesta);
- intervalo y sesión;
- OHLCV y moneda/unidad;
- `price_basis`: raw, split-adjusted o total-return/dividend-adjusted;
- zona horaria original y timestamp UTC normalizado;
- estado: provisional, final, corregido o desconocido;
- calidad: válido, incompleto, stale, sospechoso, etc.;
- versión/revisión o hash del payload original cuando sea viable.

No sobrescribir silenciosamente una observación corregida: registrar revisión/procedencia y poder reconstruir qué dato se utilizó en cada backtest.

### 6.5 FXObservation

- par explícito `base_currency` / `quote_currency`;
- tasa y tipo (`reference`, `mid`, `bid`, `ask`, `execution`);
- timestamp efectivo y recepción;
- fuente y estado/calidad.

No invertir una tasa sin invertirla matemáticamente ni mezclar tasas de referencia con tasas de ejecución. La tasa ECB es una referencia informativa; para contabilizar una operación real se utiliza el cambio y coste efectivamente aplicado por el broker.

### 6.6 CorporateAction

Mantener dividendos, splits, consolidaciones y otras acciones corporativas como eventos separados, con instrumento, tipo, fechas relevantes, importe/ratio, moneda, fuente y revisión. Los precios ajustados se derivan de estas acciones y de la metodología del proveedor; no sustituyen al precio raw.

### 6.7 MarketCalendar

- MIC/mercado, zona IANA;
- sesiones regulares y, si se usan, pre/post-market;
- festivos, cierres anticipados y sesiones especiales;
- fecha de vigencia de reglas;
- fuente y versión del calendario.

No usar una hora global EOD. El cierre efectivo depende del calendario y de la fecha concreta del mercado.

## 7. Reglas de normalización y calidad

1. **Precios raw y adjusted no son intercambiables.** Raw sirve para cotización y reconstrucción económica; adjusted para análisis de rentabilidad y ciertos backtests. Ningún precio EOD equivale a un fill real: la ejecución y sus costes se registran desde el broker. El motor debe declarar qué serie consume.
2. **No aplicar dos veces corporate actions.** Si se usa precio ajustado por dividendos/splits, no volver a sumar el mismo dividendo o ajuste al cálculo de retorno.
3. **El histórico adjusted es mutable.** Guardar proveedor, momento de descarga y versión/snapshot del dataset; las correcciones y nuevas acciones pueden recalcular el pasado.
4. **No comparar precios sin moneda y unidad.** Precio, cantidad, nominal, multiplicador y moneda deben estar definidos.
5. **Deduplicación idempotente.** Clave candidata: proveedor + listing/símbolo externo + intervalo + event_time + price_basis + sesión.
6. **Huecos.** Distinguir día sin sesión, sesión sin negociación, dato no publicado y fallo de ingesta. No interpolar silenciosamente.
7. **Obsolescencia.** Comparar última observación con el calendario del mercado; un último cierre antiguo no se presenta como cotización actual.
8. **Outliers.** Marcar variaciones extremas y cruces OHLC imposibles; no borrar automáticamente movimientos reales.
9. **Correcciones.** Conservar historial de revisiones y recalcular dependencias cuando una fuente corrige datos.
10. **As-of/backtesting.** Una simulación solo puede consumir datos y acciones corporativas disponibles en el instante simulado. Evitar look-ahead y survivorship bias; incluir delistings cuando el proveedor los ofrezca.
11. **Trazabilidad.** Toda señal/valoración debe poder recuperar proveedor, símbolo, sesión, timestamp y tipo de precio utilizados.
12. **Fallo de proveedor.** No sustituir automáticamente una fuente primaria por otra sin validar mapeo, moneda, sesión y metodología. Señalar el fallback y bloquear decisiones si la calidad no es equivalente.

## 8. Frecuencia EOD e intradía

### EOD propuesto para MVP

- EOD es el cierre de la sesión de cada mercado, no una hora UTC común.
- El procesamiento se dispara cuando la sesión ha cerrado y el proveedor ha publicado el dato requerido. Cierre y disponibilidad son instantes distintos.
- Se conserva el timestamp de sesión y el de recepción/publicación; si el proveedor no informa provisional/final, el estado será desconocido, no inferido.
- Se permite valorar una cartera con último cierre disponible por listing, pero se muestra la fecha efectiva de cada precio y del FX. Una valoración consolidada a un instante común no implica que todos los componentes sean simultáneos.
- Se vuelve a procesar si el proveedor corrige datos o publica acciones corporativas tardías.
- Calendario por MIC con zona IANA, festivos, sesiones especiales y cambios de horario de verano.

### Por qué no intradía todavía

Para una estrategia de operaciones frecuentes y objetivos pequeños, el spread, las comisiones, el deslizamiento, el FX, la latencia, los límites del proveedor y las condiciones del broker pueden consumir el beneficio bruto. Un feed delayed de 15 minutos no es apto para tomar decisiones de ejecución intradía que dependan del precio actual.

### Condiciones objetivas para reconsiderarlo

Reabrir la decisión solo si se cumplen todas:
1. una estrategia concreta demuestra en backtest fuera de muestra que su horizonte requiere frecuencia inferior a diaria;
2. backtest y paper trading incluyen spread, comisión, slippage, FX, latencia y fills parciales;
3. proveedor y broker ofrecen datos/ejecución compatibles con la latencia requerida y licencia adecuada;
4. la rentabilidad neta y el riesgo superan de forma robusta el baseline EOD;
5. hay monitorización de retrasos, huecos, mercado abierto/cerrado, órdenes duplicadas y desconexiones;
6. se aprueba un presupuesto de datos y operación que no elimine la ventaja esperada.

## 9. FX para valoración y ejecución

ECB publica tipos de referencia EUR normalmente alrededor de las 16:00 CET en días hábiles TARGET; son informativos y su uso para transacciones está desaconsejado. Se propone:
- usar ECB como referencia EOD para reporting y conversión histórica consistente cuando exista la divisa;
- registrar fecha de tasa y momento de publicación, y no asumir disponibilidad a las 16:00 exactas;
- para monedas no cubiertas o valoración a otro instante, usar una fuente FX explícita con su propia frescura;
- para compras/ventas reales, usar el FX/coste del broker o del fill; nunca el ECB como sustituto.

## 10. Decisiones propuestas y pendientes

| ID | Decisión propuesta | Estado |
|---|---|---|
| DATA-01 | EOD en primera versión; intradía condicionado a evidencia y costes | Propuesta recomendada |
| DATA-02 | EODHD EOD All-World como primer candidato PoC; Twelve Data Grow como alternativa | Pendiente de PoC con símbolos reales |
| DATA-03 | ECB para FX de referencia EOD, no para ejecución | Recomendado |
| DATA-04 | Acciones ordinarias + ETC/ETP de oro/plata; mercados US y Europa seleccionada | Alcance inicial propuesto, condicionado a broker |
| DATA-05 | Modelo separado de Instrument, Listing, Mapping, Observation, FX, CorporateAction y Calendar | Diseño recomendado |
| DATA-06 | No usar spot LBMA como activo negociable; licencia antes de reutilizar series históricas | Restricción de diseño |

## 11. Fuentes consultadas

Consulta realizada el 2026-12-05. Las páginas de planes son dinámicas; comprobarlas de nuevo antes de contratar.

- Alpha Vantage, [API Documentation](https://www.alphavantage.co/documentation/) — cobertura, granularidad, raw/adjusted, compact/full y realtime/delayed.
- Alpha Vantage, [Support / API limits](https://www.alphavantage.co/support/) — 25 peticiones gratuitas por día y restricciones de datos US realtime/delayed.
- EODHD, [Plans and pricing](https://eodhd.com/pricing/) y [Free plan details](https://eodhd.com/help/plans) — límites y planes EOD.
- EODHD, [Data sources and partners](https://eodhd.com/financial-apis/our-data-sources-and-data-partners) — fuentes directas y fuentes CFD/market makers.
- EODHD, [Data methodology](https://eodhd.com/help/methodology) y [EOD API](https://eodhd.com/financial-apis/api-for-historical-data-and-volumes) — raw/adjusted, volumen, revisiones y símbolos.
- Twelve Data, [Individual pricing](https://twelvedata.com/pricing) y [Business pricing](https://twelvedata.com/pricing-business) — créditos, mercados, EOD global y licencias.
- LSEG, [Delayed Market Data](https://dmd.lseg.com/) — datos de venues con retraso de 15 minutos y términos.
- ECB, [Euro foreign exchange reference rates](https://www.ecb.europa.eu/stats/policy_and_exchange_rates/euro_reference_exchange_rates/html/index.es.html) y [SDMX API](https://data.ecb.europa.eu/help/api/data) — referencias FX y acceso programático.
- LBMA, [About Daily Auction Prices](https://www.lbma.org.uk/prices-and-data/about-lbma-dauly-auction-prices) y [LBMA Precious Metal Prices](https://www.lbma.org.uk/prices-and-data/lbma-precious-metal-prices) — benchmarks, publicación y licencias.
- Invesco, [Physical Gold ETC brochure](https://www.invesco.com/content/dam/invesco/emea/en/pdf/Invesco-physical-gold-etc-brochure-en.pdf) — ejemplo de estructura de ETC respaldado físicamente; no es recomendación de producto.
- Investor.gov, [Exchange-Traded Products](https://www.investor.gov/introduction-investing/investing-basics/glossary/exchange-traded-products) — distinción general entre ETF, commodity trusts y ETN.

**Limitación de la evaluación:** no se han realizado llamadas autenticadas con claves de AportIQ ni contrastes de series reales de 15–25 instrumentos. La recomendación de proveedor es una shortlist para PoC, no una certificación de cobertura ni calidad.
