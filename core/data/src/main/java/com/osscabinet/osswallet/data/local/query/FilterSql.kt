package com.osscabinet.ossWallet.data.local.query

import com.osscabinet.ossWallet.domain.model.TransactionFilter
import com.osscabinet.ossWallet.domain.util.toSmartRegex
import kotlinx.serialization.json.Json

/**
 * Translates the non-structural parts of a [TransactionFilter] to SQL, in one place, so that the
 * aggregation queries behind cards and the repository's list query agree with each other and with
 * the in-memory `TransactionFilterService.matches`, which is the reference behaviour.
 *
 * Only bindable types go into `args` (String / Long / Int); anything else makes SQLite binding throw.
 */
internal object FilterSql {

    private val json = Json

    /** Regex note/payee criteria can't be expressed in SQL; they are resolved to ids in Kotlin. */
    fun hasRegexCriteria(filter: TransactionFilter): Boolean =
        (filter.isNoteRegex && !filter.queryNote.isNullOrBlank()) ||
                (filter.isPayeeRegex && !filter.queryPayee.isNullOrBlank())

    /** Same test the in-memory filter applies to the regex criteria (invalid regex matches nothing). */
    fun matchesRegexCriteria(filter: TransactionFilter, note: String, payee: String): Boolean {
        val queryNote = filter.queryNote
        if (filter.isNoteRegex && !queryNote.isNullOrBlank()) {
            val ok = runCatching { queryNote.toSmartRegex().containsMatchIn(note) }.getOrDefault(false)
            if (!ok) return false
        }
        val queryPayee = filter.queryPayee
        if (filter.isPayeeRegex && !queryPayee.isNullOrBlank()) {
            val ok = runCatching { queryPayee.toSmartRegex().containsMatchIn(payee) }.getOrDefault(false)
            if (!ok) return false
        }
        return true
    }

    /**
     * Appends category, type, currency, amount, payment method, warranty, tag, text, status and
     * linked-transaction conditions. Timeline and account scoping stay with the callers.
     */
    fun appendCriteria(where: StringBuilder, args: MutableList<Any>, filter: TransactionFilter) {
        // null = unconstrained (skip the clause); non-null emptySet() = matches nothing ("AND 0").
        filter.categoryIds?.let { ids ->
            if (ids.isEmpty()) where.append(" AND 0") else {
                where.append(" AND categoryId IN (${placeholders(ids.size)})")
                args.addAll(ids)
            }
        }
        filter.transactionTypes?.let { types ->
            if (types.isEmpty()) where.append(" AND 0") else {
                where.append(" AND transactionType IN (${placeholders(types.size)})")
                args.addAll(types.map { it.value })
            }
        }
        filter.currencies?.let { currencies ->
            if (currencies.isEmpty()) where.append(" AND 0") else {
                where.append(" AND currency IN (${placeholders(currencies.size)})")
                args.addAll(currencies)
            }
        }

        // Amounts are stored as TEXT; compare numerically on the absolute value (matches the
        // in-memory filter). The bound value is a String because BigDecimal can't be bound.
        filter.minAmount?.let {
            where.append(" AND ABS(CAST(amount AS REAL)) >= CAST(? AS REAL)")
            args.add(it.toPlainString())
        }
        filter.maxAmount?.let {
            where.append(" AND ABS(CAST(amount AS REAL)) <= CAST(? AS REAL)")
            args.add(it.toPlainString())
        }

        filter.paymentMethods?.let { methods ->
            if (methods.isEmpty()) where.append(" AND 0") else {
                where.append(" AND paymentMethod IN (${placeholders(methods.size)})")
                args.addAll(methods.map { it.name })
            }
        }

        when (filter.hasWarranty) {
            true -> where.append(" AND warrantyExpiration IS NOT NULL")
            false -> where.append(" AND warrantyExpiration IS NULL")
            null -> Unit
        }
        filter.warrantyExpirationStart?.let {
            where.append(" AND warrantyExpiration >= ?")
            args.add(it)
        }
        filter.warrantyExpirationEnd?.let {
            where.append(" AND warrantyExpiration <= ?")
            args.add(it)
        }

        // Tags are a JSON array of strings in one column, so an exact tag is its quoted JSON form.
        // instr (not LIKE) keeps it case-sensitive like the in-memory filter and needs no escaping.
        filter.tags?.let { tags ->
            if (tags.isEmpty()) {
                where.append(" AND 0")
            } else {
                val joiner = if (filter.matchAllTags) " AND " else " OR "
                where.append(" AND (")
                where.append(tags.joinToString(joiner) { "instr(tags, ?) > 0" })
                where.append(")")
                tags.forEach { args.add(json.encodeToString(it)) }
            }
        }

        val queryNote = filter.queryNote
        if (!queryNote.isNullOrBlank() && !filter.isNoteRegex) {
            where.append(" AND note LIKE ? ESCAPE '\\'")
            args.add(likeContains(queryNote))
        }
        val queryPayee = filter.queryPayee
        if (!queryPayee.isNullOrBlank() && !filter.isPayeeRegex) {
            where.append(" AND payee LIKE ? ESCAPE '\\'")
            args.add(likeContains(queryPayee))
        }

        filter.statuses?.let { statuses ->
            if (statuses.isEmpty()) where.append(" AND 0") else {
                where.append(" AND status IN (${placeholders(statuses.size)})")
                args.addAll(statuses.map { it.name })
            }
        }

        // Ids are Longs, so they are inlined: no bind-variable limit, no injection surface.
        filter.linkedTransactionIds?.let { ids ->
            if (ids.isEmpty()) where.append(" AND 0") else {
                where.append(" AND id IN (${ids.joinToString(",")})")
            }
        }
    }

    fun appendIdRestriction(where: StringBuilder, ids: Set<Long>?) {
        if (ids == null) return
        if (ids.isEmpty()) where.append(" AND 0") else where.append(" AND id IN (${ids.joinToString(",")})")
    }

    private fun placeholders(count: Int) = List(count) { "?" }.joinToString(",")

    private fun likeContains(text: String): String =
        "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
}
