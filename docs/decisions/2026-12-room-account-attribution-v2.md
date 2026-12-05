# Room v2: account-attributed ledger persistence

## Decision

Room schema v2 adds account attribution to each ledger event while preserving existing portfolios and ledger history.

- `ACCOUNT` events must reference an account linked to the same portfolio.
- `PORTFOLIO` events are explicit external cash flows with no broker account.
- `LEGACY_UNATTRIBUTED` is reserved for rows migrated from v1; migration never guesses historical account ownership.
- New manual entries without an explicit account use a local `MANUAL` account linked to their portfolio.

## Transfers

A transfer is exactly two ledger rows, one `TRANSFER_OUT` and one `TRANSFER_IN`, inserted in one Room transaction. Both legs share a transfer ID, portfolio, currency, effective timestamp and absolute amount; they reference two different linked accounts. The full ledger is projected before either row is inserted, so an invalid or unfunded transfer persists neither leg. Transfer legs cannot be appended individually or reversed individually.

Transfers between portfolios, FX transfers, fees attached to transfers and paired transfer corrections remain out of scope.

## Migration

Migration 1 → 2 recreates `ledger_events` to add nullable `brokerAccountId`, non-null `accountAttribution`, nullable `transferId` and nullable `reversesTransferId`. Existing rows are copied without changing their economic fields and receive `LEGACY_UNATTRIBUTED`. A composite foreign key protects `(portfolioId, brokerAccountId)` against references to accounts not linked to the event's portfolio.

## Validation

Robolectric tests exercise migration from a v1 SQLite database, legacy-row preservation, manual account attribution, account membership validation, atomic transfer insertion, per-account balances and consolidated cash neutrality. Instrumented tests retain the device-level persistence/reopen check; they remain separate from the fast CI while the emulator runner issue is unresolved.
