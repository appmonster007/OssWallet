package com.osscabinet.ossWallet.data.web

import com.osscabinet.ossWallet.data.web.dto.CardDataDto
import com.osscabinet.ossWallet.data.web.dto.CardPayloadDto
import com.osscabinet.ossWallet.domain.card.CardComputerRegistry
import com.osscabinet.ossWallet.domain.card.CardInput
import com.osscabinet.ossWallet.domain.model.Account
import com.osscabinet.ossWallet.domain.model.Category
import com.osscabinet.ossWallet.domain.model.TransactionFilter
import com.osscabinet.ossWallet.domain.model.settings.CardConfig
import com.osscabinet.ossWallet.domain.model.settings.ScreenContext
import com.osscabinet.ossWallet.domain.repository.AccountRepository
import com.osscabinet.ossWallet.domain.repository.BudgetRepository
import com.osscabinet.ossWallet.domain.repository.CategoryRepository
import com.osscabinet.ossWallet.domain.repository.CurrencyRepository
import com.osscabinet.ossWallet.domain.repository.LoanRepository
import com.osscabinet.ossWallet.domain.repository.PlannedPaymentRepository
import com.osscabinet.ossWallet.domain.repository.SettingsRepository
import com.osscabinet.ossWallet.domain.repository.TagRepository
import com.osscabinet.ossWallet.domain.repository.TransactionRepository
import com.osscabinet.ossWallet.domain.service.category.CategoryHierarchyCache
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import kotlinx.coroutines.flow.first
import java.math.BigDecimal

/**
 * Everything [computeCardResults] needs to turn a [CardConfig] list into [CardDataDto]s,
 * bundled once per request so Dashboard and Analytics build it identically.
 */
data class CardAssemblyContext(
    val input: CardInput,
    val now: Long,
    val categoryMap: Map<Long, Category>,
    val accountMap: Map<String, Account>
)

/**
 * Shared "fetch accounts/categories/tags/budgets/loans/exchange-rates, build the CardInput"
 * assembly used by both Dashboard and Analytics routes. Previously copy-pasted near-verbatim
 * between the two route files — extracted so the two screens can't silently drift on how they
 * feed the shared compute engine (the same engine mobile's ViewModels call into).
 */
suspend fun buildCardAssemblyContext(
    settingsRepository: SettingsRepository,
    accountRepository: AccountRepository,
    categoryRepository: CategoryRepository,
    transactionRepository: TransactionRepository,
    tagRepository: TagRepository,
    budgetRepository: BudgetRepository,
    loanRepository: LoanRepository,
    plannedPaymentRepository: PlannedPaymentRepository,
    currencyRepository: CurrencyRepository,
    screenContext: ScreenContext = ScreenContext.DASHBOARD,
    filter: TransactionFilter = TransactionFilter(),
    commonFilterEnabled: Boolean = false,
    categoryHierarchy: (List<Category>) -> CategoryHierarchyCache = { CategoryHierarchyCache.Empty }
): CardAssemblyContext {
    val profileId = settingsRepository.currentProfileId.first()
    val baseCurrency = settingsRepository.currency.first()
    val now = System.currentTimeMillis()

    val version = transactionRepository.getLatestTransactionVersion(profileId).first() ?: 0L
    val accounts = accountRepository.getAllAccountsSync(profileId)
    val categories = categoryRepository.getAllCategoriesSync()
    val allTags = tagRepository.getAllTags().first()
    val budgets = budgetRepository.getActiveBudgetsSync(profileId)
    val loans = loanRepository.getActiveLoansSync(profileId)
    val loanPayments = loans.associate { loan ->
        loan.id to loanRepository.getPaymentsForLoanSync(loan.id)
    }
    val allPayments = plannedPaymentRepository.getAllSync(profileId)
    val exchangeRates = runCatching {
        currencyRepository.getExchangeRates(baseCurrency)
            .mapValues { BigDecimal.valueOf(it.value) }
    }.getOrDefault(emptyMap())

    val input = CardInput(
        profileId = profileId,
        transactionsVersion = version,
        accounts = accounts,
        categories = categories,
        tags = allTags,
        exchangeRates = ExchangeRateSnapshot(anchor = baseCurrency, rates = exchangeRates),
        targetCurrency = baseCurrency,
        filter = filter,
        screenContext = screenContext,
        commonFilterEnabled = commonFilterEnabled,
        plannedPayments = allPayments,
        budgets = budgets,
        loans = loans,
        loanPayments = loanPayments,
        categoryHierarchy = categoryHierarchy(categories)
    )

    return CardAssemblyContext(
        input = input,
        now = now,
        categoryMap = categories.associateBy { it.id },
        accountMap = accounts.associateBy { it.id }
    )
}

/** Runs the shared compute engine over [cardConfigs] and maps each result to its wire DTO. */
suspend fun computeCardResults(
    cardComputerRegistry: CardComputerRegistry,
    context: CardAssemblyContext,
    cardConfigs: List<CardConfig>
): List<CardDataDto> = cardConfigs.map { cardConfig ->
    val payload = runCatching {
        val renderData = cardComputerRegistry.compute(
            type = cardConfig.cardType,
            input = context.input,
            config = cardConfig
        )
        renderData.toPayloadDto(
            context.now,
            context.categoryMap,
            context.accountMap
        ) ?: CardPayloadDto.Error("Card computation produced an error state")
    }.getOrElse { e ->
        CardPayloadDto.Error(e.message ?: "Computation failed")
    }
    CardDataDto(
        cardId = cardConfig.cardId,
        cardType = cardConfig.cardType.name,
        title = cardConfig.title,
        order = cardConfig.order,
        isEnabled = cardConfig.isEnabled,
        filterSummary = cardConfig.filter.toFilterSummaryDto(),
        data = payload
    )
}
