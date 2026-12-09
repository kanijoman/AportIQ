# FX selection policy

**Fecha:** 2026-12-07  
**Estado:** integrado en `main` (PR #128, política de selección; PR #129, recuperación point-in-time entre proveedores). Vigente en `docs/DATA_SOURCES.md` y `docs/PORTFOLIOS.md`.

## Purpose

Portfolio valuation must use a reproducible FX observation that was both observed and received by the instant being valued. A list's iteration order, provider arrival order, or an arbitrary rate type must never decide the conversion.

## Versioned default

The domain policy is `fx-selection-v1`:

| Conversion purpose | Rate-type priority |
|---|---|
| Valuation/reporting | `REFERENCE` → `MID` |
| Historical ledger events | `EXECUTION` → `REFERENCE` → `MID` |

`BID` and `ASK` are excluded by default. They are directional market quotes, not neutral reference rates; using them requires a separate explicit policy for a use case that understands buy/sell direction and spread. No implicit FX triangulation is performed.

The snapshot records `fxSelectionPolicyVersion` so downstream reports can identify the rules used. Deployments that need a different source or rate-type preference must supply a new, uniquely versioned policy rather than silently changing the existing version's meaning.

## Deterministic candidate selection

Candidates must satisfy both `observedAt <= conversion instant` and `receivedAt <= conversion instant`, and the configured maximum age.

Among eligible candidates, selection is ordered by:
1. Most recent `observedAt`.
2. Configured rate-type priority for the conversion purpose.
3. Configured source priority.
4. Lexicographical source ID for sources not listed in the policy.
5. Most recent `receivedAt` revision for the same observation/source/type.
6. Direct pair before inverse pair as the final tie-break.

The ordering is independent of the order in which the caller supplies observations.

## Observation identity

An FX observation identity is the currency pair, `observedAt`, `receivedAt`, source ID, and rate type. This permits same-time observations from multiple providers and types, as well as later received revisions. A conflicting payload with the exact same identity is rejected. Room persistence already uses these fields as its composite primary key and preserves append-only revisions.

## Receipt timestamps and legacy imports

`FxObservation.receivedAtEpochMillis` is mandatory: the domain no longer defaults it to `observedAt`. The audit found no production adapter relying on that default; ECB and Frankfurter both sample and set receipt time after the HTTP response arrives. Existing deterministic domain fixtures now pass an explicit receipt timestamp. Any future legacy import must use an explicit adapter that documents its receipt-time assumption and supplies a defensible ingestion/availability timestamp; it must not silently claim that old data was available at its market timestamp.


## Cross-provider persistence retrieval

`FxObservationRepository.observationsAsOf(asOfEpochMillis, maxAgeMillis)` returns eligible observations across all sources and rate types. Persistence filters by both market and receipt time, applies the maximum age, and collapses revisions only within the same pair/source/rate-type/market-time identity. It preserves simultaneous candidates from other sources and rate types so the domain policy can apply the configured priorities. The original source/type-specific query remains available for targeted adapter and diagnostic use.

## Scope and limitations

- The policy selects a rate; it does not fetch providers or synthesize missing crosses.
- Missing an eligible type/source fails closed with a missing-FX valuation error.
- This policy applies to portfolio performance conversion: ledger event amounts use the transaction purpose, while current cash and market value use valuation purpose.
- It does not imply broker execution or authorize live trading.
