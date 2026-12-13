package com.osscabinet.ossWallet.domain.service.ledger

import com.osscabinet.ossWallet.domain.model.Account
import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import com.osscabinet.ossWallet.domain.model.TransactionFilter
import com.osscabinet.ossWallet.domain.model.balanceBasis
import com.osscabinet.ossWallet.domain.service.aggregation.TransactionAggregationService
import com.osscabinet.ossWallet.domain.service.currency.CurrencyService
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import com.osscabinet.ossWallet.domain.service.query.DatabaseQueryService
import java.math.BigDecimal

/**
 * What every ledger held just before a window opened: accountId -> currency -> balance, in each
 * currency's own units. A windowed timeline cannot see the history before its first row, so both
 * the per-row running balances and the group headers' opening/closing balances are folded forward
 * from this. Keeping the currencies apart means the baseline never depends on exchange rates.
 */
data class LedgerBaseline(
    val byAccountCurrency: Map<String, Map<String, BigDecimal>> = emptyMap()
) {
    /** One blended balance per account in that account's own currency, for the blended ledger. */
    fun inAccountCurrency(
        accounts: List<Account>,
        fallbackCurrency: String,
        rates: ExchangeRateSnapshot
    ): Map<String, BigDecimal> {
        val currencyByAccount = accounts.associate { it.id to it.currencyCode }
        return byAccountCurrency.mapValues { (accountId, byCurrency) ->
            CurrencyService.calculateTotalInCurrency(
                byCurrency, currencyByAccount[accountId] ?: fallbackCurrency, rates
            )
        }
    }

    companion object {
        val EMPTY = LedgerBaseline()
    }
}

/**
 * The single place a window's opening baseline is computed. Only account scope of [filter] is
 * honoured; every display-only criterion is dropped, as for any balance.
 */
object LedgerBaselineService {
    /** Balances of every ledger in [filter]'s account scope strictly before [windowStart]. */
    suspend fun before(
        queryService: DatabaseQueryService,
        profileId: Int,
        filter: TransactionFilter,
        windowStart: Long
    ): Result<LedgerBaseline> {
        val beforeWindow = filter.balanceBasis().copy(
            timelineRange = TimelineRange.CustomRange(end = windowStart - 1)
        )
        return TransactionAggregationService
            .getSummaryByAccountAndCurrency(queryService, profileId, beforeWindow)
            .map { summaries ->
                LedgerBaseline(summaries.mapValues { (_, byCurrency) -> byCurrency.mapValues { it.value.netFlow } })
            }
    }
}
