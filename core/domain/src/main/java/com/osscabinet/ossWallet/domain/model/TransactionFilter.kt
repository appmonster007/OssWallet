package com.osscabinet.ossWallet.domain.model

import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import com.osscabinet.ossWallet.domain.model.util.NullableBigDecimalSerializer
import kotlinx.serialization.Serializable
import java.math.BigDecimal

@Serializable
data class TransactionFilter(
    val timelineRange: TimelineRange = TimelineRange.AllTime(),
    val queryNote: String? = null,
    val isNoteRegex: Boolean = false,
    val queryPayee: String? = null,
    val isPayeeRegex: Boolean = false,
    // For every set field below: null = unconstrained (matches everything), a non-null
    // emptySet() = explicitly matches nothing, non-empty = matches only those members.
    val categoryIds: Set<Long>? = null,
    val accountIds: Set<String>? = null,
    val paymentMethods: Set<PaymentMethod>? = null,
    val hasWarranty: Boolean? = null, // null = any, true = has warranty, false = no warranty
    val warrantyExpirationStart: Long? = null,
    val warrantyExpirationEnd: Long? = null,
    @Serializable(with = NullableBigDecimalSerializer::class)
    val minAmount: BigDecimal? = null,
    @Serializable(with = NullableBigDecimalSerializer::class)
    val maxAmount: BigDecimal? = null,
    val transactionTypes: Set<TransactionType>? = null,
    val currencies: Set<String>? = null,
    val tags: Set<String>? = null,
    val matchAllTags: Boolean = true, // true = AND, false = OR
    val statuses: Set<TransactionStatus>? = null,
    val linkedTransactionIds: Set<Long>? = null,
)

/**
 * Convenience extension functions for creating common TransactionFilter patterns.
 * These functions make it easier to create filters for common use cases.
 */

/**
 * Merges two TransactionFilters. The `other` filter's values take precedence where non-default.
 * For set fields, intersects both sets to honor the narrowest scope.
 */
fun TransactionFilter.merge(other: TransactionFilter): TransactionFilter {
    return this.copy(
        timelineRange = other.timelineRange,
        accountIds = mergeSets(this.accountIds, other.accountIds),
        categoryIds = mergeSets(this.categoryIds, other.categoryIds),
        currencies = mergeSets(this.currencies, other.currencies),
        tags = mergeSets(this.tags, other.tags),
        matchAllTags = other.matchAllTags,
        paymentMethods = mergeSets(this.paymentMethods, other.paymentMethods),
        statuses = mergeSets(this.statuses, other.statuses),
        linkedTransactionIds = mergeSets(this.linkedTransactionIds, other.linkedTransactionIds),
        transactionTypes = mergeSets(this.transactionTypes, other.transactionTypes),
        queryNote = other.queryNote ?: this.queryNote,
        isNoteRegex = if (other.queryNote != null) other.isNoteRegex else this.isNoteRegex,
        queryPayee = other.queryPayee ?: this.queryPayee,
        isPayeeRegex = if (other.queryPayee != null) other.isPayeeRegex else this.isPayeeRegex,
        minAmount = other.minAmount ?: this.minAmount,
        maxAmount = other.maxAmount ?: this.maxAmount,
        hasWarranty = other.hasWarranty ?: this.hasWarranty,
        warrantyExpirationStart = other.warrantyExpirationStart ?: this.warrantyExpirationStart,
        warrantyExpirationEnd = other.warrantyExpirationEnd ?: this.warrantyExpirationEnd,
    )
}

private fun <T> mergeSets(base: Set<T>?, other: Set<T>?): Set<T>? {
    if (other == null) return base
    if (base == null) return other
    return base.intersect(other)
}

/**
 * Layers [next] over this filter: a field [next] explicitly sets (non-null, or non-null-tags
 * for [TransactionFilter.matchAllTags]) replaces this filter's value outright; a field [next]
 * leaves at its unset default keeps this filter's value. Unlike [merge] — which *narrows* two
 * filters together via set intersection, for scoping a card's own filter against what a screen
 * inherits — this is for layering an always-present preset/base filter with a later, complete
 * snapshot of the user's own edits, where the later snapshot must be able to fully replace
 * anything the earlier layer set (clearing a field, or picking a disjoint value), not just add
 * to it. Used by FilterManager to fold its layers together in insertion order.
 */
fun TransactionFilter.overlayWith(next: TransactionFilter): TransactionFilter = copy(
    timelineRange = next.timelineRange,
    queryNote = next.queryNote ?: queryNote,
    isNoteRegex = if (next.queryNote != null) next.isNoteRegex else isNoteRegex,
    queryPayee = next.queryPayee ?: queryPayee,
    isPayeeRegex = if (next.queryPayee != null) next.isPayeeRegex else isPayeeRegex,
    categoryIds = next.categoryIds ?: categoryIds,
    accountIds = next.accountIds ?: accountIds,
    paymentMethods = next.paymentMethods ?: paymentMethods,
    hasWarranty = next.hasWarranty ?: hasWarranty,
    warrantyExpirationStart = next.warrantyExpirationStart ?: warrantyExpirationStart,
    warrantyExpirationEnd = next.warrantyExpirationEnd ?: warrantyExpirationEnd,
    minAmount = next.minAmount ?: minAmount,
    maxAmount = next.maxAmount ?: maxAmount,
    transactionTypes = next.transactionTypes ?: transactionTypes,
    currencies = next.currencies ?: currencies,
    statuses = next.statuses ?: statuses,
    tags = next.tags ?: tags,
    matchAllTags = if (next.tags != null) next.matchAllTags else matchAllTags,
    linkedTransactionIds = next.linkedTransactionIds ?: linkedTransactionIds,
)

/**
 * "Select all" collapses to null (unconstrained); every other selection — including an
 * explicit empty set from "deselect all" — is stored exactly as chosen.
 */
fun <T> Set<T>.asFilterSelection(allAvailable: Set<T>): Set<T>? =
    if (this.size == allAvailable.size) null else this

/**
 * For seeding a picker's initial checked state: unconstrained shows everything checked.
 */
fun <T> Set<T>?.orAll(allAvailable: Set<T>): Set<T> = this ?: allAvailable

/**
 * Strips every display-only criterion (category, tag, status, currency, amount, payment
 * method, warranty, note/payee query, linked ids) down to just account scope + time window —
 * the only two dimensions a running balance may legally depend on. Use this to fetch the rows
 * a balance is computed from; apply the original filter to the *result* to decide what to show.
 */
fun TransactionFilter.balanceBasis(): TransactionFilter =
    TransactionFilter(timelineRange = this.timelineRange, accountIds = this.accountIds)

/**
 * Creates a filter for a specific account.
 */
fun TransactionFilter.forAccount(accountId: String): TransactionFilter =
    copy(accountIds = setOf(accountId))

/**
 * Creates a filter for specific accounts.
 */
fun TransactionFilter.forAccounts(accountIds: Collection<String>): TransactionFilter =
    copy(accountIds = accountIds.toSet())

/**
 * Creates a filter for a specific category.
 */
fun TransactionFilter.forCategory(categoryId: Long): TransactionFilter =
    copy(categoryIds = setOf(categoryId))

/**
 * Creates a filter for specific categories.
 */
fun TransactionFilter.forCategories(categoryIds: Collection<Long>): TransactionFilter =
    copy(categoryIds = categoryIds.toSet())

/**
 * Creates a filter for income transactions only.
 */
fun TransactionFilter.forIncome(): TransactionFilter =
    copy(transactionTypes = setOf(TransactionType.INCOME))

/**
 * Creates a filter for expense transactions only.
 */
fun TransactionFilter.forExpense(): TransactionFilter =
    copy(transactionTypes = setOf(TransactionType.EXPENSE))

/**
 * Creates a filter for transfer-inflow legs only.
 */
fun TransactionFilter.forTransferIn(): TransactionFilter =
    copy(transactionTypes = setOf(TransactionType.TRANSFER_INFLOW))

/**
 * Creates a filter for transfer-outflow legs only.
 */
fun TransactionFilter.forTransferOut(): TransactionFilter =
    copy(transactionTypes = setOf(TransactionType.TRANSFER_OUTFLOW))

/**
 * Creates a filter for both transfer leg types.
 */
fun TransactionFilter.forTransfers(): TransactionFilter =
    copy(transactionTypes = TransactionType.TRANSFER_TYPES)

/**
 * Creates a filter with a specific timeline range.
 */
fun TransactionFilter.withTimeline(timelineRange: TimelineRange): TransactionFilter {
    return copy(timelineRange = timelineRange)
}

/**
 * Creates a filter for a specific currency.
 */
fun TransactionFilter.withCurrency(currency: String): TransactionFilter =
    copy(currencies = setOf(currency))

/**
 * Creates a filter for specific currencies.
 */
fun TransactionFilter.withCurrencies(currencies: Collection<String>): TransactionFilter =
    copy(currencies = currencies.toSet())

/**
 * Creates a filter with a specific date range.
 */
fun TransactionFilter.withDateRange(start: Long?, end: Long?): TransactionFilter =
    copy(timelineRange = TimelineRange.CustomRange(start, end))

/**
 * Creates a filter with a specific amount range.
 */
fun TransactionFilter.withAmountRange(min: BigDecimal?, max: BigDecimal?): TransactionFilter =
    copy(minAmount = min, maxAmount = max)

/**
 * Creates a filter with a specific payment method.
 */
fun TransactionFilter.withPaymentMethod(method: PaymentMethod): TransactionFilter =
    copy(paymentMethods = setOf(method))

/**
 * Creates a filter with specific payment methods.
 */
fun TransactionFilter.withPaymentMethods(methods: Collection<PaymentMethod>): TransactionFilter =
    copy(paymentMethods = methods.toSet())

/**
 * Creates a filter with a note query.
 */
fun TransactionFilter.withNoteQuery(query: String, isRegex: Boolean = false): TransactionFilter =
    copy(queryNote = query, isNoteRegex = isRegex)

/**
 * Creates a filter with a payee query.
 */
fun TransactionFilter.withPayeeQuery(query: String, isRegex: Boolean = false): TransactionFilter =
    copy(queryPayee = query, isPayeeRegex = isRegex)

/**
 * Creates a filter for transactions with warranty.
 */
fun TransactionFilter.withWarranty(): TransactionFilter =
    copy(hasWarranty = true)

/**
 * Creates a filter for transactions without warranty.
 */
fun TransactionFilter.withoutWarranty(): TransactionFilter =
    copy(hasWarranty = false)

/**
 * Creates a filter with a warranty expiration range.
 */
fun TransactionFilter.withWarrantyExpirationRange(start: Long?, end: Long?): TransactionFilter =
    copy(warrantyExpirationStart = start, warrantyExpirationEnd = end)

/**
 * Creates a filter for specific transaction statuses.
 */
fun TransactionFilter.withStatuses(statuses: Collection<TransactionStatus>): TransactionFilter =
    copy(statuses = statuses.toSet())
