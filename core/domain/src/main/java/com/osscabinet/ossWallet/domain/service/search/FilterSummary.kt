package com.osscabinet.ossWallet.domain.service.search

import com.osscabinet.ossWallet.domain.model.TransactionFilter

/** A one-line description of what a saved filter selects, for lists ("This Month · Expenses · #holiday · over 100"). */
object FilterSummary {
    fun describe(f: TransactionFilter): String = parts(f).joinToString(" · ")

    /** The same description as separate pieces, for showing as chips. */
    fun parts(f: TransactionFilter): List<String> = buildList {
        add(f.timelineRange.toDisplayString())
        if (!f.transactionTypes.isNullOrEmpty()) add(f.transactionTypes.joinToString("/") { it.displayName })
        if (!f.accountIds.isNullOrEmpty()) add(count(f.accountIds.size, "account"))
        if (!f.categoryIds.isNullOrEmpty()) add(count(f.categoryIds.size, "category", "categories"))
        if (!f.tags.isNullOrEmpty()) add(f.tags.sorted().joinToString(if (f.matchAllTags) " + " else " or ") { "#$it" })
        f.queryNote?.takeIf { it.isNotBlank() }?.let { add("note “$it”") }
        f.queryPayee?.takeIf { it.isNotBlank() }?.let { add("payee “$it”") }
        when {
            f.minAmount != null && f.maxAmount != null -> add("${f.minAmount!!.stripTrailingZeros().toPlainString()}–${f.maxAmount!!.stripTrailingZeros().toPlainString()}")
            f.minAmount != null -> add("over ${f.minAmount!!.stripTrailingZeros().toPlainString()}")
            f.maxAmount != null -> add("under ${f.maxAmount!!.stripTrailingZeros().toPlainString()}")
        }
        if (!f.currencies.isNullOrEmpty()) add(f.currencies.sorted().joinToString("/"))
        if (!f.statuses.isNullOrEmpty()) add(f.statuses.joinToString("/") { it.displayName })
        if (!f.paymentMethods.isNullOrEmpty()) add(count(f.paymentMethods.size, "payment method"))
    }

    private fun count(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "$n $many"
}
