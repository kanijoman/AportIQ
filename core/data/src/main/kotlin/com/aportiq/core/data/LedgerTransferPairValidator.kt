package com.aportiq.core.data

import java.math.BigDecimal

/**
 * Validates the value-level invariants shared by an atomic transfer pair.
 *
 * Database membership, original-transfer lookup and ledger projection remain
 * inside the Room transaction in PortfolioDao.
 */
internal object LedgerTransferPairValidator {
    fun validate(
        outgoing: LedgerEventEntity,
        incoming: LedgerEventEntity,
        correctionOfTransferId: String? = null
    ) {
        require(outgoing.id.isNotBlank() && incoming.id.isNotBlank() && outgoing.id != incoming.id) {
            if (correctionOfTransferId == null) {
                "Transfer legs require distinct event IDs"
            } else {
                "Correction legs require distinct event IDs"
            }
        }
        require(outgoing.portfolioId == incoming.portfolioId) {
            if (correctionOfTransferId == null) {
                "Transfer legs must belong to the same portfolio"
            } else {
                "Correction legs must belong to the same portfolio"
            }
        }
        require(outgoing.type == "TRANSFER_OUT" && incoming.type == "TRANSFER_IN") {
            if (correctionOfTransferId == null) {
                "Transfer requires one TRANSFER_OUT and one TRANSFER_IN leg"
            } else {
                "Correction requires one TRANSFER_OUT and one TRANSFER_IN leg"
            }
        }
        require(outgoing.transferId != null && outgoing.transferId == incoming.transferId) {
            if (correctionOfTransferId == null) {
                "Transfer legs must share a transfer ID"
            } else {
                "Correction legs must share a new transfer ID"
            }
        }
        require(outgoing.brokerAccountId != incoming.brokerAccountId) {
            if (correctionOfTransferId == null) {
                "Transfer accounts must be different"
            } else {
                "Correction accounts must be different"
            }
        }
        require(outgoing.currency == incoming.currency) {
            if (correctionOfTransferId == null) "Transfer currencies must match"
            else "Correction currencies must match"
        }
        require(outgoing.occurredAtEpochMillis == incoming.occurredAtEpochMillis) {
            if (correctionOfTransferId == null) "Transfer timestamps must match"
            else "Correction timestamps must match"
        }
        require(BigDecimal(outgoing.cashAmount).compareTo(BigDecimal(incoming.cashAmount).negate()) == 0) {
            if (correctionOfTransferId == null) "Transfer amounts must be equal and opposite"
            else "Correction amounts must be equal and opposite"
        }
        require(outgoing.reversesEventId == null && incoming.reversesEventId == null) {
            "Transfer legs cannot use individual event reversals"
        }

        if (correctionOfTransferId == null) {
            require(outgoing.reversesTransferId == null && incoming.reversesTransferId == null) {
                "Use the paired transfer correction operation for corrections"
            }
        } else {
            require(correctionOfTransferId.isNotBlank()) { "Original transfer ID is required" }
            require(outgoing.reversesTransferId == correctionOfTransferId &&
                incoming.reversesTransferId == correctionOfTransferId) {
                "Both correction legs must reference the original transfer"
            }
            require(outgoing.transferId != correctionOfTransferId && incoming.transferId != correctionOfTransferId) {
                "Correction must have its own transfer ID"
            }
        }
    }
}
