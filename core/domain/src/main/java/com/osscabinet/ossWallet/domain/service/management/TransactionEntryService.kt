package com.osscabinet.ossWallet.domain.service.management

import com.osscabinet.ossWallet.domain.model.AccountRef
import com.osscabinet.ossWallet.domain.model.AmountEditingSide
import com.osscabinet.ossWallet.domain.model.Category
import com.osscabinet.ossWallet.domain.model.EntryMode
import com.osscabinet.ossWallet.domain.model.PaymentMethod
import com.osscabinet.ossWallet.domain.model.Template
import com.osscabinet.ossWallet.domain.model.TransactionSide
import com.osscabinet.ossWallet.domain.model.TransactionStatus
import com.osscabinet.ossWallet.domain.model.dto.TransactionRequest
import com.osscabinet.ossWallet.domain.model.isOutside
import com.osscabinet.ossWallet.domain.model.resolve
import com.osscabinet.ossWallet.domain.model.toDbTransferSide
import com.osscabinet.ossWallet.domain.service.currency.CurrencyService
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Domain service to handle complex state transitions and calculations for transaction entry.
 * Centralizes the business logic used by both full Entry screens and Quick Add sheets.
 */
object TransactionEntryService {

    data class TypeTransitionResult(
        val newMode: EntryMode,
        val source: TransactionSide,
        val destination: TransactionSide,
        val isSplitModeAllowed: Boolean
    )

    /**
     * Rules for switching modes:
     * - Idempotency: If newMode == oldMode, return current state.
     * - Expense -> Transfer: Original account stays as SOURCE (Giver).
     * - Income -> Transfer: Original account moves to DESTINATION (Receiver).
     * - Transfer -> Normal: Revert to single side based on which side holds a managed account.
     * - Income <-> Expense: Reset category to SYSTEM_UNKNOWN.
     */
    fun transitionType(
        oldMode: EntryMode,
        newMode: EntryMode,
        currentSource: TransactionSide,
        currentDestination: TransactionSide,
        isSplitMode: Boolean
    ): TypeTransitionResult {
        // 1. Idempotency: Prevent state reset when clicking the already-active type
        if (oldMode == newMode) {
            return TypeTransitionResult(newMode, currentSource, currentDestination, isSplitMode)
        }

        val isTransferToNormal = oldMode == EntryMode.TRANSFER && newMode != EntryMode.TRANSFER

        // Determine the "Primary" account from the user's perspective.
        val primarySide = if (isTransferToNormal) {
            when (newMode) {
                EntryMode.INCOME -> {
                    // INCOME is positive impact. In a transfer, the Target side (destination) was receiving.
                    if (currentDestination.account is AccountRef.Wallet) currentDestination else currentSource
                }

                else -> {
                    // EXPENSE is negative impact. In a transfer, the Source side was giving.
                    if (currentSource.account is AccountRef.Wallet) currentSource else currentDestination
                }
            }
        } else {
            currentSource
        }

        // When transitioning into a transfer, the "other" side defaults to Outside Wallet
        // iff the primary side already names a real wallet, otherwise it stays Unselected
        // so the user must pick something.
        val otherSideRef: AccountRef = if (primarySide.account is AccountRef.Wallet) {
            AccountRef.Outside
        } else {
            AccountRef.Unselected
        }

        val newSource: TransactionSide
        val newDestination: TransactionSide

        when (newMode) {
            EntryMode.TRANSFER -> {
                if (oldMode == EntryMode.INCOME) {
                    // Income account was receiving money → moves to Target (Receiver).
                    // We keep the amount on the new Source side for consistency in editing.
                    newSource = TransactionSide(
                        account = otherSideRef,
                        categoryId = Category.SYSTEM_TRANSFER,
                        amount = primarySide.amount,
                        currency = primarySide.currency
                    )
                    newDestination = primarySide.copy(
                        categoryId = Category.SYSTEM_TRANSFER,
                        amount = "0"
                    )
                } else {
                    // Expense account was giving money → remains the Source.
                    newSource = primarySide.copy(
                        categoryId = Category.SYSTEM_TRANSFER,
                        amount = if (primarySide.amount.isEmpty()) "0" else primarySide.amountValue.abs()
                            .stripTrailingZeros().toPlainString()
                    )
                    newDestination = TransactionSide(
                        account = otherSideRef,
                        categoryId = Category.SYSTEM_TRANSFER,
                        amount = "0",
                        currency = primarySide.currency
                    )
                }
            }

            else -> {
                // Moving between Income/Expense or from Transfer to Normal.
                // Reset category if switching natures or leaving Transfer.
                val needsCategoryReset = isTransferToNormal || oldMode != newMode

                newSource = primarySide.copy(
                    amount = if (primarySide.amount.isEmpty()) "" else primarySide.amountValue.abs()
                        .stripTrailingZeros().toPlainString(),
                    categoryId = if (needsCategoryReset) Category.SYSTEM_UNKNOWN else primarySide.categoryId
                )
                newDestination = TransactionSide()
            }
        }

        return TypeTransitionResult(
            newMode = newMode,
            source = newSource,
            destination = newDestination,
            isSplitModeAllowed = newMode != EntryMode.TRANSFER && isSplitMode
        )
    }

    /**
     * Resolves the correct currency for a transaction side after an account change.
     * Implementation of the smart fallback chain:
     * 1. Account's native currency (if managed wallet).
     * 2. Current inherited currency (if external).
     * 3. System base currency.
     */
    fun resolveSideCurrency(
        account: AccountRef,
        accountCurrency: String?,
        currentCurrency: String,
        baseCurrency: String
    ): String {
        return if (account.isOutside) {
            currentCurrency.ifBlank { baseCurrency }
        } else {
            accountCurrency?.ifBlank { null } ?: currentCurrency.ifBlank { baseCurrency }
        }
    }

    /**
     * Recalculates the destination amount based on the source amount and exchange rate.
     */
    fun calculateTargetAmount(
        sourceAmount: BigDecimal,
        rate: BigDecimal
    ): String {
        return calculateTargetAmountValue(sourceAmount, rate)
            .stripTrailingZeros()
            .toPlainString()
    }

    fun calculateTargetAmountValue(
        sourceAmount: BigDecimal,
        rate: BigDecimal
    ): BigDecimal {
        return sourceAmount.multiply(rate)
            .setScale(CurrencyService.precision, RoundingMode.HALF_UP)
    }

    /**
     * Recalculates the source amount based on the destination amount and exchange rate.
     */
    fun calculateSourceAmount(
        targetAmount: BigDecimal,
        rate: BigDecimal
    ): String {
        return calculateSourceAmountValue(targetAmount, rate)
            .stripTrailingZeros()
            .toPlainString()
    }

    fun calculateSourceAmountValue(
        targetAmount: BigDecimal,
        rate: BigDecimal
    ): BigDecimal {
        return if (rate.signum() != 0) {
            targetAmount.divide(rate, CurrencyService.precision, RoundingMode.HALF_UP)
        } else {
            BigDecimal.ZERO
        }
    }

    /**
     * Fetches the market exchange rate for a currency pair.
     */
    fun getMarketRate(
        fromCurrency: String,
        toCurrency: String,
        exchangeRates: ExchangeRateSnapshot
    ): BigDecimal {
        if (fromCurrency.isBlank() || toCurrency.isBlank()) return BigDecimal.ONE
        return CurrencyService.convertAmount(
            amount = BigDecimal.ONE,
            fromCurrency = fromCurrency,
            toCurrency = toCurrency,
            exchangeRates = exchangeRates,
            precision = 8
        )
    }

    /**
     * Returns the absolute magnitude of the amount for a TransactionRequest.
     * Note: TransactionRequest is magnitude-based; the manager
     * handles database-specific signing (negative for outflows) automatically.
     */
    fun getMagnitude(amount: BigDecimal): BigDecimal {
        return amount.abs()
    }

    /**
     * Unified transfer rate calculation.
     */
    fun calculateTransferRate(
        sourceAmount: BigDecimal,
        targetAmount: BigDecimal
    ): BigDecimal {
        if (sourceAmount.compareTo(BigDecimal.ZERO) == 0) return BigDecimal.ONE
        return targetAmount.divide(sourceAmount, 8, RoundingMode.HALF_UP).stripTrailingZeros()
    }

    /**
     * Unified builder for TransactionRequest.
     * Centralizes currency fallback, signed amounts, and transfer rate calculation.
     */
    fun createRequest(
        name: String,
        amount: BigDecimal,
        entryMode: EntryMode,
        sourceAccount: AccountRef,
        sourceCurrency: String,
        targetAccount: AccountRef = AccountRef.Outside,
        targetCurrency: String = "",
        categoryId: Long,
        note: String = "",
        payee: String = "",
        tags: Set<String> = emptySet(),
        status: TransactionStatus = TransactionStatus.CLEARED,
        targetAmountOverride: BigDecimal? = null,
        exchangeRates: ExchangeRateSnapshot,
        accounts: List<com.osscabinet.ossWallet.domain.model.Account>,
        baseCurrency: String,
        timestamp: Long = System.currentTimeMillis()
    ): TransactionRequest {
        val account = sourceAccount.resolve(accounts)
        val toAccount = targetAccount.resolve(accounts)

        val finalSourceCurrency = sourceCurrency.ifBlank { account?.currencyCode ?: baseCurrency }
        val finalTargetCurrency = targetCurrency.ifBlank { toAccount?.currencyCode ?: "" }

        val transferRate = if (entryMode == EntryMode.TRANSFER) {
            val destAmount = targetAmountOverride ?: getMarketRate(
                fromCurrency = finalSourceCurrency,
                toCurrency = finalTargetCurrency,
                exchangeRates = exchangeRates
            ).multiply(amount)

            calculateTransferRate(amount, destAmount)
        } else {
            BigDecimal.ONE
        }

        return TransactionRequest(
            name = name,
            amount = getMagnitude(amount),
            entryMode = entryMode,
            accountId = sourceAccount.toDbTransferSide(),
            currency = finalSourceCurrency,
            targetAccountId = targetAccount.toDbTransferSide(),
            targetCurrency = finalTargetCurrency.ifBlank { null },
            categoryId = categoryId,
            note = note,
            payee = payee,
            status = status,
            tags = tags,
            transferRate = transferRate,
            timestamp = timestamp
        )
    }

    /**
     * Unified logic for mapping a prefill (Template/Transaction) to the entry state.
     */
    data class PrefillResult(
        val account: AccountRef,
        val targetAccount: AccountRef,
        val currency: String,
        val targetCurrency: String,
        val amount: BigDecimal,
        val categoryId: Long,
        val entryMode: EntryMode,
        val note: String,
        val payee: String,
        val tags: Set<String>
    )

    fun resolvePrefill(
        entryMode: EntryMode,
        accountId: String?,
        targetAccountId: String?,
        currency: String,
        targetCurrency: String?,
        amount: BigDecimal,
        categoryId: Long,
        note: String?,
        payee: String?,
        tags: Set<String>?,
        accounts: List<com.osscabinet.ossWallet.domain.model.Account>
    ): PrefillResult {
        val sourceRef = accountId?.takeIf { it.isNotBlank() }?.let { AccountRef.fromStored(it) }
            ?: if (entryMode == EntryMode.TRANSFER) AccountRef.Outside else AccountRef.Unselected
        val targetRef =
            targetAccountId?.takeIf { it.isNotBlank() }?.let { AccountRef.fromStored(it) }
                ?: if (entryMode == EntryMode.TRANSFER) AccountRef.Outside else AccountRef.Unselected

        val sourceAcc = sourceRef.resolve(accounts)
        val targetAcc = targetRef.resolve(accounts)

        return PrefillResult(
            account = sourceRef,
            targetAccount = targetRef,
            currency = sourceAcc?.currencyCode ?: currency,
            targetCurrency = targetAcc?.currencyCode ?: targetCurrency ?: "",
            amount = amount.abs(),
            categoryId = categoryId,
            entryMode = entryMode,
            note = note ?: "",
            payee = payee ?: "",
            tags = tags ?: emptySet()
        )
    }

    /**
     * Validates that at least one side of a transfer is a managed wallet,
     * and both sides are selected.
     */
    fun validateTransferAccounts(
        source: AccountRef,
        destination: AccountRef
    ): Boolean {
        if (source is AccountRef.Unselected || destination is AccountRef.Unselected) return false
        // Block Outside -> Outside
        if (source.isOutside && destination.isOutside) return false
        return true
    }

    /**
     * Validates that a managed account is selected for normal transactions.
     */
    fun validateNormalAccount(account: AccountRef): Boolean {
        return account is AccountRef.Wallet
    }

    data class AccountValidationResult(
        val isSourceValid: Boolean,
        val isTargetValid: Boolean
    ) {
        val isValid: Boolean get() = isSourceValid && isTargetValid
    }

    /**
     * Intelligent account/currency swap for transfers.
     */
    fun swapAccounts(
        source: TransactionSide,
        destination: TransactionSide,
        transferRate: BigDecimal
    ): Triple<TransactionSide, TransactionSide, BigDecimal> {
        val newRate = if (transferRate.signum() != 0)
            BigDecimal.ONE.divide(transferRate, 8, RoundingMode.HALF_UP).stripTrailingZeros()
        else BigDecimal.ONE

        return Triple(
            destination.copy(categoryId = source.categoryId),
            source.copy(categoryId = destination.categoryId),
            newRate
        )
    }

    /**
     * Shared result for state-updating logic.
     *
     * [isRateFixed] alone is ambiguous between two different user intents once locked:
     * - Decoupled (the default when locked via the plain toggle, [pinRateOnEdit] = false):
     *   the user already knows both leg amounts (e.g. from a receipt) and wants to type each
     *   independently; the displayed rate is just derived from whatever the two amounts are.
     * - Rate-pinned ([pinRateOnEdit] = true, set when a custom rate is typed into the exchange
     *   rate dialog): the user knows the exact rate and wants it kept constant, so editing
     *   either leg should recompute the other leg from that rate - not freeze it.
     */
    data class StateUpdateResult(
        val source: TransactionSide,
        val destination: TransactionSide,
        val entryMode: EntryMode,
        val exchangeRate: BigDecimal,
        val isRateFixed: Boolean,
        val pinRateOnEdit: Boolean = false
    )

    /**
     * Unified logic for updating source amount. Handles type transitions for negative inputs
     * and multi-leg synchronization for transfers.
     */
    fun handleAmountChange(
        amountStr: String,
        currentState: StateUpdateResult,
        exchangeRates: ExchangeRateSnapshot,
        isSplitMode: Boolean = false
    ): StateUpdateResult {
        val inputAmount = amountStr.toBigDecimalOrNull() ?: BigDecimal.ZERO

        if (inputAmount < BigDecimal.ZERO) {
            if (currentState.entryMode == EntryMode.TRANSFER) {
                val absStr = inputAmount.abs().stripTrailingZeros().toPlainString()
                return handleAmountChange(absStr, currentState, exchangeRates, isSplitMode)
            }
            val transition = transitionType(
                oldMode = currentState.entryMode,
                newMode = if (currentState.entryMode == EntryMode.INCOME) EntryMode.EXPENSE else EntryMode.INCOME,
                currentSource = currentState.source.copy(
                    amount = inputAmount.abs().stripTrailingZeros().toPlainString()
                ),
                currentDestination = currentState.destination,
                isSplitMode = isSplitMode
            )
            return currentState.copy(
                entryMode = transition.newMode,
                source = transition.source,
                destination = transition.destination
            )
        }

        if (currentState.entryMode != EntryMode.TRANSFER) {
            return currentState.copy(source = currentState.source.copy(amount = amountStr))
        }

        // Clearing one leg clears the other: a blank field means "nothing entered yet",
        // not "zero", so there is nothing to project a counterpart amount from.
        if (amountStr.isBlank()) {
            return clearedTransferState(currentState, activeSide = AmountEditingSide.SOURCE, rawInput = amountStr)
        }

        val sync = syncTransferState(
            sourceAmount = inputAmount,
            targetAmount = currentState.destination.amountValue,
            sourceCurrency = currentState.source.currency,
            targetCurrency = currentState.destination.currency,
            isFixed = currentState.isRateFixed,
            activeSide = AmountEditingSide.SOURCE,
            exchangeRates = exchangeRates,
            pinnedRate = if (currentState.pinRateOnEdit) currentState.exchangeRate else null
        )

        return currentState.copy(
            source = currentState.source.copy(
                amount = sync.sourceAmount.stripTrailingZeros().toPlainString()
            ),
            destination = currentState.destination.copy(
                amount = sync.targetAmount.stripTrailingZeros().toPlainString()
            ),
            exchangeRate = if (!currentState.isRateFixed || inputAmount.signum() != 0) sync.impliedRate else currentState.exchangeRate
        )
    }

    /**
     * Unified logic for updating target amount in transfers.
     */
    fun handleTargetAmountChange(
        amountStr: String,
        currentState: StateUpdateResult,
        exchangeRates: ExchangeRateSnapshot
    ): StateUpdateResult {
        if (amountStr.isBlank()) {
            return clearedTransferState(currentState, activeSide = AmountEditingSide.TARGET, rawInput = amountStr)
        }

        val inputAmount = (amountStr.toBigDecimalOrNull() ?: BigDecimal.ZERO).abs()
        val sync = syncTransferState(
            sourceAmount = currentState.source.amountValue,
            targetAmount = inputAmount,
            sourceCurrency = currentState.source.currency,
            targetCurrency = currentState.destination.currency,
            isFixed = currentState.isRateFixed,
            activeSide = AmountEditingSide.TARGET,
            exchangeRates = exchangeRates,
            pinnedRate = if (currentState.pinRateOnEdit) currentState.exchangeRate else null
        )

        return currentState.copy(
            source = currentState.source.copy(
                amount = sync.sourceAmount.stripTrailingZeros().toPlainString()
            ),
            destination = currentState.destination.copy(
                amount = sync.targetAmount.stripTrailingZeros().toPlainString()
            ),
            exchangeRate = if (!currentState.isRateFixed || inputAmount.signum() != 0) sync.impliedRate else currentState.exchangeRate
        )
    }

    /**
     * Standardised account selection logic with currency resolution and transfer enforcement.
     *
     * A manually fixed rate only makes sense for the currency pair it was set against, so any
     * account selection that changes either leg's currency clears [StateUpdateResult.isRateFixed]
     * — the caller is expected to follow up with a live rate refetch.
     */
    fun handleAccountSelection(
        accountId: String?,
        isSource: Boolean,
        currentState: StateUpdateResult,
        accounts: List<com.osscabinet.ossWallet.domain.model.Account>,
        baseCurrency: String
    ): StateUpdateResult {
        val account = accounts.find { it.id == accountId }
        val newRef = accountId?.let { AccountRef.fromStored(it) } ?: AccountRef.Unselected

        val updated = if (isSource) {
            val newCurrency = resolveSideCurrency(
                account = newRef,
                accountCurrency = account?.currencyCode,
                currentCurrency = currentState.source.currency,
                baseCurrency = baseCurrency
            )
            val isTransfer = currentState.entryMode == EntryMode.TRANSFER
            val destIsUnselected = currentState.destination.account is AccountRef.Unselected
            val (finalTargetAccount, finalTargetCurrency) = when {
                // Wallet selected as source in TRANSFER mode with no destination yet → auto-promote to Outside
                isTransfer && newRef is AccountRef.Wallet && destIsUnselected ->
                    AccountRef.Outside to newCurrency
                // Source currency changed and destination is Outside → sync destination currency
                isTransfer && !newRef.isOutside && currentState.destination.account.isOutside ->
                    currentState.destination.account to newCurrency

                else ->
                    currentState.destination.account to currentState.destination.currency
            }

            currentState.copy(
                source = currentState.source.copy(account = newRef, currency = newCurrency),
                destination = currentState.destination.copy(
                    account = finalTargetAccount,
                    currency = finalTargetCurrency
                )
            )
        } else {
            val isTransfer = currentState.entryMode == EntryMode.TRANSFER
            val sourceIsWallet = currentState.source.account is AccountRef.Wallet
            // When destination becomes Outside in TRANSFER mode and source is already a Wallet,
            // inherit source currency so the Outside leg stays in sync.
            val newCurrency = if (isTransfer && newRef.isOutside && sourceIsWallet) {
                currentState.source.currency
            } else {
                resolveSideCurrency(
                    account = newRef,
                    accountCurrency = account?.currencyCode,
                    currentCurrency = currentState.destination.currency,
                    baseCurrency = baseCurrency
                )
            }
            val finalSourceCurrency =
                if (isTransfer && !newRef.isOutside && currentState.source.account.isOutside) {
                    newCurrency
                } else currentState.source.currency

            currentState.copy(
                destination = currentState.destination.copy(
                    account = newRef,
                    currency = newCurrency
                ),
                source = currentState.source.copy(currency = finalSourceCurrency)
            )
        }

        return clearRateLockIfCurrencyChanged(currentState, updated)
    }

    /**
     * Shared guard for every account/currency-selection path (this service's own
     * [handleAccountSelection] and any caller with its own account-resolution logic, e.g.
     * QuickAdd's `updateAccount`): a manually fixed rate only makes sense for the currency
     * pair it was set against, so clear [StateUpdateResult.isRateFixed] whenever either leg's
     * currency actually changed between [before] and [after].
     */
    fun clearRateLockIfCurrencyChanged(
        before: StateUpdateResult,
        after: StateUpdateResult
    ): StateUpdateResult {
        val currencyChanged = after.source.currency != before.source.currency ||
            after.destination.currency != before.destination.currency
        return if (currencyChanged) after.copy(isRateFixed = false, pinRateOnEdit = false) else after
    }

    /**
     * Shared result for a field the user cleared: the counterpart leg is cleared too, since there
     * is no amount left to project a conversion from.
     */
    private fun clearedTransferState(
        currentState: StateUpdateResult,
        activeSide: AmountEditingSide,
        rawInput: String
    ): StateUpdateResult = if (activeSide == AmountEditingSide.SOURCE) {
        currentState.copy(
            source = currentState.source.copy(amount = rawInput),
            destination = currentState.destination.copy(amount = "")
        )
    } else {
        currentState.copy(
            source = currentState.source.copy(amount = ""),
            destination = currentState.destination.copy(amount = rawInput)
        )
    }

    /**
     * Standardised result for dynamic transfer state updates.
     */
    data class TransferSyncResult(
        val sourceAmount: BigDecimal,
        val targetAmount: BigDecimal,
        val impliedRate: BigDecimal
    )

    /**
     * Centralized synchronization logic for transfer legs.
     * Resolves the linked values of a transfer when one component (amount, currency, mode) changes.
     */
    fun syncTransferState(
        sourceAmount: BigDecimal,
        targetAmount: BigDecimal,
        sourceCurrency: String,
        targetCurrency: String,
        isFixed: Boolean,
        activeSide: AmountEditingSide,
        exchangeRates: ExchangeRateSnapshot,
        pinnedRate: BigDecimal? = null
    ): TransferSyncResult {
        val marketRate = getMarketRate(sourceCurrency, targetCurrency, exchangeRates)

        return if (pinnedRate != null) {
            // RATE-PINNED MODE: same projection as AUTO, but against the user's pinned rate
            // instead of the live market rate - the rate stays constant across edits.
            if (activeSide == AmountEditingSide.TARGET) {
                TransferSyncResult(
                    sourceAmount = calculateSourceAmountValue(targetAmount, pinnedRate),
                    targetAmount = targetAmount,
                    impliedRate = pinnedRate
                )
            } else {
                TransferSyncResult(
                    sourceAmount = sourceAmount,
                    targetAmount = calculateTargetAmountValue(sourceAmount, pinnedRate),
                    impliedRate = pinnedRate
                )
            }
        } else if (isFixed) {
            // DECOUPLED MODE: amounts are independently editable. Implied rate is calculated
            // from current amounts, purely for display.
            val implied = if (sourceAmount.signum() != 0) {
                targetAmount.divide(sourceAmount, 8, RoundingMode.HALF_UP).stripTrailingZeros()
            } else BigDecimal.ONE

            TransferSyncResult(sourceAmount, targetAmount, implied)
        } else {
            // AUTO MODE: Target is projected from Source (or vice-versa) using market rate.
            if (activeSide == AmountEditingSide.TARGET) {
                TransferSyncResult(
                    sourceAmount = calculateSourceAmountValue(targetAmount, marketRate),
                    targetAmount = targetAmount,
                    impliedRate = marketRate
                )
            } else {
                TransferSyncResult(
                    sourceAmount = sourceAmount,
                    targetAmount = calculateTargetAmountValue(sourceAmount, marketRate),
                    impliedRate = marketRate
                )
            }
        }
    }

    /**
     * Unified validation for account selection across all entry forms.
     */
    fun validateAccountSelection(
        entryMode: EntryMode,
        source: AccountRef,
        target: AccountRef
    ): AccountValidationResult {
        return if (entryMode == EntryMode.TRANSFER) {
            val transferValid = validateTransferAccounts(source, target)
            if (!transferValid) {
                val bothOutside = source.isOutside && target.isOutside
                val sourceInvalid = source is AccountRef.Unselected || bothOutside
                val targetInvalid = target is AccountRef.Unselected || bothOutside
                AccountValidationResult(!sourceInvalid, !targetInvalid)
            } else {
                AccountValidationResult(true, true)
            }
        } else {
            AccountValidationResult(validateNormalAccount(source), true)
        }
    }

    /**
     * Centralized logic to update source/target amounts based on exchange rate.
     */
    fun updateAmounts(
        source: TransactionSide,
        destination: TransactionSide,
        rate: BigDecimal,
        updateSource: Boolean = false // If true, target is master; if false, source is master
    ): Pair<TransactionSide, TransactionSide> {
        return if (updateSource) {
            // Guard: only update the source side if the exchange rate is non-zero.
            // If the rate is zero (e.g., fallback on error), we avoid destructive recalculation.
            if (rate.signum() != 0) {
                val newSourceAmt = calculateSourceAmount(destination.amountValue, rate)
                source.copy(amount = newSourceAmt) to destination
            } else {
                source to destination
            }
        } else {
            val newTargetAmt = calculateTargetAmount(source.amountValue, rate)
            source to destination.copy(amount = newTargetAmt)
        }
    }

    /**
     * The fields a PlannedPayment's linked Template is kept in sync with whenever the payment
     * is created or edited — see [com.osscabinet.ossWallet.domain.service.management.PlannedPaymentConfirmer]'s
     * `template?.x ?: payment.x` precedence, which is why a stale Template silently wins over a
     * freshly edited PlannedPayment if these two are ever allowed to drift apart.
     *
     * Every caller (the web API's create/update routes, and the app's own
     * PlannedPaymentEntryViewModel.saveLinkedTemplate) builds one of these from whatever shape
     * it has on hand (a request DTO, a domain PlannedPayment, or ViewModel state) and passes it
     * to [newTemplateFrom] or [applyTemplateFields] — the one place the actual Template field
     * list lives, so a future field can't be added to one caller and missed by the others.
     */
    data class TemplateFieldValues(
        val name: String,
        val amount: BigDecimal,
        val currency: String,
        val entryMode: EntryMode,
        val categoryId: Long,
        val accountId: String?,
        val targetAccountId: String?,
        val targetCurrency: String?,
        val transferRate: BigDecimal,
        val isRateFixed: Boolean,
        val note: String?,
        val payee: String?,
        val location: String?,
        val gpsLocation: String?,
        val warrantyExpiration: Long?,
        val transactionStatus: TransactionStatus,
        val paymentMethod: PaymentMethod?,
        val tags: Set<String>
    )

    /** Builds a brand-new Template from [fields] (the create path, before it has an id). */
    fun newTemplateFrom(fields: TemplateFieldValues, profileId: Int): Template = Template(
        name = fields.name,
        categoryId = fields.categoryId,
        amount = fields.amount,
        entryMode = fields.entryMode,
        accountId = fields.accountId,
        targetAccountId = fields.targetAccountId,
        targetCurrency = fields.targetCurrency,
        transferRate = fields.transferRate,
        isRateFixed = fields.isRateFixed,
        note = fields.note,
        payee = fields.payee,
        location = fields.location,
        gpsLocation = fields.gpsLocation,
        warrantyExpiration = fields.warrantyExpiration,
        transactionStatus = fields.transactionStatus,
        paymentMethod = fields.paymentMethod,
        currency = fields.currency,
        tags = fields.tags,
        profileId = profileId
    )

    /**
     * Applies [fields] onto an existing [template], preserving everything [TemplateFieldValues]
     * doesn't cover (id, icon, colorHex, isStarred, displayOrder, profileId).
     */
    fun applyTemplateFields(template: Template, fields: TemplateFieldValues): Template = template.copy(
        name = fields.name,
        categoryId = fields.categoryId,
        amount = fields.amount,
        entryMode = fields.entryMode,
        accountId = fields.accountId,
        targetAccountId = fields.targetAccountId,
        targetCurrency = fields.targetCurrency,
        transferRate = fields.transferRate,
        isRateFixed = fields.isRateFixed,
        note = fields.note,
        payee = fields.payee,
        location = fields.location,
        gpsLocation = fields.gpsLocation,
        warrantyExpiration = fields.warrantyExpiration,
        transactionStatus = fields.transactionStatus,
        paymentMethod = fields.paymentMethod,
        currency = fields.currency,
        tags = fields.tags
    )

    /**
     * True when a Template a PlannedPayment is about to be saved against is also referenced by
     * at least one *other* PlannedPayment, meaning the save must clone the Template (copy-on-write)
     * instead of editing it in place — editing it directly would silently change what every other
     * payment sharing it confirms to, via [applyTemplateFields]/[PlannedPaymentConfirmer]'s
     * `template?.x ?: payment.x` precedence.
     *
     * [totalUsageCount] is a raw count of PlannedPayments referencing the template's id.
     * [currentPaymentAlreadyCounted] is true when the payment being saved already exists in that
     * count (i.e. it's an edit of a payment that already links this template), so it must be
     * subtracted out before deciding whether anyone *else* is using it.
     */
    fun isTemplateSharedByOthers(totalUsageCount: Int, currentPaymentAlreadyCounted: Boolean): Boolean {
        val otherUsageCount = totalUsageCount - (if (currentPaymentAlreadyCounted) 1 else 0)
        return otherUsageCount > 0
    }
}
