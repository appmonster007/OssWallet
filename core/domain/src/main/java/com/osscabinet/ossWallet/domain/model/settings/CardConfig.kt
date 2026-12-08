package com.osscabinet.ossWallet.domain.model.settings

import com.osscabinet.ossWallet.domain.card.CardFilterRules
import com.osscabinet.ossWallet.domain.card.CardType
import com.osscabinet.ossWallet.domain.model.CategoryNature
import com.osscabinet.ossWallet.domain.model.TransactionFilter
import com.osscabinet.ossWallet.domain.model.timeline.DefaultTimeline
import com.osscabinet.ossWallet.domain.model.timeline.ThisPeriodType
import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

/**
 * Card scope determines the context in which a card operates.
 * GLOBAL: Dashboard - all accounts
 * ACCOUNT: Account Detail - single account
 * PROFILE: Future - profile-level cards
 */
@Serializable
enum class CardScope {
    GLOBAL,
    ACCOUNT,
    PROFILE
}

/**
 * Screen context identifies which screen a card belongs to.
 * This ensures card configurations are decoupled across screens.
 */
@Serializable
enum class ScreenContext {
    DASHBOARD,
    ACCOUNT_DETAIL,
    ACCOUNTS_VIEW,
    ANALYTICS;

    /**
     * Determines if the screen should override card-level timelines.
     * DASHBOARD: Always false (independent widgets)
     * ACCOUNTS_VIEW: Always true (unified history)
     * ANALYTICS / ACCOUNT_DETAIL: Depends on the "Common Filter" toggle
     *
     * Whenever this returns true, the card's filter sheet (and its quick timeline-period selector)
     * must also be disabled - it bypasses CardFilterRules.timelineRule, so an edit through either
     * would be silently discarded at compute time yet still corrupt the card's persisted config.
     * AeonCardList.disableFilterSheet defaults to CardInput.screenOwnsTimeline (which calls this),
     * so call sites no longer need to pass it in manually - don't override that default with a
     * value that could drift out of sync with this function's result.
     */
    fun ownsTimeline(commonFilterEnabled: Boolean): Boolean = when (this) {
        DASHBOARD -> false
        ACCOUNTS_VIEW -> true
        ACCOUNT_DETAIL,
        ANALYTICS -> commonFilterEnabled
    }
}

/**
 * Common settings shared across different card types.
 */
@Serializable
data class CardSettings(
    val showBaseConversion: Boolean = true,
    val layout: String = "grid"
)

/**
 * Base sealed class for all dashboard card configurations.
 * Each card type extends this with its specific settings.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("cardType")
sealed class CardConfig : BaseCardConfig {
    abstract override val cardId: String
    abstract override val title: String
    abstract override val isEnabled: Boolean
    abstract override val order: Int
    abstract override val screenContext: ScreenContext

    abstract val cardType: CardType

    /**
     * Transaction filter for this card instance.
     * Each card type has its own default filter.
     */
    abstract val filter: TransactionFilter

    /**
     * Rules that define constraints for this card's filter.
     * These are hardcoded per card type and used to restrict the filter UI.
     */
    abstract val filterRules: CardFilterRules

    companion object {
        fun createDefault(
            type: CardType,
            context: ScreenContext,
            cardId: String = java.util.UUID.randomUUID().toString()
        ): CardConfig = when (type) {
            CardType.NET_WORTH -> NetWorthCardConfig(cardId = cardId, screenContext = context)
            CardType.CURRENCY_BALANCES -> CurrencyBalancesCardConfig(
                cardId = cardId,
                screenContext = context
            )

            CardType.CASH_FLOW -> CashFlowCardConfig(cardId = cardId, screenContext = context)
            CardType.ACCOUNTS -> AccountsCardConfig(cardId = cardId, screenContext = context)
            CardType.CATEGORY_PIE_CHART -> CategoryPieChartCardConfig(
                cardId = cardId,
                screenContext = context
            )

            CardType.CATEGORY_TREEMAP -> CategoryTreemapCardConfig(
                cardId = cardId,
                screenContext = context
            )

            CardType.PLANNED_PAYMENTS -> PlannedPaymentsCardConfig(
                cardId = cardId,
                screenContext = context
            )

            CardType.BUDGETS -> BudgetsCardConfig(cardId = cardId, screenContext = context)
            CardType.LOANS -> LoansCardConfig(cardId = cardId, screenContext = context)
            CardType.GOALS -> GoalsCardConfig(cardId = cardId, screenContext = context)
            CardType.ACCOUNT_HERO -> AccountHeroCardConfig(cardId = cardId, screenContext = context)
            CardType.RECENT_ACTIVITIES -> RecentActivitiesCardConfig(
                cardId = cardId,
                screenContext = context
            )

            CardType.CASHFLOW_COMPARISON -> CashFlowComparisonCardConfig(
                cardId = cardId,
                screenContext = context
            )

            CardType.INCOME_EXPENSE_BAR -> IncomeExpenseBarCardConfig(
                cardId = cardId,
                screenContext = context
            )

            CardType.CATEGORY_SPENDING_TREND -> CategorySpendingTrendCardConfig(
                cardId = cardId,
                screenContext = context
            )

            CardType.TAG_UPSET_PLOT -> TagUpSetPlotCardConfig(
                cardId = cardId,
                screenContext = context
            )
        }
    }
}

/**
 * Configuration for Net Worth card instances
 */
@Serializable
@SerialName("net_worth")
data class NetWorthCardConfig(
    override val cardId: String,
    override val title: String = "Net Worth",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val fontSize: String = "Medium",
    val showComparison: Boolean = true,
    // Running net worth line under the figure; drag along it to read the value on a date.
    val showTrendLine: Boolean = true,
    val perspective: AccountingPerspective = AccountingPerspective.Accounting,
    val excludeInternalTransfers: Boolean = true,
    // Accounting perspective only: show transfer in / out as separate rows rather than a net value.
    val splitTransfers: Boolean = false,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    ),
    val profileId: Int? = null
) : CardConfig() {
    override val cardType: CardType get() = CardType.NET_WORTH
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

/**
 * Configuration for Currency Balances card instances
 */
@Serializable
@SerialName("currency_balances")
data class CurrencyBalancesCardConfig(
    override val cardId: String,
    override val title: String = "Currency Balances",
    override val isEnabled: Boolean = true,
    override val order: Int = 1,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val layout: String = "scroll",
    val gridColumns: Int = 3,
    val showBaseConversion: Boolean = true,
    // Currencies once used but now holding nothing are noise on the card.
    val hideZeroBalances: Boolean = true,
    val sortBy: CurrencySortMode = CurrencySortMode.BIGGEST,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.CURRENCY_BALANCES
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

/**
 * Configuration for Cash Flow card instances
 */

@Serializable
@SerialName("cash_flow")
data class CashFlowCardConfig(
    override val cardId: String,
    override val title: String = "Cash Flow",
    override val isEnabled: Boolean = true,
    override val order: Int = 2,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val showBaseConversion: Boolean = true,
    val showComparison: Boolean = true,
    val perspective: AccountingPerspective = AccountingPerspective.Accounting,
    val excludeInternalTransfers: Boolean = true,
    // Accounting perspective only: show transfer in / out as separate rows rather than a net value.
    val splitTransfers: Boolean = false,
    val showNetColumn: Boolean = true,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.CASH_FLOW
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

/**
 * Configuration for Accounts card instances
 */
@Serializable
@SerialName("accounts")
data class AccountsCardConfig(
    override val cardId: String,
    override val title: String = "Accounts",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val layout: String = "grid",
    val gridColumns: Int = 2,
    val showAddAccountCard: Boolean = false,
    val showComparison: Boolean = true,
    val perspective: AccountingPerspective = AccountingPerspective.Accounting,
    val excludeInternalTransfers: Boolean = true,
    // Accounting perspective only: show transfer in / out as separate rows rather than a net value.
    val splitTransfers: Boolean = false,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.ACCOUNTS
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

/**
 * Configuration for Category Breakdown card (Pie Wheel Chart)
 */
@Serializable
@SerialName("category_breakdown")
data class CategoryPieChartCardConfig(
    override val cardId: String,
    override val title: String = "Category Pie Chart",
    override val isEnabled: Boolean = true,
    override val order: Int = 5,
    override val screenContext: ScreenContext = ScreenContext.ANALYTICS,
    val selectedMetric: ChartMetric = ChartMetric.EXPENSE,
    val perspective: AccountingPerspective = AccountingPerspective.Accounting,
    val excludeInternalTransfers: Boolean = true,
    // Accounting perspective only: show transfer in / out as separate rows rather than a net value.
    val splitTransfers: Boolean = false,
    val showLabels: Boolean = true,
    val showLegend: Boolean = true,
    val rounded: Boolean = true,
    val showFullBreakdown: Boolean = false,
    val showOnlyActiveCategories: Boolean = true,
    val showComparison: Boolean = true,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.CATEGORY_PIE_CHART
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

/**
 * Configuration for Category Expense Treemap card
 */
@Serializable
@SerialName("category_expense_treemap")
data class CategoryTreemapCardConfig(
    override val cardId: String,
    override val title: String = "Category Treemap",
    override val isEnabled: Boolean = true,
    override val order: Int = 7,
    override val screenContext: ScreenContext = ScreenContext.ANALYTICS,
    val selectedMetric: ChartMetric = ChartMetric.EXPENSE,
    val perspective: AccountingPerspective = AccountingPerspective.Accounting,
    val excludeInternalTransfers: Boolean = true,
    // Accounting perspective only: show transfer in / out as separate rows rather than a net value.
    val splitTransfers: Boolean = false,
    val showLabels: Boolean = true,
    val showLegend: Boolean = true,
    val rounded: Boolean = true,
    val showFullBreakdown: Boolean = false,
    val showOnlyActiveCategories: Boolean = true,
    val showComparison: Boolean = true,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.CATEGORY_TREEMAP
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

/**
 * Configuration for Account Hero card (account detail screen)
 */
@Serializable
@SerialName("account_hero")
data class AccountHeroCardConfig(
    override val cardId: String,
    override val title: String = "Account Hero",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.ACCOUNT_DETAIL,
    val showCurrencyBadges: Boolean = true,
    val showComparison: Boolean = true,
    val perspective: AccountingPerspective = AccountingPerspective.Accounting,
    val excludeInternalTransfers: Boolean = true,
    // Accounting perspective only: show transfer in / out as separate rows rather than a net value.
    val splitTransfers: Boolean = false,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = DefaultTimeline.INITIAL
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.ACCOUNT_HERO
    override val filterRules: CardFilterRules
        get() = CardFilterRules(
        )
}

/**
 * Configuration for Planned Payments card instances
 */
/** Three-stage visibility mode for the planned-payments dashboard card. */
@Serializable
enum class PlannedPaymentsViewMode { OVERDUE_ONLY, BOTH, FUTURE_ONLY }

/** Order of the currencies on the Currency Balances card. */
@Serializable
enum class CurrencySortMode(val displayName: String) {
    BIGGEST("Biggest"),
    SMALLEST("Smallest"),
    NAME("A to Z")
}

/** Order of the rows on the Loans card, applied before the "max items" cut. */
@Serializable
enum class LoanSortMode(val displayName: String) {
    SAVED("As saved"),
    MOST_OWED("Most owed"),
    DUE_SOONEST("Due soonest"),
    NAME("Name")
}

/** Order of the rows on the Budgets card, applied before the "max items" cut. */
@Serializable
enum class BudgetSortMode(val displayName: String) {
    SAVED("As saved"),
    MOST_USED("Most used"),
    AHEAD_OF_PACE("Over pace")
}

@Serializable
enum class UpSetDynamicFilteringMode { OFF, HORIZONTAL, VERTICAL }

@Serializable
enum class UpSetTagSortMode { NAME_ASC, NAME_DESC, DECREASING_ABS, INCREASING_ABS, DECREASING, INCREASING }

@Serializable
enum class UpSetIntersectionSortMode { DECREASING_ABS, INCREASING_ABS, DECREASING, INCREASING }

@Serializable
@SerialName("planned_payments")
data class PlannedPaymentsCardConfig(
    override val cardId: String,
    override val title: String = "Planned Payments",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val maxItems: Int = 5,
    val showComparison: Boolean = true,
    /** Legacy field kept for JSON backwards-compat; prefer viewMode. */
    val showOverdue: Boolean = true,
    val viewMode: PlannedPaymentsViewMode = PlannedPaymentsViewMode.BOTH,
    // Days of cash shown in the summary strip above the list: 0 (off), 7 or 30.
    val summaryDays: Int = 7,
    // Whether overdue expenses are added to the summary's outflow (otherwise shown beside it).
    val countOverdueInSummary: Boolean = false,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = false
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.PLANNED_PAYMENTS
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

/**
 * Configuration for Budgets card instances
 */
@Serializable
@SerialName("budgets")
data class BudgetsCardConfig(
    override val cardId: String,
    override val title: String = "Budgets",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val showArchived: Boolean = false,
    val showComparison: Boolean = true,
    val maxItems: Int = 5,
    // A tick on each bar for how far through the period we are today.
    val showPaceMarker: Boolean = true,
    // Amber styling for budgets that are near their alert threshold or ahead of pace.
    val showWarningStyle: Boolean = true,
    val sortBy: BudgetSortMode = BudgetSortMode.SAVED,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.BUDGETS
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

/**
 * Configuration for Loans card instances
 */
@Serializable
@SerialName("loans")
data class LoansCardConfig(
    override val cardId: String,
    override val title: String = "Loans",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val showType: String = "ALL",
    val maxItems: Int = 5,
    // Settled loans are done with; hide them unless asked.
    val showSettled: Boolean = false,
    val sortBy: LoanSortMode = LoanSortMode.SAVED,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.LOANS
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

/**
 * Configuration for Goals card instances
 */
@Serializable
@SerialName("goals")
data class GoalsCardConfig(
    override val cardId: String,
    override val title: String = "Goals",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val maxItems: Int = 3,
    // Reached goals are done with; hide them unless asked.
    val showCompleted: Boolean = false,
    // Goals are not transaction-derived, so the filter is inert; CardConfig requires one.
    override val filter: TransactionFilter = TransactionFilter()
) : CardConfig() {
    override val cardType: CardType get() = CardType.GOALS
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

/**
 * Configuration for Recent Activities card instances
 */
@Serializable
@SerialName("recent_activities")
data class RecentActivitiesCardConfig(
    override val cardId: String,
    override val title: String = "Recent Activities",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val groupBy: TransactionGroupingType = TransactionGroupingType.BY_DAY,
    val showCurrencyBreakdown: Boolean = false,
    val allTxnBreakdown: Boolean = true,
    val useNoteAsHeader: Boolean = false,
    val showOpeningBalance: Boolean = false,
    val showClosingBalance: Boolean = true,
    val showAccount: Boolean = true,
    val showCategory: Boolean = true,
    val showNote: Boolean = true,
    val showTags: Boolean = true,
    val showTimestamp: Boolean = true,
    val showIcon: Boolean = true,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.RECENT_ACTIVITIES
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

/**
 * Shared metric selector for various chart cards.
 */
@Serializable
enum class ChartMetric { NET, INCOME, EXPENSE, TRANSFER, TRANSFER_IN, TRANSFER_OUT, INFLOW, OUTFLOW }

/**
 * Defines the perspective used for financial calculations and display.
 */
@Serializable
sealed class AccountingPerspective {
    @Serializable
    @SerialName("ACCOUNTING")
    data object Accounting : AccountingPerspective()

    @Serializable
    @SerialName("CASH_FLOW")
    data object CashFlow : AccountingPerspective()

    companion object {
        fun labelsFor(
            perspective: AccountingPerspective,
            splitTransfers: Boolean = false
        ): Map<ChartMetric, String> = buildMap {
            val isCashFlow = perspective is AccountingPerspective.CashFlow
            
            if (isCashFlow) {
                put(ChartMetric.INFLOW, "Inflow")
                put(ChartMetric.OUTFLOW, "Outflow")
            } else {
                put(ChartMetric.INCOME, "Income")
                put(ChartMetric.EXPENSE, "Expense")
                if (splitTransfers) {
                    put(ChartMetric.TRANSFER_IN, "TRF IN")
                    put(ChartMetric.TRANSFER_OUT, "TRF OUT")
                } else {
                    put(ChartMetric.TRANSFER, "TRF")
                }
            }

            put(ChartMetric.NET, "NET")
        }

        val ALL: List<AccountingPerspective> get() = listOf(Accounting, CashFlow)
    }
}

/**
 * Configuration for Cash Flow Comparison card instances.
 */
@Serializable
@SerialName("cashflow_comparison")
data class CashFlowComparisonCardConfig(
    override val cardId: String,
    override val title: String = "Cash Flow Comparison",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val selectedMetric: ChartMetric = ChartMetric.NET,
    val perspective: AccountingPerspective = AccountingPerspective.Accounting,
    val excludeInternalTransfers: Boolean = true,
    // Accounting perspective only: show transfer in / out as separate rows rather than a net value.
    val splitTransfers: Boolean = false,
    val showCurrentPeriod: Boolean = true,
    val showPreviousPeriod: Boolean = true,
    val showSamePeriodLastYear: Boolean = true,
    val isCumulative: Boolean = true,
    val showGridLines: Boolean = true,
    // Lines are compared across periods, so the whole range stays on screen unless the user opts in.
    val viewMode: BarChartViewMode = BarChartViewMode.FIXED,
    // Only used in SCROLLABLE mode.
    val scrollGranularity: BarChartGranularity = BarChartGranularity.AUTO,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.CASHFLOW_COMPARISON
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

@Serializable
@SerialName("category_spending_trend")
data class CategorySpendingTrendCardConfig(
    override val cardId: String,
    override val title: String = "Category Spending",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val selectedMetric: ChartMetric = ChartMetric.NET,
    val perspective: AccountingPerspective = AccountingPerspective.Accounting,
    val excludeInternalTransfers: Boolean = true,
    // Accounting perspective only: show transfer in / out as separate rows rather than a net value.
    val splitTransfers: Boolean = false,
    val selectedNatures: Set<CategoryNature> = CategoryNature.entries.toSet(),
    val isCumulative: Boolean = false,
    val showGridLines: Boolean = true,
    val viewMode: BarChartViewMode = BarChartViewMode.SCROLLABLE,
    // Only used in SCROLLABLE mode.
    val scrollGranularity: BarChartGranularity = BarChartGranularity.AUTO,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.CATEGORY_SPENDING_TREND
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

@Serializable
@SerialName("income_expense_bar")
data class IncomeExpenseBarCardConfig(
    override val cardId: String,
    override val title: String = "Income & Expense",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val isCumulative: Boolean = false,
    val perspective: AccountingPerspective = AccountingPerspective.Accounting,
    val excludeInternalTransfers: Boolean = true,
    // Accounting perspective only: show transfer in / out as separate rows rather than a net value.
    val splitTransfers: Boolean = false,
    val showGridLines: Boolean = true,
    val viewMode: BarChartViewMode = BarChartViewMode.SCROLLABLE,
    // Only used in SCROLLABLE mode.
    val scrollGranularity: BarChartGranularity = BarChartGranularity.AUTO,
    val visibleMetrics: Set<ChartMetric> = setOf(
        ChartMetric.INCOME,
        ChartMetric.EXPENSE,
        ChartMetric.TRANSFER,
        ChartMetric.TRANSFER_IN,
        ChartMetric.TRANSFER_OUT,
        ChartMetric.NET,
        ChartMetric.INFLOW,
        ChartMetric.OUTFLOW
    ),
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.INCOME_EXPENSE_BAR
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

@Serializable
@SerialName("tag_upset_plot")
data class TagUpSetPlotCardConfig(
    override val cardId: String,
    override val title: String = "Tag UpSet Plot",
    override val isEnabled: Boolean = true,
    override val order: Int = 0,
    override val screenContext: ScreenContext = ScreenContext.DASHBOARD,
    val selectedMetric: ChartMetric = ChartMetric.NET,
    val perspective: AccountingPerspective = AccountingPerspective.Accounting,
    val excludeInternalTransfers: Boolean = true,
    // Accounting perspective only: show transfer in / out as separate rows rather than a net value.
    val splitTransfers: Boolean = false,
    val maxTags: Int = 7,
    val maxIntersections: Int = 15,
    val dynamicFilteringMode: UpSetDynamicFilteringMode = UpSetDynamicFilteringMode.OFF,
    val tagSortMode: UpSetTagSortMode = UpSetTagSortMode.DECREASING_ABS,
    val intersectionSortMode: UpSetIntersectionSortMode = UpSetIntersectionSortMode.DECREASING_ABS,
    override val filter: TransactionFilter = TransactionFilter(
        timelineRange = TimelineRange.ThisPeriod(
            ThisPeriodType.YEAR,
            excludeFuture = true
        )
    )
) : CardConfig() {
    override val cardType: CardType get() = CardType.TAG_UPSET_PLOT
    override val filterRules: CardFilterRules get() = CardFilterRules.DEFAULT
}

@Serializable
data class DashboardCardsConfig(
    val cards: List<CardConfig> = emptyList()
)

@Serializable
data class AnalyticsCardsConfig(
    val cards: List<CardConfig> = emptyList()
)

/**
 * Returns a copy of this config with its filter reset to the empty default.
 * Used when saving ACCOUNT_DETAIL configs so per-visit filter changes never persist.
 */
fun CardConfig.withClearedFilter(): CardConfig = when (this) {
    is NetWorthCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is CurrencyBalancesCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is CashFlowCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is AccountsCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is CategoryPieChartCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is CategoryTreemapCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is AccountHeroCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = DefaultTimeline.INITIAL
        )
    )

    is PlannedPaymentsCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = false
            )
        )
    )

    is BudgetsCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is GoalsCardConfig -> this

    is LoansCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is RecentActivitiesCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is CashFlowComparisonCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is IncomeExpenseBarCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is CategorySpendingTrendCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )

    is TagUpSetPlotCardConfig -> copy(
        filter = TransactionFilter(
            timelineRange = TimelineRange.ThisPeriod(
                ThisPeriodType.YEAR,
                excludeFuture = true
            )
        )
    )
}

/**
 * Returns a copy of this config with a new order value.
 */
fun CardConfig.withOrder(newOrder: Int): CardConfig = when (this) {
    is NetWorthCardConfig -> copy(order = newOrder)
    is CurrencyBalancesCardConfig -> copy(order = newOrder)
    is CashFlowCardConfig -> copy(order = newOrder)
    is AccountsCardConfig -> copy(order = newOrder)
    is CategoryPieChartCardConfig -> copy(order = newOrder)
    is CategoryTreemapCardConfig -> copy(order = newOrder)
    is AccountHeroCardConfig -> copy(order = newOrder)
    is PlannedPaymentsCardConfig -> copy(order = newOrder)
    is BudgetsCardConfig -> copy(order = newOrder)
    is LoansCardConfig -> copy(order = newOrder)
    is GoalsCardConfig -> copy(order = newOrder)
    is RecentActivitiesCardConfig -> copy(order = newOrder)
    is CashFlowComparisonCardConfig -> copy(order = newOrder)
    is IncomeExpenseBarCardConfig -> copy(order = newOrder)
    is CategorySpendingTrendCardConfig -> copy(order = newOrder)
    is TagUpSetPlotCardConfig -> copy(order = newOrder)
}
