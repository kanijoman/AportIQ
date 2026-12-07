# Evaluaciones y experimentos

Guardar aquí informes fechados de investigación: proveedores de datos, brokers, calidad de series, estudios de estrategia, backtesting y validaciones de riesgo.

Convención sugerida: `AAAA-MM-DD_tema.md`.

Cada evaluación incluye pregunta, hipótesis, fuentes/datasets, método, supuestos, resultados, limitaciones, conclusión y decisión/Issue relacionado. Conservar también resultados negativos para no repetir experimentos.

- [IP-58 — Persistencia Room de listings y mappings de proveedor](2026-12-ip58-room-listing-persistence.md): migración v2→v3 aditiva, compatibilidad histórica y validación de trades ligados a listings.

- [IP-58 — Proyección contable por listing](2026-12-ip58-listing-ledger-projection.md): posiciones y coste medio independientes por listing, con compatibilidad de histórico sin listing.

- [IP-58 — Alta y registro de operaciones con listing explícito](2026-12-ip58-listing-aware-trade-entry.md): selección de mercado/divisa de negociación independiente de la moneda base de cartera.

- [IP-58 — Valoración de cartera por listing](2026-12-ip58-listing-aware-valuation.md): cálculo de P&L y selección/persistencia point-in-time de precios separados por listing; migración legacy conservadora.
