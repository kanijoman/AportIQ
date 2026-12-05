# Market data provider PoC

Herramienta aislada y de solo lectura para comparar barras EOD de EODHD y Twelve Data sobre el mismo conjunto de mappings. No forma parte de la app, no persiste en Room y no envía órdenes.

## Requisitos

- Python 3.10+ (biblioteca estándar).
- Claves personales de ambos proveedores en variables de entorno.
- Permisos/licencia que permitan descargar y conservar los datos de prueba. No subir claves ni respuestas al repositorio.

```bash
export EODHD_API_TOKEN="..."
export TWELVE_DATA_API_KEY="..."
python3 tools/data-provider-poc/poc.py --universe tools/data-provider-poc/universe.csv --from 2021-01-01 --to 2026-12-05 --out /tmp/aportiq-provider-poc
```

Cada instrumento genera una consulta por proveedor. Comienza con pocas filas para no consumir cuotas.

## Universo

universe.csv es una plantilla, no una lista de símbolos verificados. Cada fila debe tener mappings revisados manualmente y confirmados en el catálogo/documentación del proveedor. No completar un símbolo de Twelve Data por coincidencia de ticker. Para ETC/ETP exige ISIN y MIC contrastados con emisor/venue.

- instrument_id: ID estable local.
- asset_class, isin, mic, currency: identidad y expectativas canónicas.
- eodhd_symbol: símbolo exacto SYMBOL.EXCHANGE.
- twelve_symbol, twelve_exchange, twelve_mic: mapping exacto.
- enabled=true habilita la fila; false la ignora.

## Salidas

- bars.csv: barras raw normalizadas con proveedor, mapping, fecha, OHLCV, moneda, base de precio y recepción.
- summary.csv: resultado por instrumento/proveedor, estado, metadatos, rango de fechas, barras, duplicados, OHLC inválido y discrepancia de moneda/MIC.
- comparison.csv: comparación de cierres en fechas coincidentes y con la moneda/MIC esperados, con diferencia absoluta y porcentual respecto a EODHD.

El script no elige ganador. Una discrepancia requiere investigar venue, sesión, corporate actions, licencia y metodología. El recuento de barras no es un test de integridad histórica: festivos y cierres distintos requieren calendario MIC.

## Límites

- La descarga autenticada no se ejecuta en CI; requiere claves y cuota del usuario.
- Se solicita adjust=none a Twelve Data y OHLC raw a EODHD; adjusted_close se excluye del modelo raw.
- No resuelve ISIN automáticamente ni infiere mappings.
- No certifica licencias, procedencia CFD/market makers, disponibilidad en broker ni precisión contra una bolsa oficial.
- No calcula rentabilidad, señales ni backtests.
The pure local checks are also run by the fast Android CI workflow; authenticated market-data calls remain manual.
