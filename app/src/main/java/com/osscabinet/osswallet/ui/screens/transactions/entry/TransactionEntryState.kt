package com.osscabinet.ossWallet.ui.screens.transactions.entry

import com.osscabinet.ossWallet.domain.model.Account
import com.osscabinet.ossWallet.domain.model.AmountEditingSide
import com.osscabinet.ossWallet.domain.model.Category
import com.osscabinet.ossWallet.domain.model.EntryMode
import com.osscabinet.ossWallet.domain.model.PaymentMethod
import com.osscabinet.ossWallet.domain.model.Tag
import com.osscabinet.ossWallet.domain.model.Template
import com.osscabinet.ossWallet.domain.model.Transaction
import com.osscabinet.ossWallet.domain.model.TransactionSide
import com.osscabinet.ossWallet.domain.model.TransactionSplit
import com.osscabinet.ossWallet.domain.model.TransactionStatus
import com.osscabinet.ossWallet.domain.model.dto.TransactionPrefillDTO
import com.osscabinet.ossWallet.domain.model.resolve
import com.osscabinet.ossWallet.domain.service.management.TransactionEntryService
import com.osscabinet.ossWallet.ui.components.entry.EntryField
import com.osscabinet.ossWallet.ui.components.entry.FormSheetState
import java.math.BigDecimal

/**
 * Immutable state holder for transaction entry form.
 * All UI state is centralized here for predictable state management.
 */
data class TransactionEntryState(
    // Core form fields
    val source: TransactionSide = TransactionSide(),
    val destination: TransactionSide = TransactionSide(),
    val activeAmountSide: AmountEditingSide = AmountEditingSide.SOURCE,
    val name: String = "",
    val selectedTags: Set<String> = emptySet(),
    val paymentMethod: PaymentMethod = PaymentMethod.CASH,
    val transactionStatus: TransactionStatus = TransactionStatus.CLEARED,
    val entryMode: EntryMode = EntryMode.EXPENSE,
    val selectedDateMillis: Long = System.currentTimeMillis(),
    val payee: String = "",
    val note: String = "",

    // Warranty
    val isWarrantyEnabled: Boolean = false,
    val warrantyExpirationMillis: Long = System.currentTimeMillis() + 31536000000L, // +1 year

    // Location
    val gpsLocation: String? = null,
    val location: String? = null,

    // Linked transactions
    val linkedTransactionIds: List<Long> = emptyList(),

    // Transfer specific
    val exchangeRate: BigDecimal = BigDecimal.ONE,
    val isRateFixed: Boolean = false,
    // Only meaningful while isRateFixed: true = a specific rate was typed into the exchange
    // rate dialog, and should keep projecting the other leg on edit; false = the plain lock
    // toggle was used (user knows both amounts), so the legs are decoupled and the rate is
    // purely derived for display. See TransactionEntryService.StateUpdateResult.
    val isRatePinned: Boolean = false,

    // Template
    val selectedTemplateName: String? = null,

    // Splitting
    val isSplitMode: Boolean = false,
    val splits: List<TransactionSplit> = emptyList(),

    // Sheet visibility flags
    val showDatePicker: Boolean = false,
    val showCategorySheet: Boolean = false,
    val showAccountSheet: Boolean = false,
    val showTargetAccountSheet: Boolean = false,
    val showExchangeRateDialog: Boolean = false,
    val showTemplateSheet: Boolean = false,
    val showLinkedTransactionSheet: Boolean = false,
    val showTagSheet: Boolean = false,
    val showPaymentMethodSheet: Boolean = false,
    val showStatusSheet: Boolean = false,
    val showWarrantyDatePicker: Boolean = false,
    val showLocationSheet: Boolean = false,
    val showSplitSheet: Boolean = false,
    val showSplitCategorySheet: Int? = null,
    val showSplitNumpad: Int? = null,
    val isNumpadVisible: Boolean = false,
    val showCurrencySheet: Boolean = false,
    val showTargetCurrencySheet: Boolean = false,

    // External data (populated from repositories)
    val categories: List<Category> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val allTags: List<Tag> = emptyList(),
    val templates: List<Template> = emptyList(),
    val allPayees: List<String> = emptyList(),
    val allNotes: List<String> = emptyList(),
    val exchangeRates: Map<String, BigDecimal> = emptyMap(),
    val mapsAccessEnabled: Boolean = false,
    val shortlistedCurrencies: List<String> = emptyList(),
    val fullProviderCurrencies: List<String> = emptyList(),

    // Edit mode data
    val transactionId: Long? = null,
    val existingTransaction: Transaction? = null,
    val linkedTxs: List<Transaction> = emptyList(),
    val prefillDto: TransactionPrefillDTO? = null,

    // Navigation
    val isEditMode: Boolean = false,
    val navTriggered: Boolean = false,
    val isSaving: Boolean = false,

    // Opening-balance uniqueness: the existing row this one would collide with (shown as a prompt),
    // and the row the user agreed to replace.
    val initialBalanceConflict: Transaction? = null,
    val replaceInitialBalanceId: Long? = null,

    // Profile configuration
    val baseCurrency: String = ""
) {
    val sheetState: FormSheetState
        get() = FormSheetState(
            showAccount = showAccountSheet,
            showTargetAccount = showTargetAccountSheet,
            showCategory = showCategorySheet,
            showPaymentMethod = showPaymentMethodSheet,
            showStatus = showStatusSheet,
            showTag = showTagSheet,
            showCurrency = showCurrencySheet,
            showTargetCurrency = showTargetCurrencySheet,
            showExchangeRate = showExchangeRateDialog,
            showDate = showDatePicker,
            showWarrantyDate = showWarrantyDatePicker,
            showLocation = showLocationSheet,
            showLinkedTransaction = showLinkedTransactionSheet,
            isNumpadVisible = isNumpadVisible,
            activeAmountSide = activeAmountSide
        )

    // Legacy mapping for UI and logic compatibility
    val amount: String get() = source.amount
    val targetAmount: String get() = destination.amount
    val selectedCategoryId: Long get() = source.categoryId
    val selectedAccount: Account? get() = source.account.resolve(accounts)
    val selectedCurrency: String get() = source.currency
    val targetAccount: Account? get() = destination.account.resolve(accounts)
    val targetCurrency: String get() = destination.currency
    val selectedCategory: Category? get() = categories.find { it.id == selectedCategoryId }
    val linkedTransactionIdSet: Set<Long> get() = linkedTransactionIds.toHashSet()

    val isIncome: Boolean get() = entryMode == EntryMode.INCOME
    val isExpense: Boolean get() = entryMode == EntryMode.EXPENSE
    val isTransfer: Boolean get() = entryMode == EntryMode.TRANSFER

    val displayLinkedTxs: List<Transaction>
        get() = linkedTxs.sortedByDescending { it.timestamp }

    val amountValue: BigDecimal
        get() = source.amountValue

    val errors: Set<EntryField>
        get() = buildSet {
            if (amountValue < BigDecimal.ZERO) add(EntryField.AMOUNT)

            // Account validation
            val accountResult = TransactionEntryService.validateAccountSelection(
                entryMode = entryMode,
                source = source.account,
                target = destination.account
            )
            if (!accountResult.isSourceValid) add(EntryField.ACCOUNT)
            if (!accountResult.isTargetValid) add(EntryField.TARGET_ACCOUNT)

            // Category validation
            if (!isSplitMode && selectedCategoryId <= 0) add(EntryField.CATEGORY)

            // Split validation
            if (isSplitMode) {
                val totalSplitAmount =
                    splits.sumOf { it.amount.toBigDecimalOrNull() ?: BigDecimal.ZERO }
                if (totalSplitAmount != amountValue) add(EntryField.AMOUNT)
                if (splits.any { it.categoryId == null }) add(EntryField.CATEGORY)
            }
        }

    val hasError: Boolean get() = errors.isNotEmpty()

    val canSave: Boolean
        get() = !hasError && !navTriggered

    fun hasError(field: EntryField) = errors.contains(field)

    /**
     * Map to unified logic structure.
     */
    fun toUpdateResult() = TransactionEntryService.StateUpdateResult(
        source = source,
        destination = destination,
        entryMode = entryMode,
        exchangeRate = exchangeRate,
        isRateFixed = isRateFixed,
        pinRateOnEdit = isRatePinned
    )

    /**
     * Update from unified logic result.
     */
    fun applyUpdate(result: TransactionEntryService.StateUpdateResult) = copy(
        source = result.source,
        destination = result.destination,
        entryMode = result.entryMode,
        exchangeRate = result.exchangeRate,
        isRateFixed = result.isRateFixed,
        isRatePinned = result.pinRateOnEdit
    )
}
