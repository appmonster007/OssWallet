package com.osscabinet.ossWallet.domain.service.filter

import com.osscabinet.ossWallet.domain.model.Transaction
import com.osscabinet.ossWallet.domain.model.TransactionFilter
import com.osscabinet.ossWallet.domain.model.TransactionWithBalance
import com.osscabinet.ossWallet.domain.model.isTransfer
import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import com.osscabinet.ossWallet.domain.service.timeline.TimelineService
import com.osscabinet.ossWallet.domain.util.toSmartRegex

/**
 * Domain service for unified transaction filtering.
 * Consolidates complex filtering logic used across ViewModels and Repositories.
 */
object TransactionFilterService {

    /**
     * Filters a list of transactions based on the provided filter criteria.
     */
    fun filter(
        transactions: List<Transaction>,
        filter: TransactionFilter,
        excludeInternalTransfers: Boolean = false
    ): List<Transaction> = filterTransactions(transactions, filter, excludeInternalTransfers)

    fun filterTransactions(
        transactions: List<Transaction>,
        filter: TransactionFilter,
        excludeInternalTransfers: Boolean = false
    ): List<Transaction> {
        val (startTime, endTime) = TimelineService.getDateRange(filter.timelineRange)
        val now = System.currentTimeMillis()

        return transactions.filter { tx ->
            matches(tx, filter, startTime, endTime, now, excludeInternalTransfers)
        }
    }

    fun matches(
        tx: Transaction,
        filter: TransactionFilter,
        startTime: Long? = null,
        endTime: Long? = null,
        now: Long = System.currentTimeMillis(),
        excludeInternalTransfers: Boolean = false
    ): Boolean {
        // 0. Future exclusion
        if (filter.timelineRange.excludeFuture && tx.timestamp > now) return false

        // 1. Timeline check
        val effectiveStartTime: Long?
        val effectiveEndTime: Long?
        if (startTime == null && endTime == null) {
            val (s, e) = TimelineService.getDateRange(filter.timelineRange)
            effectiveStartTime = s
            effectiveEndTime = e
        } else {
            effectiveStartTime = startTime
            effectiveEndTime = endTime
        }

        val inTimeRange = (effectiveStartTime == null || tx.timestamp >= effectiveStartTime) &&
                (effectiveEndTime == null || tx.timestamp <= effectiveEndTime)
        if (!inTimeRange) return false

        // 2. Attribute checks. null = unconstrained; a non-null emptySet() explicitly matches nothing.
        val accountIds = filter.accountIds
        val categoryIds = filter.categoryIds
        val transactionTypes = filter.transactionTypes
        val statuses = filter.statuses
        val currencies = filter.currencies
        val tags = filter.tags
        val paymentMethods = filter.paymentMethods
        val linkedTransactionIds = filter.linkedTransactionIds

        val matchesAccounts = accountIds == null || tx.accountId in accountIds
        val matchesCategories = categoryIds == null || tx.categoryId in categoryIds

        val matchesType = transactionTypes == null || tx.transactionType in transactionTypes

        // Amount check (absolute value for UI consistency)
        val matchesAmount = (filter.minAmount == null || tx.amount.abs() >= filter.minAmount) &&
                (filter.maxAmount == null || tx.amount.abs() <= filter.maxAmount)

        val matchesStatuses = statuses == null || tx.status in statuses
        val matchesCurrencies = currencies == null || tx.currency in currencies
        val matchesTags = when {
            tags == null -> true
            tags.isEmpty() -> false // explicitly selected zero tags: matches nothing
            filter.matchAllTags -> tx.tags.containsAll(tags)
            else -> tx.tags.any { it in tags }
        }

        // Payee match
        val queryPayee = filter.queryPayee
        val matchesPayee = if (filter.isPayeeRegex && !queryPayee.isNullOrBlank()) {
            try { queryPayee.toSmartRegex().containsMatchIn(tx.payee) } catch (e: Exception) { false }
        } else if (!queryPayee.isNullOrBlank()) {
            tx.payee.contains(queryPayee, ignoreCase = true)
        } else true

        // Note match
        val queryNote = filter.queryNote
        val matchesNote = if (filter.isNoteRegex && !queryNote.isNullOrBlank()) {
            try { queryNote.toSmartRegex().containsMatchIn(tx.note) } catch (e: Exception) { false }
        } else if (!queryNote.isNullOrBlank()) {
            tx.note.contains(queryNote, ignoreCase = true)
        } else true

        // Warranty check
        val matchesWarranty = when (filter.hasWarranty) {
            true -> tx.warrantyExpiration != null
            false -> tx.warrantyExpiration == null
            null -> true
        }

        val warrantyExpirationStart = filter.warrantyExpirationStart
        val warrantyExpirationEnd = filter.warrantyExpirationEnd
        val inWarrantyRange = (warrantyExpirationStart == null || (tx.warrantyExpiration ?: 0) >= warrantyExpirationStart) &&
                (warrantyExpirationEnd == null || (tx.warrantyExpiration ?: Long.MAX_VALUE) <= warrantyExpirationEnd)

        val matchesPaymentMethod = paymentMethods == null || tx.paymentMethod in paymentMethods
        val matchesLinkedTransactions = linkedTransactionIds == null || tx.id in linkedTransactionIds

        val matchesInternalTransfer = if (excludeInternalTransfers && !accountIds.isNullOrEmpty()) {
            !(tx.transactionType.isTransfer && tx.targetAccountId in accountIds)
        } else true

        return matchesAccounts && matchesCategories && matchesType && matchesAmount &&
                matchesStatuses && matchesPayee && matchesNote && matchesCurrencies &&
                matchesWarranty && inWarrantyRange && matchesPaymentMethod && matchesTags &&
                matchesLinkedTransactions && matchesInternalTransfer
    }

    fun filterTransactionsWithBalance(
        items: List<TransactionWithBalance>,
        filter: TransactionFilter,
        excludeInternalTransfers: Boolean = false
    ): List<TransactionWithBalance> {
        val (startTime, endTime) = TimelineService.getDateRange(filter.timelineRange)
        val now = System.currentTimeMillis()

        return items.filter { matches(it.transaction, filter, startTime, endTime, now, excludeInternalTransfers) }
    }

    /**
     * Creates a filter for the period immediately preceding the current filter's timeline range.
     */
    fun getPreviousPeriodFilter(currentFilter: TransactionFilter): TransactionFilter {
        val (prevStart, prevEnd) = TimelineService.getPreviousRange(currentFilter.timelineRange)
        return currentFilter.copy(
            timelineRange = TimelineRange.CustomRange(
                start = prevStart ?: 0L,
                end = prevEnd ?: System.currentTimeMillis()
            )
        )
    }

}
