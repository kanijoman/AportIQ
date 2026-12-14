package com.aportiq.core.data

import com.aportiq.core.domain.MarketDenial

/**
 * The latest pre-trade decision does not let this proposal go on. [marketDenial] says why the market no longer matches
 * the decision (#246); null means the decision itself does not authorize the exact payload now (rejected, other
 * payload or expired). The message stays in English for logs; the UI translates the structured reason.
 */
class DecisionDeniedException(val marketDenial: MarketDenial?) : IllegalArgumentException(
    if (marketDenial == null) {
        "The latest pre-trade decision does not approve this exact proposal payload"
    } else {
        "The market changed since the pre-trade decision: $marketDenial"
    }
)
