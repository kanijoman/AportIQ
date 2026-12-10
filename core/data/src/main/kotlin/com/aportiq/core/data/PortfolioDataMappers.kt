package com.aportiq.core.data

import com.aportiq.core.domain.AccountAttribution
import com.aportiq.core.domain.LedgerEvent
import com.aportiq.core.domain.LedgerType
import com.aportiq.core.domain.Listing
import com.aportiq.core.domain.ListingStatus
import com.aportiq.core.domain.ProviderInstrumentMapping
import com.aportiq.core.domain.ProviderMappingStatus
import java.math.BigDecimal

/**
 * Canonical conversions between persistence rows and domain records.
 *
 * Listing symbols are normalized at the persistence boundary so every creation
 * path stores the same representation. Validation and transactional invariants
 * remain owned by the repository/DAO boundaries.
 */
internal fun Listing.toEntity(): ListingEntity = ListingEntity(
    id = id,
    instrumentId = instrumentId,
    mic = mic,
    localSymbol = localSymbol.trim().uppercase(),
    tradingCurrency = tradingCurrency,
    timezone = timezone,
    calendarId = calendarId,
    status = status.name,
    validFromEpochMillis = validFromEpochMillis,
    validToEpochMillis = validToEpochMillis
)

internal fun ListingEntity.toDomain(): Listing = Listing(
    id = id,
    instrumentId = instrumentId,
    mic = mic,
    localSymbol = localSymbol,
    tradingCurrency = tradingCurrency,
    timezone = timezone,
    calendarId = calendarId,
    status = ListingStatus.valueOf(status),
    validFromEpochMillis = validFromEpochMillis,
    validToEpochMillis = validToEpochMillis
)

internal fun ProviderInstrumentMapping.toEntity(): ProviderInstrumentMappingEntity =
    ProviderInstrumentMappingEntity(
        id = id,
        providerId = providerId,
        listingId = listingId,
        providerSymbol = providerSymbol,
        providerExchange = providerExchange,
        validFromEpochMillis = validFromEpochMillis,
        validToEpochMillis = validToEpochMillis,
        verifiedAtEpochMillis = verifiedAtEpochMillis,
        verificationMethod = verificationMethod,
        status = status.name
    )

internal fun ProviderInstrumentMappingEntity.toDomain(): ProviderInstrumentMapping =
    ProviderInstrumentMapping(
        id = id,
        providerId = providerId,
        listingId = listingId,
        providerSymbol = providerSymbol,
        providerExchange = providerExchange,
        validFromEpochMillis = validFromEpochMillis,
        validToEpochMillis = validToEpochMillis,
        verifiedAtEpochMillis = verifiedAtEpochMillis,
        verificationMethod = verificationMethod,
        status = ProviderMappingStatus.valueOf(status)
    )

/** The single entity → ledger-event mapper; app copies predate it and are debt (E3). */
fun LedgerEventEntity.toDomain(): LedgerEvent = LedgerEvent(
    type = LedgerType.valueOf(type),
    currency = currency,
    cashAmount = BigDecimal(cashAmount),
    instrumentId = instrumentId,
    quantity = BigDecimal(quantity),
    unitPrice = BigDecimal(unitPrice),
    fee = BigDecimal(fee),
    occurredAtEpochMillis = occurredAtEpochMillis,
    id = id,
    reversesEventId = reversesEventId,
    brokerAccountId = brokerAccountId,
    accountAttribution = AccountAttribution.valueOf(accountAttribution),
    transferId = transferId,
    reversesTransferId = reversesTransferId,
    listingId = listingId
)
