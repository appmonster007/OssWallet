package com.osscabinet.ossWallet.domain.repository

import com.osscabinet.ossWallet.domain.model.CurrencySummary
import com.osscabinet.ossWallet.domain.model.Transaction
import com.osscabinet.ossWallet.domain.model.TransactionFilter
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import kotlinx.coroutines.flow.Flow

interface TransactionRepository {
    fun getAllTransactions(profileId: Int): Flow<List<Transaction>>

    fun getLatestTransactionVersion(profileId: Int): Flow<Long?>

    suspend fun getAllTransactionsSync(profileId: Int): List<Transaction>
    fun getFilteredTransactions(profileId: Int, filter: TransactionFilter): Flow<List<Transaction>>
    suspend fun getFilteredTransactionsSync(
        profileId: Int,
        filter: TransactionFilter
    ): List<Transaction>

    suspend fun insertTransaction(transaction: Transaction, profileId: Int): Long
    suspend fun saveTransfer(
        sourceTransaction: Transaction,
        targetTransaction: Transaction,
        profileId: Int
    ): Pair<Long, Long>

    suspend fun deleteTransaction(id: Long, profileId: Int)
    suspend fun updateTransaction(
        oldTransaction: Transaction,
        newTransaction: Transaction,
        profileId: Int
    )

    fun getTransactionsByAccount(accountId: String, profileId: Int): Flow<List<Transaction>>
    suspend fun getTransactionById(id: Long, profileId: Int): Transaction?

    // Link management methods
    suspend fun addTransactionLink(transactionId: Long, linkedTransactionId: Long)
    suspend fun removeTransactionLink(transactionId: Long, linkedTransactionId: Long)
    suspend fun clearTransactionLinks(transactionId: Long)
    fun getAllTransactionLinks(): Flow<Map<Long, List<Long>>>
    fun getLinkedTransactionIds(transactionId: Long): Flow<List<Long>>
    fun getLinkedTransactions(transactionId: Long): Flow<List<Transaction>>

    fun searchTransactions(profileId: Int, query: String): Flow<List<Transaction>>

    /**
     * Candidates for the global search, newest first. Words use the full-text index (and category names),
     * `#tags` and amounts have their own lookups. Callers finish the job with
     * `GlobalSearchService.matchesTransaction`, because SQL only approximates tags and amounts.
     */
    suspend fun searchForGlobal(
        profileId: Int,
        query: com.osscabinet.ossWallet.domain.service.search.ParsedSearch,
        limit: Int
    ): List<Transaction>

    /**
     * Observes filtered transactions and calculates anchored running balances.
     * Use this for history feeds that require financial accuracy.
     */
    fun observeFilteredTransactionsWithBalance(
        profileId: Int,
        filter: TransactionFilter,
        baseCurrency: String,
        exchangeRates: ExchangeRateSnapshot,
        limit: Int? = null
    ): Flow<Result<List<com.osscabinet.ossWallet.domain.model.TransactionWithBalance>>>

    /**
     * Balance of every ledger in [filter]'s account scope strictly before [windowStart]. Needed by
     * callers that render only a window of the history (e.g. a capped feed) so ledgers with no row
     * in that window still report their real balance in group headers.
     */
    suspend fun getLedgerBaseline(
        profileId: Int,
        filter: TransactionFilter,
        windowStart: Long
    ): Result<com.osscabinet.ossWallet.domain.service.ledger.LedgerBaseline>

    suspend fun getUniquePayees(profileId: Int): List<String>
    fun observeUniquePayees(profileId: Int): Flow<List<String>>
    suspend fun getUniqueNotes(profileId: Int): List<String>
    fun observeUniqueNotes(profileId: Int): Flow<List<String>>

    suspend fun getCurrencySummaries(profileId: Int): List<CurrencySummary>
    suspend fun getCurrencySummariesInRange(
        profileId: Int,
        start: Long,
        end: Long
    ): List<CurrencySummary>

    suspend fun getInitialBalanceTransaction(
        accountId: String,
        currency: String,
        profileId: Int
    ): Transaction?

    /** Currencies in which [accountId] has an opening balance, whether or not they are still allowed. */
    suspend fun getInitialBalanceCurrencies(accountId: String, profileId: Int): List<String>

    /**
     * Currencies in which [accountId] has an opening balance OR a reconciliation adjustment,
     * whether or not they are still allowed. Removing one of these without first zeroing its
     * balance would orphan that row.
     */
    suspend fun getCurrenciesWithBalanceData(accountId: String, profileId: Int): List<String>

    /**
     * Earliest timestamp of any row on [accountId] other than an opening balance or reconciliation
     * adjustment, or null if none. Opening balances are dated one day before this.
     */
    suspend fun getEarliestNonInitialBalanceTimestamp(accountId: String, profileId: Int): Long?

    /** Executes [block] inside a single database transaction. */
    suspend fun <T> runAtomically(block: suspend () -> T): T
}
