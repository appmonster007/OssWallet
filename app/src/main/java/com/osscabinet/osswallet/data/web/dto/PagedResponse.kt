package com.osscabinet.ossWallet.data.web.dto

import kotlinx.serialization.Serializable

@Serializable
data class PagedResponse<T>(
    val items: List<T>,
    val total: Int,
    val page: Int,
    val limit: Int,
    val hasMore: Boolean,
    /**
     * Net total per group, keyed the same way a client derives a group key from one of its
     * [items] (see [com.osscabinet.ossWallet.data.web.routes.transactionRoutes]'s groupKeyOf).
     * Computed from the FULL filtered set, not just [items]'s page, so a group spanning more
     * than one page still reports its true total instead of under-counting.
     */
    val groupTotals: Map<String, Double>? = null,
    /**
     * Opening/closing balances per group, keyed exactly like [groupTotals]. Like the totals they
     * come from the FULL history, so a group spanning several pages opens and closes at its true
     * balances rather than at whatever this page happens to contain.
     */
    val groupBalances: Map<String, GroupBalancesDto>? = null
)

/**
 * A group's balances across its accounts, per currency (each in its own units) and converted to
 * [baseCurrency]. "Opening" is the balance before the group's first transaction, "closing" after
 * its last.
 */
@Serializable
data class GroupBalancesDto(
    val openingBalances: Map<String, Double> = emptyMap(),
    val closingBalances: Map<String, Double> = emptyMap(),
    val openingBalanceBase: Double? = null,
    val closingBalanceBase: Double? = null,
    val baseCurrency: String = ""
)
