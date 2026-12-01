package com.osscabinet.ossWallet.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.osscabinet.ossWallet.domain.model.PaymentMethod
import com.osscabinet.ossWallet.domain.model.TransactionStatus
import com.osscabinet.ossWallet.domain.model.TransactionType
import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import java.math.BigDecimal

@Entity(
    tableName = "transaction_filters",
    indices = [Index(value = ["profileId"])]
)
data class FilterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val timelineRange: TimelineRange = TimelineRange.AllTime(),
    val queryNote: String? = null,
    val isNoteRegex: Boolean = false,
    val queryPayee: String? = null,
    val isPayeeRegex: Boolean = false,
    val categoryIds: Set<Long>? = null,
    val accountIds: Set<String>? = null,
    val startDate: Long? = null,
    val endDate: Long? = null,
    val paymentMethods: Set<PaymentMethod>? = null,
    val hasWarranty: Boolean? = null,
    val warrantyExpirationStart: Long? = null,
    val warrantyExpirationEnd: Long? = null,
    val minAmount: BigDecimal? = null,
    val maxAmount: BigDecimal? = null,
    val transactionTypes: Set<TransactionType>? = null,
    val currencies: Set<String>? = null,
    val statuses: Set<TransactionStatus>? = null,
    val linkedTransactionIds: Set<Long>? = null,
    val tags: Set<String>? = null,
    val matchAllTags: Boolean = true,
    @ColumnInfo(defaultValue = "1")
    val profileId: Int = 1
)
