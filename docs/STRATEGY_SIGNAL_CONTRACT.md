# Strategy signal contract

## Purpose and boundary

A `StrategySignal` is an immutable, explainable output from a versioned strategy for one instrument in one portfolio. It records what the strategy observed and the action it proposes. It is not an order and does not authorize a trade.

The signal deliberately excludes:
- Position sizing, cash reservation and portfolio risk limits.
- Suitability or pre-trade guard decisions.
- Human approval state.
- Broker selection, order type, submission, fills and execution status.

Those responsibilities remain downstream so that a strategy cannot bypass portfolio controls or execute trades by itself.

## Version 1 fields

- **Identity:** signal, portfolio, instrument, strategy and strategy version.
- **Decision:** BUY, SELL or HOLD.
- **Time:** generation timestamp, validity end and strategy horizon (INTRADAY, END_OF_DAY or POSITION).
- **Market reference:** positive reference price, uppercase three-letter currency and observation timestamp.
- **Explanation:** human-readable rationale, one or more evidence records (feature, value, unit, source, observation time and explanation), and one or more invalidation conditions.
- **Confidence:** optional numeric score from 0 to 1. This is a strategy-provided score, not a calibrated probability unless a strategy separately documents and validates that interpretation.

All timestamps are Unix epoch milliseconds. The reference price and evidence must not be observed after signal generation. A signal must expire strictly after generation.

## Validation and evolution

`StrategySignalValidator` checks schema version, required identity and explanation fields, time ordering, positive reference price, currency shape, non-empty evidence and invalidation lists, and confidence bounds. It performs structural validation only; it does not assess strategy quality, data freshness policy, portfolio suitability or trade authorization.

Version 1 is identified by `CURRENT_SCHEMA_VERSION = 1`. Incompatible field or semantic changes require a new schema version and an explicit compatibility/migration decision. Do not silently reinterpret existing fields.

## Operational guidance

Consumers must reject unsupported schema versions and expired signals. They should retain the strategy version and full evidence with the signal for reproducibility. A later risk/approval layer must independently re-check current prices, portfolio state, market session and configured controls before any order can be proposed or submitted.
