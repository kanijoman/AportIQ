# Strategy signal contract

## Purpose and boundary

A strategy evaluation receives a versioned `StrategyEvaluationContext` and may produce a versioned `StrategySignal`. Both are immutable domain values. The context records the portfolio/instrument snapshot and the data available to the strategy; the signal records the resulting decision and its explanation.

A signal is not an order and does not authorize a trade. It deliberately excludes:
- Position sizing, cash reservation and portfolio risk limits.
- Suitability or pre-trade guard decisions.
- Human approval state.
- Broker selection, order type, submission, fills and execution status.

Those responsibilities remain downstream so that a strategy cannot bypass portfolio controls or execute trades by itself.

## Evaluation input (schema version 1)

`StrategyEvaluationContext` contains:
- Evaluation, portfolio and instrument identifiers.
- Evaluation timestamp and requested horizon (INTRADAY, END_OF_DAY or POSITION).
- Reference price, uppercase three-letter currency and price observation timestamp.
- `dataAvailableThroughEpochMillis`, the latest timestamp through which the input snapshot is declared available.
- One or more normalized input values, each with feature name, decimal value, unit, source and observation timestamp.

All timestamps are Unix epoch milliseconds. The validator checks that the price and every input observation are no later than the declared data-availability boundary, and that this boundary is no later than evaluation time. It does not impose a universal freshness threshold: acceptable staleness depends on strategy and horizon and must be assessed by the strategy or a downstream policy.

## Evaluation output (schema version 1)

`StrategySignal` contains:
- Signal and evaluation identifiers, portfolio and instrument identifiers.
- BUY, SELL or HOLD action, strategy identifier and strategy version.
- Generation timestamp, validity end and strategy horizon.
- Reference price, currency and price observation timestamp.
- Human-readable rationale, one or more explicit assumptions, one or more evidence records (feature, value, unit, source, observation time and explanation), and one or more invalidation conditions.
- Optional confidence score from 0 to 1.

The signal references its originating evaluation through `evaluationId`. Evidence in the signal explains which factors supported the decision; the evaluation context preserves the broader set of inputs available to the strategy.

Confidence is a strategy-provided score, not a calibrated probability unless a strategy separately documents and validates that interpretation. A fall relative to average cost is not sufficient by itself to justify BUY; it may be one feature among the evidence considered.

A signal must expire strictly after generation. The reference price and evidence must not be observed after signal generation.

## Validation and evolution

`StrategyEvaluationContextValidator` and `StrategySignalValidator` check schema versions, required identity and explanation fields, time ordering, positive reference price, currency shape, non-empty input/evidence, assumptions and invalidation lists, and confidence bounds. They perform structural validation only; they do not assess strategy quality, data freshness policy, portfolio suitability or trade authorization.

Both version 1 schemas are identified by their respective `CURRENT_SCHEMA_VERSION = 1`. Incompatible field or semantic changes require a new schema version and an explicit compatibility/migration decision. Do not silently reinterpret existing fields.

## Operational guidance

Consumers must reject unsupported schema versions and expired signals. They should retain the evaluation context, strategy version and full signal evidence for reproducibility. A later risk/approval layer must independently re-check current prices, portfolio state, market session and configured controls before any order can be proposed or submitted.
