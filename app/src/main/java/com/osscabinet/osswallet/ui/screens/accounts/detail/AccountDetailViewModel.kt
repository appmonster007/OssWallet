package com.osscabinet.ossWallet.ui.screens.accounts.detail

import com.osscabinet.ossWallet.domain.model.timeline.DefaultTimeline
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.osscabinet.ossWallet.core.util.DispatcherProvider
import com.osscabinet.ossWallet.domain.cache.CardRenderCache
import com.osscabinet.ossWallet.domain.card.CardComputeState
import com.osscabinet.ossWallet.domain.card.CardComputerRegistry
import com.osscabinet.ossWallet.domain.card.CardInput
import com.osscabinet.ossWallet.domain.card.CardRenderData
import com.osscabinet.ossWallet.domain.card.CardUpdateHandler
import com.osscabinet.ossWallet.domain.model.Account
import com.osscabinet.ossWallet.domain.model.Category
import com.osscabinet.ossWallet.domain.model.FilterManager
import com.osscabinet.ossWallet.domain.model.Tag
import com.osscabinet.ossWallet.domain.model.TransactionFilter
import com.osscabinet.ossWallet.domain.model.TransactionListState
import com.osscabinet.ossWallet.domain.model.settings.DashboardCardsConfig
import com.osscabinet.ossWallet.domain.model.settings.ScreenContext
import com.osscabinet.ossWallet.domain.model.settings.TransactionSectionSettings
import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import com.osscabinet.ossWallet.domain.repository.AccountRepository
import com.osscabinet.ossWallet.domain.repository.CardRepository
import com.osscabinet.ossWallet.domain.repository.CategoryRepository
import com.osscabinet.ossWallet.domain.repository.ComputationRepository
import com.osscabinet.ossWallet.domain.repository.SettingsRepository
import com.osscabinet.ossWallet.domain.repository.TagRepository
import com.osscabinet.ossWallet.domain.service.category.CategoryHierarchyCache
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import com.osscabinet.ossWallet.domain.service.filter.TransactionFilterService
import com.osscabinet.ossWallet.domain.service.timeline.TimelineService
import com.osscabinet.ossWallet.domain.usecase.TransactionUseCases
import com.osscabinet.ossWallet.ui.util.BaseViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import jakarta.inject.Inject
import kotlinx.collections.immutable.PersistentMap
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AccountDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val accountRepository: AccountRepository,
    private val transactionUseCases: TransactionUseCases,
    settingsRepository: SettingsRepository,
    override val cardRepository: CardRepository,
    private val categoryRepository: CategoryRepository,
    private val computationRepository: ComputationRepository,
    private val tagRepository: TagRepository,
    private val cardRenderCache: CardRenderCache,
    private val cardComputerRegistry: CardComputerRegistry,
    private val dispatchers: DispatcherProvider,
) : BaseViewModel(settingsRepository), CardUpdateHandler {

    private val accountId: String = checkNotNull(savedStateHandle["accountId"])

    override val cardUpdateScope = viewModelScope
    override val cardScreenContext = ScreenContext.ACCOUNT_DETAIL

    // Lock the account ID for this screen
    private val filterManager = FilterManager().apply {
        setFilter(
            "account_scope",
            TransactionFilter(accountIds = setOf(accountId), timelineRange = DefaultTimeline.INITIAL)
        )
    }

    // Expose merged filter as StateFlow
    val filter: StateFlow<TransactionFilter> = filterManager.mergedFilter

    val cardsConfig: StateFlow<DashboardCardsConfig> =
        cardRepository.getCardsConfig(cardScreenContext)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), DashboardCardsConfig())

    fun updateFilter(newFilter: TransactionFilter) {
        // Enforce the locked account ID
        val lockedFilter = newFilter.copy(accountIds = setOf(accountId))
        filterManager.setFilter("manual", lockedFilter)
    }

    fun addTag(name: String, color: Int) {
        viewModelScope.launch {
            tagRepository.insertTag(
                Tag(
                    name = name,
                    colorHex = color
                )
            )
        }
    }

    fun updateShowPlannedPayments(show: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateRecordsSettings {
                it.copy(showPlannedPayments = show)
            }
        }
    }

    fun updateUseNoteAsHeader(use: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateRecordsSettings {
                it.copy(useNoteAsHeader = use)
            }
        }
    }

    private data class DomainSnapshot(
        val accounts: List<Account>,
        val version: Long,
        val categories: List<Category>,
        val tags: List<Tag>,
        val links: Map<Long, List<Long>>
    )

    private data class ConfigSnapshot(
        val rates: ExchangeRateSnapshot,
        val baseCurrency: String,
        val hasLoadedRates: Boolean,
        val settings: TransactionSectionSettings,
        val filter: TransactionFilter
    )

    /**
     * Account + filter data pipeline only - no cardsConfig. A card-only change (reorder, add,
     * per-card setting) must not re-query/re-group this account's transaction history, so card
     * computation is combined with this Flow further below rather than folded into it.
     */
    private fun listPipeline(profileId: Int): Flow<AccountDetailUiState> =
        combine(
            combine(
                accountRepository.getAllAccounts(profileId),
                transactionUseCases.getLatestTransactionVersion(profileId),
                categoryRepository.getAllCategories(profileId),
                tagRepository.getAllTags(),
                transactionUseCases.getAllTransactionLinks()
            ) { acc, version, cat, tags, links ->
                DomainSnapshot(acc, version ?: 0L, cat, tags, links)
            }.distinctUntilChanged(),
            combine(
                computationRepository.exchangeRatesSnapshot,
                computationRepository.selectedCurrency,
                computationRepository.hasLoadedExchangeRates,
                settingsRepository.recordsSettings,
                filter
            ) { rates, base, loaded, settings, currentFilter ->
                ConfigSnapshot(rates, base, loaded, settings, currentFilter)
            }.distinctUntilChanged()
        ) { domain, config ->
            domain to config
        }.flatMapLatest { (domain, config) ->
            val account = domain.accounts.find { it.id == accountId }
            if (account == null) {
                return@flatMapLatest flowOf(AccountDetailUiState.Error("Account not found"))
            }

            val initialSuccess = AccountDetailUiState.Success(
                profileId = profileId,
                account = account,
                listState = TransactionListState(groups = emptyList(), isEmpty = true),
                allCategories = domain.categories,
                allTags = domain.tags,
                baseCurrency = config.baseCurrency,
                exchangeRates = config.rates,
                showPlannedPayments = config.settings.showPlannedPayments,
                useNoteAsHeader = config.settings.useNoteAsHeader,
                currentFilter = config.filter,
                version = domain.version
            )

            // No hasLoadedRates gate: CurrencyService already degrades to the unconverted
            // amount when a rate is missing, so transactions must still show up before rates
            // are ever fetched (fresh install, or FX conversion disabled).
            transactionUseCases.observeHistoryWithBalances(
                profileId = profileId,
                filter = TransactionFilter(
                    accountIds = setOf(accountId),
                    timelineRange = TimelineRange.AllTime(excludeFuture = false)
                ),
                baseCurrency = config.baseCurrency,
                exchangeRates = config.rates
            ).map { result ->
                val absoluteTransactionsWithBalance = result.getOrNull()
                    ?: emptyList<com.osscabinet.ossWallet.domain.model.TransactionWithBalance>()

                // capToRecentFeed = true: full history for this account remains reachable via
                // the tab's "History" action, which opens Records pre-filtered to this account.
                val listState = TransactionFilterService.buildActivityFeedListState(
                    scopeFilter = config.filter,
                    absoluteHistory = absoluteTransactionsWithBalance,
                    accounts = domain.accounts,
                    categories = domain.categories,
                    allTags = domain.tags,
                    linkedTransactionIds = domain.links,
                    baseCurrency = config.baseCurrency,
                    exchangeRates = config.rates,
                    groupingType = config.settings.groupBy,
                    capToRecentFeed = true
                )

                AccountDetailUiState.Success(
                    profileId = profileId,
                    account = account,
                    listState = listState,
                    allCategories = domain.categories,
                    allTags = domain.tags,
                    baseCurrency = config.baseCurrency,
                    exchangeRates = config.rates,
                    showPlannedPayments = config.settings.showPlannedPayments,
                    useNoteAsHeader = config.settings.useNoteAsHeader,
                    currentFilter = config.filter,
                    version = domain.version
                )
            }
            .onStart { emit(initialSuccess) }
        }

    /**
     * Computes cardDataMap for the latest (listPipeline state, cardsConfig) pair and attaches it
     * to that state. Living in its own flatMapLatest keyed on both inputs - rather than a
     * separate permanent collector outside this chain - means a card-only change recomputes just
     * the cards (cheap), while the whole subscription (list pipeline included) still shares one
     * lifecycle: WhileSubscribed() below can actually cancel and restart it when the screen stops
     * and resumes, instead of being pinned alive forever by an independent subscriber.
     */
    val uiState: StateFlow<AccountDetailUiState> = settingsRepository.currentProfileId
        .flatMapLatest { profileId ->
            combine(listPipeline(profileId), cardsConfig) { state, cards -> state to cards }
                .flatMapLatest { (state, cards) ->
                    if (state !is AccountDetailUiState.Success) return@flatMapLatest flowOf(state)

                    channelFlow {
                        // Seed from persistent cache — short-circuits if already loaded by DashboardViewModel.
                        try {
                            cardRenderCache.awaitProfileLoaded(state.profileId, state.baseCurrency)
                        } catch (_: CancellationException) {
                            // Re-throw if this coroutine itself is being cancelled. If still active,
                            // the Deferred was cancelled externally (e.g. invalidateProfile on
                            // profile switch) — proceed with whatever snapshot is already in memory.
                            coroutineContext.ensureActive()
                        }
                        val cachedSnapshot = cardRenderCache.getProfileSnapshot(state.profileId, state.baseCurrency)

                        val localCardState = MutableStateFlow(
                            persistentMapOf<String, CardComputeState>().builder().apply {
                                cards.cards.forEach { c ->
                                    val cached = cachedSnapshot[c.cardId]
                                    put(
                                        c.cardId,
                                        if (cached != null) CardComputeState.Success(cached) else CardComputeState.Loading
                                    )
                                }
                            }.build()
                        )
                        launch {
                            localCardState.collect { cardMap -> send(state.copy(cardDataMap = cardMap)) }
                        }

                        val input = withContext(dispatchers.default) {
                            CardInput(
                                profileId = state.profileId,
                                transactionsVersion = state.version,
                                accounts = listOf(state.account),
                                categories = state.allCategories,
                                tags = state.allTags,
                                exchangeRates = state.exchangeRates,
                                targetCurrency = state.account.currencyCode,
                                filter = state.currentFilter,
                                screenContext = ScreenContext.ACCOUNT_DETAIL,
                                categoryHierarchy = CategoryHierarchyCache.build(state.allCategories)
                            )
                        }

                        cards.cards.forEach { cardConfig ->
                            launch(dispatchers.default) {
                                val result = try {
                                    val data = cardComputerRegistry.compute(
                                        cardConfig.cardType,
                                        input,
                                        cardConfig
                                    )
                                    if (data is CardRenderData.Error) CardComputeState.Error(
                                        data.message ?: "Compute error"
                                    )
                                    else CardComputeState.Success(data)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    CardComputeState.Error(e.message ?: "Compute error")
                                }

                                if (result is CardComputeState.Success) {
                                    cardRenderCache.persist(
                                        state.profileId,
                                        state.baseCurrency,
                                        cardConfig.cardId,
                                        result.data,
                                        state.version
                                    )
                                }

                                localCardState.update { it.putting(cardConfig.cardId, result) }
                            }
                        }
                    }
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = AccountDetailUiState.Loading
        )
}

sealed class AccountDetailUiState {
    object Loading : AccountDetailUiState()
    data class Success(
        val profileId: Int,
        val account: Account,
        val listState: TransactionListState,
        val allCategories: List<Category> = emptyList(),
        val allTags: List<Tag> = emptyList(),
        val baseCurrency: String,
        val exchangeRates: ExchangeRateSnapshot,
        val showPlannedPayments: Boolean = false,
        val useNoteAsHeader: Boolean = false,
        val currentFilter: TransactionFilter = TransactionFilter(),
        val version: Long = 0L,
        val cardDataMap: PersistentMap<String, CardComputeState> = persistentMapOf()
    ) : AccountDetailUiState()

    data class Error(val message: String) : AccountDetailUiState()
}
