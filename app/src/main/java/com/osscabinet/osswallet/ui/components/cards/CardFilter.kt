package com.osscabinet.ossWallet.ui.components.cards

import com.osscabinet.ossWallet.domain.model.Account
import com.osscabinet.ossWallet.domain.model.Transaction
import com.osscabinet.ossWallet.domain.model.settings.AccountsCardConfig
import com.osscabinet.ossWallet.domain.model.settings.CardConfig
import com.osscabinet.ossWallet.domain.model.settings.CashFlowCardConfig
import com.osscabinet.ossWallet.domain.model.settings.CurrencyBalancesCardConfig
import com.osscabinet.ossWallet.domain.model.settings.NetWorthCardConfig

/**
 * Centralized filtering logic for card data.
 * Extension functions on CardConfig types to filter accounts and transactions
 * based on card configuration properties (accountId, accountIds).
 *
 * This centralizes filtering logic and makes it easier to maintain.
 */

private fun CardConfig.lockedAccountIds(): Set<String>? = when (this) {
    is NetWorthCardConfig -> filter.accountIds
    is CurrencyBalancesCardConfig -> filter.accountIds
    is CashFlowCardConfig -> filter.accountIds
    is AccountsCardConfig -> filter.accountIds
    else -> null
}

/**
 * Filter accounts based on card configuration.
 * - NetWorthCardConfig: filters by filter.accountIds if specified
 * - CurrencyBalancesCardConfig: filters by filter.accountIds if specified
 * - Other configs: returns all accounts (no filtering)
 */
fun CardConfig.filterAccounts(accounts: List<Account>): List<Account> {
    val accountIds = lockedAccountIds()
    return if (!accountIds.isNullOrEmpty()) accounts.filter { it.id in accountIds } else accounts
}

/**
 * Filter transactions based on card configuration.
 */
fun CardConfig.filterTransactions(transactions: List<Transaction>): List<Transaction> {
    val accountIds = lockedAccountIds()
    return if (!accountIds.isNullOrEmpty()) transactions.filter { it.accountId in accountIds } else transactions
}
