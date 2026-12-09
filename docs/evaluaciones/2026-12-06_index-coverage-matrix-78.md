# IP-52 (#78) — Matriz de cobertura de índices y vehículos cotizados

**Fecha de corte:** 2026-12-06  
**Estado:** evaluación documental inicial; no equivale a PoC autenticada.

## 1. Conclusión ejecutiva

- **EODHD:** existe evidencia pública de un catálogo específico de índices (exchange virtual INDX), de series EOD para índices y de componentes actuales. Están identificados públicamente GSPC.INDX (S&P 500), IXIC.INDX (Nasdaq Composite) y N225.INDX (Nikkei 225). NDX.INDX (Nasdaq-100) aparece en una tabla secundaria, no en la evidencia primaria consultada: candidato pendiente de confirmación. El identificador de IBEX 35 no queda resuelto: pendiente de consulta autenticada a /exchange-symbol-list/INDX.
- **Twelve Data:** su página pública anuncia cobertura global y cita Nikkei 225 (N225), pero la misma página incluye el mensaje «Indices coming soon». La disponibilidad de las series de índice en la API estándar no queda inequívocamente resuelta. Los cinco índices quedan no verificados para uso API hasta confirmación escrita o respuesta autenticada de búsqueda y time_series en el plan correspondiente.
- **ETF/ETP:** se identifican candidatos representativos por ISIN. Su existencia no prueba cobertura de datos por los proveedores ni disponibilidad en el futuro broker. Debe validarse cada listing por separado.
- No se ha usado una clave API de AportIQ, no se han descargado series reales y no se han medido histórico, huecos, retrasos ni licencias específicas por símbolo. No declarar ningún índice validado de extremo a extremo.

## 2. Matriz de series de índice

| Índice | EODHD — símbolo candidato | Evidencia EODHD | Twelve Data — API | PR/TR/NR | Resultado |
|---|---|---|---|---|---|
| IBEX 35 | Pendiente; no asumir IBEX.INDX ni IBEX35.INDX | No se obtuvo la fila del índice concreto | No verificado; página con «Indices coming soon» | No verificado | Pendiente / no certificado |
| S&P 500 | GSPC.INDX | Documentación oficial usa expresamente este ticker para el índice y sus componentes | No verificado para API estándar | No se demuestra separación PR/TR/NR | Candidato EODHD documentado |
| Nasdaq Composite | IXIC.INDX | EODHD Academy identifica expresamente este símbolo | No verificado para API estándar | No verificado | Candidato EODHD documentado |
| Nasdaq-100 | NDX.INDX (candidato) | Referencia secundaria; falta confirmación primaria y fila de catálogo autenticado | No verificado para API estándar | No verificado | Pendiente |
| Nikkei 225 | N225.INDX (candidato) | Referencia secundaria; confirmar con catálogo autenticado | Página comercial cita N225, pero disponibilidad API estándar ambigua | No verificado | Candidato pendiente de validación |

### 2.1 Particularidades EODHD

- Los índices usan el exchange virtual INDX; no debe suponerse que aparecerá en /exchanges-list. EODHD documenta /exchange-symbol-list/INDX como método de enumeración.
- El endpoint EOD devuelve OHLC, adjusted close y volumen para índices y otros instrumentos. El volumen de un índice no debe interpretarse como volumen negociado de un activo.
- Fundamentals devuelve componentes actuales para índices cubiertos. La documentación indica que la pertenencia histórica y los snapshots point-in-time están incluidos en Fundamentals estándar para S&P 500 solamente; para otros índices se limita a componentes actuales, salvo producto específico.
- La cobertura del índice como serie, la cobertura de componentes y la historia de composición son tres capacidades distintas.
- EODHD declara fuentes directas de Nasdaq Cloud API para datos EOD/delayed de EE. UU. y Cboe Europe para Europa, pero también datos EOD/delayed procedentes de CFDs y market makers. No se ha demostrado la procedencia concreta de cada índice de esta matriz; solicitarla antes de usarla como benchmark de producción.

### 2.2 Particularidades Twelve Data

- La página Global Indices APIs anuncia 5.000+ índices y lista Nikkei 225 (N225), entre otros.
- La misma página conserva el texto «Indices coming soon». La señal comercial no basta para concluir que time_series de la API pública estándar devuelve series de índices en el plan contratado.
- La documentación general de referencia para símbolos se centra en acciones, FX, cripto y ETFs; no se encontró evidencia primaria inequívoca que resuelva la contradicción para los cinco símbolos objetivo.
- Requisito de cierre: confirmación de Twelve Data sobre endpoint, símbolos exactos, plan/add-on, granularidad EOD, historial, fuente, variantes de retorno y licencia; después, prueba autenticada de búsqueda y descarga.

## 3. Vehículos cotizados representativos

Son ejemplos, no recomendaciones de inversión ni confirmación de cobertura de datos o disponibilidad en un broker. La clase legal y el índice exacto deben conservarse: un ETF puede seguir una variante Net Return y no la versión Price Return.

| Referencia | Vehículo candidato | ISIN | Listing / ticker conocido | MIC / divisa | Estado |
|---|---|---|---|---|---|
| IBEX 35 | Amundi IBEX 35 UCITS ETF Acc | FR0010655746 | Madrid AMIBX; Xetra AMES; París CS1 (ficha Amundi) | EUR en Madrid/Xetra; MIC pendiente | Identificado; validar listing y cobertura |
| S&P 500 | Vanguard S&P 500 UCITS ETF (USD) Acc | IE00BFMXXD54 | VUAA; Borsa Italiana y Deutsche Börse entre mercados Vanguard | Borsa Italiana MIC ETFP; divisa según listing | Identificado; validar listing |
| Nasdaq Composite | Fidelity Nasdaq Composite Index ETF | Sin ISIN europeo confirmado; CUSIP 315912808 | ONEQ, Nasdaq (EE. UU.) | MIC y moneda por verificar | Candidato US; no se identificó UCITS equivalente |
| Nasdaq-100 | iShares NASDAQ 100 UCITS ETF | IE00B53SZB19 | CSNDX / SXRV según listing | MIC/divisa por listing pendientes | Identificado; validar listing |
| Nikkei 225 | iShares Nikkei 225 UCITS ETF (Acc) | IE00B52MJD48 | SXRZ en Xetra según fuente consultada | MIC y divisa pendientes de fuente primaria | Identificado; validar listing |

### 3.1 Diferencia entre benchmark y vehículo

- Amundi IBEX 35 UCITS ETF Acc declara como referencia IBEX 35 Net Return.
- Vanguard identifica para VUAA el benchmark S&P 500 Net Total Return en la ficha de Borsa Italiana consultada.
- Fidelity ONEQ declara como objetivo replicar el rendimiento de precio y rendimiento del Nasdaq Composite; es un ETF estadounidense, no UCITS europeo.
- iShares Nasdaq 100 UCITS ETF declara NASDAQ 100 Index como benchmark.
- iShares Nikkei 225 UCITS ETF declara Nikkei 225 Net Index en JPY.
- La comparación de cartera debe seleccionar explícitamente benchmark PR/TR/NR, moneda, fechas y política de dividendos. La serie de un ETF incluye además gastos, tracking difference y posibles efectos de divisa.

## 4. Componentes de los índices

| Índice | EODHD Fundamentals | Twelve Data | Condición |
|---|---|---|---|
| IBEX 35 | No comprobado para ticker concreto | No comprobado | No inferir cobertura por tener acciones españolas |
| S&P 500 | Componentes actuales e históricos disponibles según documentación EODHD | No comprobado | Usar composición point-in-time para backtests |
| Nasdaq Composite | Componentes actuales potencialmente disponibles si índice cubierto; verificar ticker | No comprobado | No asumir pertenencia histórica |
| Nasdaq-100 | Componentes actuales potencialmente disponibles si índice cubierto; verificar ticker | No comprobado | No asumir pertenencia histórica |
| Nikkei 225 | Componentes actuales potencialmente disponibles si índice cubierto; verificar ticker | No comprobado | No asumir pertenencia histórica |

EODHD documenta el histórico de pertenencia para S&P 500 y limita los demás índices a composición actual en Fundamentals estándar, salvo producto adicional. No usar la composición actual para reconstruir retrospectivamente un índice.

## 5. Evidencia y acciones para cerrar la PoC

| Comprobación | EODHD | Twelve Data |
|---|---|---|
| Símbolo exacto | Consultar /exchange-symbol-list/INDX; confirmar los cinco símbolos | Confirmar soporte de índices en API estándar y resolver contradicción de la página |
| OHLC EOD / fechas | Descargar muestra autenticada; verificar primer/último dato, sesiones y huecos | Igual |
| Moneda y zona horaria | Validar Currency, exchange y calendario | Validar metadatos de búsqueda y calendario |
| PR/TR/NR | Confirmar identificador/metodología y series disponibles | Confirmar identificador/metodología y series disponibles |
| Componentes | Current constituents; histórico point-in-time estándar solo S&P 500 | Confirmar producto/endpoints |
| ETF/ETP | Resolver ISIN a ticker/listing y descargar serie | Resolver ISIN a ticker/listing y descargar serie |
| Licencia | Revisar términos de plan y derechos del dato concreto | Confirmar plan/add-on y uso personal/interno |
| Procedencia | Identificar fuente real por instrumento/índice; descartar CFD indicativo no apto | Solicitar fuente/venue y metodología |

### Secuencia de validación autenticada

1. Obtener la lista INDX de EODHD y guardar respuesta original, fecha/hora y metadatos. Confirmar IBEX 35, GSPC, IXIC, NDX y N225.
2. Consultar Fundamentals de cada símbolo para metadatos y componentes; registrar si existe pertenencia histórica.
3. Descargar al menos cinco años de barras diarias cuando plan/licencia lo permita; registrar primer y último día, sesiones, huecos, duplicados, moneda y campos OHLC/adjusted close.
4. Solicitar a Twelve Data confirmación escrita de soporte de índices en API estándar, nombres exactos y plan. Ejecutar búsqueda y time_series solo cuando confirme el endpoint habilitado.
5. Resolver los ISIN de ETF/ETP a listings concretos por proveedor. Guardar ticker, MIC, divisa, zona IANA, calendario, histórico y precio raw/adjusted.
6. Comparar fechas comunes contra fuente oficial/licenciada independiente, sin mezclar cierres de distintos husos horarios.
7. Emitir decisión por serie y proveedor: soportado, soportado con limitaciones o no soportado. Una limitación desconocida se clasifica como pendiente.

## 6. Datos que faltan

- Credenciales de AportIQ para EODHD y Twelve Data o autorización para PoC con claves de prueba. No incluir claves en GitHub ni logs.
- Confirmación de plan/licencia vigente de cada proveedor.
- Export autenticado del catálogo INDX EODHD y respuestas de serie.
- Respuesta de Twelve Data sobre API de índices (la página pública contiene mensajes contradictorios).
- MIC, ticker y divisa exactos para cada listing europeo de los vehículos candidatos.
- Confirmación de disponibilidad de cada listing en el futuro broker; fuera del alcance si aún no se ha elegido broker.

## 7. Fuentes consultadas

Consulta documental: 2026-12-06. Las páginas de producto y condiciones pueden cambiar.

### EODHD
- [Fundamental Data API — Stocks, ETFs, Funds, Indices](https://eodhd.com/financial-apis/stock-etfs-fundamental-data-feeds) — GSPC.INDX, componentes actuales y límite del histórico de composición.
- [End-of-Day Historical Stock Market Data API](https://eodhd.com/financial-apis/api-for-historical-data-and-volumes) — endpoint EOD y clases de activos.
- [Exchanges API](https://eodhd.com/financial-apis/exchanges-api-list-of-tickers-and-trading-hours) — catálogo de exchanges y símbolos.
- [EODHD Academy: index symbols and INDX](https://course.eodhd.com/lessons/dfx-indices-without-trades) — INDX, GSPC, IXIC, N225 y advertencia de que INDX puede no aparecer en /exchanges-list.
- [EODHD: Data Sources and Partners](https://eodhd.com/financial-apis/our-data-sources-and-data-partners) — fuentes directas y procedencia CFD/market makers.

### Twelve Data
- [Global Indices APIs](https://twelvedata.com/indices) — cobertura comercial anunciada, ejemplo N225 y texto «Indices coming soon».
- [API documentation](https://twelvedata.com/docs) — endpoints generales.
- [How to find all available symbols](https://support.twelvedata.com/en/articles/5620513-how-to-find-all-available-symbols-at-twelve-data) — referencia de símbolos.

### Emisores / mercados de los ETF candidatos
- [Amundi IBEX 35 UCITS ETF Acc](https://www.amundietf.com/amundi/esp/es/retail/FR0010655746) — ISIN e índice Net Return.
- [Amundi factsheet / listings](https://www.amundietf.com/pdfDocuments/monthly-factsheet/FR0010655746/SPA/ESP/RETAIL/ETF) — mercados y tickers.
- [Vanguard S&P 500 UCITS ETF](https://www.es.vanguard/profesionales/producto/etf/renta-variable/9694/sp-500-ucits-etf-usd-accumulating) — ISIN y listings.
- [Borsa Italiana: VUAA](https://www.borsaitaliana.it/borsa/etf/scheda/IE00BFMXXD54-ETFP.html?lang=it) — MIC, ISIN, divisa de denominación y benchmark.
- [Fidelity Nasdaq Composite Index ETF factsheet](https://institutional.fidelity.com/app/proxy/content?literatureURL=%2F9871761.PDF) — ONEQ y benchmark Nasdaq Composite.
- [iShares NASDAQ 100 UCITS ETF](https://www.blackrock.com/es/particulares/productos/253741/ishares-nasdaq-100-ucits-etf) — ISIN y benchmark.
- [iShares Nikkei 225 UCITS ETF](https://www.blackrock.com/es/profesionales/productos/253742/ishares-nikkei-225-ucits-etf) — ISIN y benchmark.
- [justETF: iShares Nikkei 225 UCITS ETF](https://www.justetf.com/uk/etf-profile.html?isin=IE00B52MJD48) — listing Xetra/ticker SXRZ; verificar MIC directamente en mercado.

**Conclusión provisional:** EODHD es el candidato más verificable para series de índice por su catálogo INDX y documentación de endpoint, aunque faltan símbolos autenticados y prueba de calidad/licencia. Twelve Data no debe considerarse proveedor confirmado de series de índice para AportIQ hasta resolver la contradicción de su página pública y probar el acceso API. La cobertura de ETFs/ETPs queda pendiente de prueba por ISIN y listing.
