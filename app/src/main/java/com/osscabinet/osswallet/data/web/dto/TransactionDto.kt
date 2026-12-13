package com.osscabinet.ossWallet.data.web.dto

import kotlinx.serialization.Serializable

@Serializable
data class TransactionDto(
    val id: Long,
    val title: String,
    val amount: Double,
    val currency: String,
    val type: String,
    val categoryId: Long?,
    val categoryName: String?,
    val accountId: String?,
    val accountName: String,
    val targetAccountId: String? = null,
    val targetAccountName: String? = null,
    val targetCurrency: String? = null,
    val transferRate: Double = 1.0,
    val date: Long,
    val note: String? = null,
    val payee: String? = null,
    val tags: List<String> = emptyList(),
    val status: String = "CLEARED",
    val paymentMethod: String? = null,
    val warrantyExpiration: Long? = null,
    val location: String? = null,
    val linkedTransactionIds: List<Long> = emptyList(),
    val isPlanned: Boolean = false,
    val isOverdue: Boolean = false,
    val occurrenceId: String? = null,
    val paymentId: Long? = null,
    // Server's own day-bucket key (same zone TimelineService.getGroupedData uses for grouping),
    // so the web client can match group totals exactly instead of re-deriving a key in the
    // browser's local timezone, which can differ from the server's host-device timezone.
    val groupDateKey: String? = null,
    // Running balance of this row's own (account, currency) ledger, in [currency], immediately
    // before/after it. Only set where a ledger produced the row (e.g. Recent Activities groups).
    val balanceBefore: Double? = null,
    val balanceAfter: Double? = null
)
