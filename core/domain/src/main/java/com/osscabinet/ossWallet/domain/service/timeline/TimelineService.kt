package com.osscabinet.ossWallet.domain.service.timeline

import com.osscabinet.ossWallet.domain.model.Account
import com.osscabinet.ossWallet.domain.model.Category
import com.osscabinet.ossWallet.domain.model.ConfirmedTransactionUiModel
import com.osscabinet.ossWallet.domain.model.PlannedPaymentUiModel
import com.osscabinet.ossWallet.domain.model.RecordUiModel
import com.osscabinet.ossWallet.domain.model.TransactionGroup
import com.osscabinet.ossWallet.domain.model.TransactionWithBalance
import com.osscabinet.ossWallet.domain.model.UpcomingPaymentItem
import com.osscabinet.ossWallet.domain.model.settings.TransactionGroupingType
import com.osscabinet.ossWallet.domain.model.timeline.GroupHeaderData
import com.osscabinet.ossWallet.domain.model.timeline.LastPeriodType
import com.osscabinet.ossWallet.domain.model.timeline.ThisPeriodType
import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import com.osscabinet.ossWallet.domain.service.aggregation.AggregationService
import com.osscabinet.ossWallet.domain.service.currency.CurrencyService
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * Domain service for timeline, grouping, and filtering business logic.
 * strictly follows DDD: No UI dependencies, focuses on business calculations.
 */
object TimelineService {

    val systemZoneId: ZoneId = ZoneId.systemDefault()
    private val monthFormatter = DateTimeFormatter.ofPattern("yyyy-MM")
    private val weekFields = WeekFields.of(Locale.getDefault())
    private val dateFormatter = DateTimeFormatter.ofPattern("MMM dd, yyyy")
    private val shortDateFormatter = DateTimeFormatter.ofPattern("MMM d")

    /**
     * Global decimal precision used for timeline computations when not specified.
     */
    var precision: Int = 2

    /**
     * Gets the date range for a "this period" type.
     */
    fun getRangeForThis(
        period: ThisPeriodType,
        offset: Int = 0,
        firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY,
        referenceTime: Long? = null
    ): Pair<Long, Long> {
        val now = if (referenceTime != null) {
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(referenceTime), systemZoneId)
        } else {
            ZonedDateTime.now(systemZoneId)
        }
        val base: ZonedDateTime = when (period) {
            ThisPeriodType.TODAY -> now.plusDays(offset.toLong())
            ThisPeriodType.WEEK -> now.plusWeeks(offset.toLong())
            ThisPeriodType.BIWEEKLY -> now.plusWeeks(offset.toLong() * 2)
            ThisPeriodType.MONTH -> now.plusMonths(offset.toLong())
            ThisPeriodType.QUARTER -> now.plusMonths(offset.toLong() * 3)
            ThisPeriodType.HALF_YEAR -> now.plusMonths(offset.toLong() * 6)
            ThisPeriodType.YEAR -> now.plusYears(offset.toLong())
        }

        val start: ZonedDateTime = when (period) {
            ThisPeriodType.TODAY -> base.toLocalDate().atStartOfDay(base.zone)
            ThisPeriodType.WEEK, ThisPeriodType.BIWEEKLY -> base.toLocalDate()
                .with(TemporalAdjusters.previousOrSame(firstDayOfWeek)).atStartOfDay(base.zone)

            ThisPeriodType.MONTH -> base.toLocalDate().with(TemporalAdjusters.firstDayOfMonth())
                .atStartOfDay(base.zone)

            ThisPeriodType.QUARTER -> {
                val month = base.monthValue
                val firstMonthOfQuarter = ((month - 1) / 3) * 3 + 1
                base.toLocalDate().withMonth(firstMonthOfQuarter)
                    .with(TemporalAdjusters.firstDayOfMonth()).atStartOfDay(base.zone)
            }

            ThisPeriodType.HALF_YEAR -> {
                val firstMonthOfHalf = if (base.monthValue <= 6) 1 else 7
                base.toLocalDate().withMonth(firstMonthOfHalf)
                    .with(TemporalAdjusters.firstDayOfMonth()).atStartOfDay(base.zone)
            }

            ThisPeriodType.YEAR -> base.toLocalDate().with(TemporalAdjusters.firstDayOfYear())
                .atStartOfDay(base.zone)
        }
        val end: ZonedDateTime = when (period) {
            ThisPeriodType.TODAY -> base.toLocalDate().atTime(LocalTime.MAX).atZone(base.zone)
            ThisPeriodType.WEEK -> start.toLocalDate()
                .with(TemporalAdjusters.nextOrSame(firstDayOfWeek.plus(6))).atTime(LocalTime.MAX)
                .atZone(base.zone)
            ThisPeriodType.BIWEEKLY -> start.toLocalDate().plusDays(13).atTime(LocalTime.MAX).atZone(base.zone)

            ThisPeriodType.MONTH -> base.toLocalDate().with(TemporalAdjusters.lastDayOfMonth())
                .atTime(LocalTime.MAX).atZone(base.zone)

            ThisPeriodType.QUARTER -> {
                val month = base.monthValue
                val lastMonthOfQuarter = ((month - 1) / 3) * 3 + 3
                base.toLocalDate().withMonth(lastMonthOfQuarter)
                    .with(TemporalAdjusters.lastDayOfMonth()).atTime(LocalTime.MAX)
                    .atZone(base.zone)
            }

            ThisPeriodType.HALF_YEAR -> {
                val lastMonthOfHalf = if (base.monthValue <= 6) 6 else 12
                base.toLocalDate().withMonth(lastMonthOfHalf)
                    .with(TemporalAdjusters.lastDayOfMonth()).atTime(LocalTime.MAX)
                    .atZone(base.zone)
            }

            ThisPeriodType.YEAR -> base.toLocalDate().with(TemporalAdjusters.lastDayOfYear())
                .atTime(LocalTime.MAX).atZone(base.zone)
        }
        return Pair(start.toInstant().toEpochMilli(), end.toInstant().toEpochMilli())
    }

    /**
     * Gets the date range for a "last period" type.
     */
    fun getRangeForLast(
        period: LastPeriodType,
        offset: Int = 0,
        referenceTime: Long? = null
    ): Pair<Long, Long> {
        val now = if (referenceTime != null) {
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(referenceTime), systemZoneId)
        } else {
            ZonedDateTime.now(systemZoneId)
        }

        // Duration of one period
        val (startDelta, endDelta) = when (period) {
            LastPeriodType.LAST_24H -> Pair(now.minusHours(24), now)
            LastPeriodType.LAST_7_DAYS -> Pair(now.minusDays(7), now)
            LastPeriodType.LAST_30_DAYS -> Pair(now.minusDays(30), now)
            LastPeriodType.LAST_12_WEEKS -> Pair(now.minusWeeks(12), now)
            LastPeriodType.LAST_6_MONTHS -> Pair(now.minusMonths(6), now)
            LastPeriodType.LAST_1_YEAR -> Pair(now.minusYears(1), now)
            LastPeriodType.LAST_5_YEARS -> Pair(now.minusYears(5), now)
        }
        val durationMs = endDelta.toInstant().toEpochMilli() - startDelta.toInstant().toEpochMilli()
        val totalOffsetMs = durationMs * offset

        val finalStart = startDelta.toInstant().toEpochMilli() + totalOffsetMs
        val finalEnd = endDelta.toInstant().toEpochMilli() + totalOffsetMs

        return Pair(finalStart, finalEnd)
    }

    /**
     * Extracts the date range from a timeline range.
     */
    fun getDateRange(
        timelineRange: TimelineRange,
        referenceTime: Long? = null
    ): Pair<Long?, Long?> {
        val baseRange = when (timelineRange) {
            is TimelineRange.AllTime -> Pair(null, null)
            is TimelineRange.ThisPeriod -> getRangeForThis(
                timelineRange.period,
                timelineRange.offset,
                referenceTime = referenceTime
            )

            is TimelineRange.LastPeriod -> getRangeForLast(
                timelineRange.period,
                timelineRange.offset,
                referenceTime = referenceTime
            )

            is TimelineRange.CustomRange -> Pair(timelineRange.start, timelineRange.end)

            is TimelineRange.Periodic -> getPeriodicRange(
                timelineRange,
                referenceTime = referenceTime
            )
        }

        if (!timelineRange.excludeFuture) return baseRange

        val now = referenceTime ?: System.currentTimeMillis()
        val start = baseRange.first
        val end = baseRange.second

        val constrainedEnd = if (end != null) minOf(end, now) else now

        return Pair(start, constrainedEnd)
    }

    fun getPeriodicRange(
        periodic: TimelineRange.Periodic,
        referenceTime: Long? = null
    ): Pair<Long, Long> {
        val now = referenceTime ?: System.currentTimeMillis()
        val rule = periodic.recurrenceRule
        val startMillis = periodic.startDate
        val zone = systemZoneId

        val startZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(startMillis), zone)
        val nowZdt = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), zone)

        return when (rule.type) {
            com.osscabinet.ossWallet.domain.model.RecurrenceType.DAILY,
            com.osscabinet.ossWallet.domain.model.RecurrenceType.EVERY_N_DAYS -> {
                val interval = rule.interval.coerceAtLeast(1)
                val dayDiff = java.time.temporal.ChronoUnit.DAYS.between(startZdt.toLocalDate(), nowZdt.toLocalDate())
                val cycle = (if (dayDiff >= 0) dayDiff / interval else (dayDiff - interval + 1) / interval) + periodic.offset
                val periodStart = startZdt.plusDays(cycle * interval).toLocalDate().atStartOfDay(zone)
                val periodEnd = periodStart.plusDays(interval.toLong()).minusNanos(1000)
                Pair(periodStart.toInstant().toEpochMilli(), periodEnd.toInstant().toEpochMilli())
            }

            com.osscabinet.ossWallet.domain.model.RecurrenceType.WEEKLY,
            com.osscabinet.ossWallet.domain.model.RecurrenceType.EVERY_N_WEEKS -> {
                val interval = if (rule.type == com.osscabinet.ossWallet.domain.model.RecurrenceType.WEEKLY) 1 else rule.interval.coerceAtLeast(1)
                val weekDiff = java.time.temporal.ChronoUnit.WEEKS.between(startZdt.toLocalDate(), nowZdt.toLocalDate())
                val cycle = (if (weekDiff >= 0) weekDiff / interval else (weekDiff - interval + 1) / interval) + periodic.offset
                val periodStart = startZdt.plusWeeks(cycle * interval).toLocalDate().atStartOfDay(zone)
                val periodEnd = periodStart.plusWeeks(interval.toLong()).minusNanos(1000)
                Pair(periodStart.toInstant().toEpochMilli(), periodEnd.toInstant().toEpochMilli())
            }

            com.osscabinet.ossWallet.domain.model.RecurrenceType.MONTHLY,
            com.osscabinet.ossWallet.domain.model.RecurrenceType.EVERY_N_MONTHS -> {
                val interval = if (rule.type == com.osscabinet.ossWallet.domain.model.RecurrenceType.MONTHLY) 1 else rule.interval.coerceAtLeast(1)
                val monthDiff = java.time.temporal.ChronoUnit.MONTHS.between(startZdt.toLocalDate(), nowZdt.toLocalDate())
                var cycle = (if (monthDiff >= 0) monthDiff / interval else (monthDiff - interval + 1) / interval) + periodic.offset

                var periodStart = startZdt.plusMonths(cycle * interval).toLocalDate().atStartOfDay(zone)
                var periodEnd = periodStart.plusMonths(interval.toLong()).minusNanos(1000)

                while (nowZdt.isBefore(periodStart)) {
                    cycle--
                    periodStart = startZdt.plusMonths(cycle * interval).toLocalDate().atStartOfDay(zone)
                    periodEnd = periodStart.plusMonths(interval.toLong()).minusNanos(1000)
                }
                while (!nowZdt.isBefore(periodEnd)) {
                    cycle++
                    periodStart = startZdt.plusMonths(cycle * interval).toLocalDate().atStartOfDay(zone)
                    periodEnd = periodStart.plusMonths(interval.toLong()).minusNanos(1000)
                }

                Pair(periodStart.toInstant().toEpochMilli(), periodEnd.toInstant().toEpochMilli())
            }

            com.osscabinet.ossWallet.domain.model.RecurrenceType.YEARLY -> {
                val interval = rule.interval.coerceAtLeast(1)
                val yearDiff = java.time.temporal.ChronoUnit.YEARS.between(startZdt.toLocalDate(), nowZdt.toLocalDate())
                val cycle = (if (yearDiff >= 0) yearDiff / interval else (yearDiff - interval + 1) / interval) + periodic.offset
                val periodStart = startZdt.plusYears(cycle * interval).toLocalDate().atStartOfDay(zone)
                val periodEnd = periodStart.plusYears(interval.toLong()).minusNanos(1000)
                Pair(periodStart.toInstant().toEpochMilli(), periodEnd.toInstant().toEpochMilli())
            }

            else -> {
                val periodStart = startZdt.toLocalDate().atStartOfDay(zone)
                val periodEnd = periodStart.plusMonths(1).minusNanos(1000)
                Pair(periodStart.toInstant().toEpochMilli(), periodEnd.toInstant().toEpochMilli())
            }
        }
    }

    /**
     * Resolves a timeline range into concrete start/end timestamps.
     */
    fun resolveBoundRange(
        timelineRange: TimelineRange,
        transactions: List<com.osscabinet.ossWallet.domain.model.Transaction>,
        referenceTime: Long? = null
    ): Pair<Long, Long> {
        val (start, end) = getDateRange(timelineRange, referenceTime)
        if (start != null && end != null) return Pair(start, end)

        val now = referenceTime ?: System.currentTimeMillis()
        if (transactions.isEmpty()) {
            return getRangeForThis(ThisPeriodType.TODAY, referenceTime = now)
        }

        val minTs = transactions.minOf { it.timestamp }
        val maxTs = maxOf(transactions.maxOf { it.timestamp }, now)

        val zone = systemZoneId
        val resolvedStart =
            Instant.ofEpochMilli(minTs).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
                .toEpochMilli()
        val resolvedEnd =
            Instant.ofEpochMilli(maxTs).atZone(zone).toLocalDate().atTime(23, 59, 59, 999)
                .atZone(zone).toInstant().toEpochMilli()

        return Pair(resolvedStart, resolvedEnd)
    }

    fun getPreviousRange(
        timelineRange: TimelineRange,
        referenceTime: Long? = null
    ): Pair<Long?, Long?> {
        val prevRange = shiftRange(timelineRange, -1)
        return getDateRange(prevRange, referenceTime = referenceTime)
    }

    fun shiftRange(range: TimelineRange, delta: Int): TimelineRange {
        return when (range) {
            is TimelineRange.ThisPeriod -> range.copy(offset = range.offset + delta)
            is TimelineRange.LastPeriod -> range.copy(offset = range.offset + delta)
            is TimelineRange.Periodic -> range.copy(offset = range.offset + delta)
            is TimelineRange.CustomRange -> {
                val s = range.start ?: return range
                val e = range.end ?: return range
                val duration = e - s
                TimelineRange.CustomRange(
                    start = s + duration * delta,
                    end = e + duration * delta,
                    excludeFuture = range.excludeFuture
                )
            }

            is TimelineRange.AllTime -> range
        }
    }

    fun <T : com.osscabinet.ossWallet.domain.model.Timestamped> filterByTimelineRange(
        items: List<T>,
        timelineRange: TimelineRange
    ): List<T> {
        val (start, end) = getDateRange(timelineRange)
        return if (start == null || end == null) items else items.filter { it.timestamp in start..end }
    }

    // ==================== Grouping Methods ====================

    private fun getGroupKey(timestamp: Long, groupingType: TransactionGroupingType): String {
        val date = Instant.ofEpochMilli(timestamp).atZone(systemZoneId).toLocalDate()
        return when (groupingType) {
            TransactionGroupingType.BY_DAY -> date.toString()
            TransactionGroupingType.BY_WEEK -> {
                val weekOfYear = date.get(weekFields.weekOfWeekBasedYear())
                "${date.year}-W${weekOfYear.toString().padStart(2, '0')}"
            }
        }
    }

    /**
     * Enriches a flat list of transactions into domain UI models.
     * Pure DDD: No formatting strings.
     */
    fun enrichTransactions(
        transactions: List<com.osscabinet.ossWallet.domain.model.Transaction>,
        accounts: List<Account>,
        categories: List<Category>,
        allTags: List<com.osscabinet.ossWallet.domain.model.Tag>,
        baseCurrency: String,
        exchangeRates: ExchangeRateSnapshot,
        precision: Int = this.precision
    ): List<ConfirmedTransactionUiModel> {
        val accountMap = accounts.associateBy { it.id }
        val categoryMap = categories.associateBy { it.id }
        val tagMap = allTags.associateBy { it.name }
        val tagUiModelCache =
            mutableMapOf<String, com.osscabinet.ossWallet.domain.model.TagUiModel>()

        return transactions.map { tx ->
            val amountInBase = if (tx.currency != baseCurrency) {
                CurrencyService.convertAmount(
                    tx.amount,
                    tx.currency,
                    baseCurrency,
                    exchangeRates,
                    precision
                )
            } else tx.amount

            ConfirmedTransactionUiModel(
                item = TransactionWithBalance(tx, BigDecimal.ZERO, BigDecimal.ZERO),
                accountName = accountMap[tx.accountId]?.name ?: "Unknown",
                accountCurrency = accountMap[tx.accountId]?.currencyCode ?: tx.currency,
                categoryName = categoryMap[tx.categoryId]?.name ?: "Uncategorized",
                categoryIcon = categoryMap[tx.categoryId]?.iconName,
                categoryColor = categoryMap[tx.categoryId]?.colorHex ?: 0,
                tags = tx.tags.map { name ->
                    tagUiModelCache.getOrPut(name) {
                        com.osscabinet.ossWallet.domain.model.TagUiModel(
                            name,
                            tagMap[name]?.colorHex ?: -1
                        )
                    }
                },
                amountInBase = amountInBase,
                linkedTransactionIds = emptyList()
            )
        }
    }

    fun formatMonth(timestamp: Long): String {
        return Instant.ofEpochMilli(timestamp).atZone(systemZoneId).format(monthFormatter)
    }

    /**
     * Optimized O(N) grouping and header calculation.
     * Processes history in a single pass to derive running balances.
     */
    fun getGroupedData(
        transactions: List<TransactionWithBalance>,
        absoluteHistory: List<TransactionWithBalance>,
        groupingType: TransactionGroupingType,
        accounts: List<Account>,
        categories: List<Category>,
        allTags: List<com.osscabinet.ossWallet.domain.model.Tag> = emptyList(),
        baseCurrency: String,
        exchangeRates: ExchangeRateSnapshot,
        plannedPayments: List<UpcomingPaymentItem> = emptyList(),
        linkedTransactionIds: Map<Long, List<Long>> = emptyMap(),
        precision: Int = this.precision,
        allTxnBreakdown: Boolean = true,
        /**
         * When a caller renders only a capped slice of [transactions] (e.g. the dashboard's
         * Recent Activities card windows to the latest 20 rows for display) but still wants each
         * group's income/expense total to reflect every matching transaction - not just the ones
         * that made the rendered cut - pass the full, equally-filtered list here. A transaction
         * can be real and still pushed out of the capped slice by newer activity; the group total
         * must not silently drop it. Must carry the SAME filter as [transactions] (unlike
         * [absoluteHistory], which intentionally includes filter-excluded rows for balance
         * continuity) - otherwise totals would include rows the caller's filter was meant to
         * exclude. Defaults to null, which computes totals from [transactions] as before.
         */
        totalsBasis: List<TransactionWithBalance>? = null,
        /**
         * Balance of every ledger just before the window opened (accountId -> currency -> balance,
         * each in its own currency). Seeds the headers' running state so an account with no row in
         * the window still contributes its real balance, not zero. A ledger that does have rows is
         * anchored by its first row's before-balance instead, which is exact.
         */
        balanceBaseline: Map<String, Map<String, BigDecimal>> = emptyMap(),
    ): List<TransactionGroup> {
        val accountMap = accounts.associateBy { it.id }
        val categoryMap = categories.associateBy { it.id }
        val tagMap = allTags.associateBy { it.name }
        val tagUiModelCache =
            mutableMapOf<String, com.osscabinet.ossWallet.domain.model.TagUiModel>()

        // 1. Enrich Records (O(N))
        val enrichedTransactions = transactions.map { txWithBalance ->
            val tx = txWithBalance.transaction
            val amountInBase = if (tx.currency != baseCurrency) {
                CurrencyService.convertAmount(
                    tx.amount,
                    tx.currency,
                    baseCurrency,
                    exchangeRates,
                    precision
                )
            } else tx.amount

            ConfirmedTransactionUiModel(
                item = txWithBalance,
                accountName = accountMap[tx.accountId]?.name ?: "Unknown",
                accountCurrency = accountMap[tx.accountId]?.currencyCode ?: tx.currency,
                categoryName = categoryMap[tx.categoryId]?.name ?: "Uncategorized",
                categoryIcon = categoryMap[tx.categoryId]?.iconName,
                categoryColor = categoryMap[tx.categoryId]?.colorHex ?: 0,
                tags = tx.tags.map { name ->
                    tagUiModelCache.getOrPut(name) {
                        com.osscabinet.ossWallet.domain.model.TagUiModel(
                            name,
                            tagMap[name]?.colorHex ?: -1
                        )
                    }
                },
                amountInBase = amountInBase,
                linkedTransactionIds = linkedTransactionIds[tx.id] ?: emptyList()
            )
        }

        val enrichedPlanned = plannedPayments.map { item ->
            val pp = item.plannedPayment
            val amountInBase = if (pp.currency != baseCurrency) {
                CurrencyService.convertAmount(
                    pp.amount,
                    pp.currency,
                    baseCurrency,
                    exchangeRates,
                    precision
                )
            } else pp.amount

            PlannedPaymentUiModel(
                paymentId = pp.id,
                occurrenceId = item.occurrenceId,
                timestamp = item.scheduledDate,
                amount = pp.amount,
                currency = pp.currency,
                categoryName = categoryMap[pp.categoryId]?.name ?: "Uncategorized",
                categoryIcon = categoryMap[pp.categoryId]?.iconName,
                categoryColor = categoryMap[pp.categoryId]?.colorHex ?: 0,
                accountName = accountMap[pp.accountId]?.name ?: "Unknown",
                accountCurrency = accountMap[pp.accountId]?.currencyCode ?: pp.currency,
                note = pp.note,
                tags = pp.tags.map { name ->
                    tagUiModelCache.getOrPut(name) {
                        com.osscabinet.ossWallet.domain.model.TagUiModel(
                            name,
                            tagMap[name]?.colorHex ?: -1
                        )
                    }
                },
                amountInBase = amountInBase,
                isOverdue = item.isOverdue
            )
        }

        val allItems: List<RecordUiModel> =
            (enrichedTransactions + enrichedPlanned).sortedByDescending { it.timestamp }
        val groupsMap = allItems.groupBy { getGroupKey(it.timestamp, groupingType) }
        val totalsBasisGroupsMap = totalsBasis?.groupBy { getGroupKey(it.transaction.timestamp, groupingType) }

        // 2. Optimized O(N) Balance Calculation for Headers using Anchor & Delta
        val sortedHistory = absoluteHistory.sortedWith(compareBy({ it.transaction.timestamp }, { it.transaction.id }))
        val sortedGroupKeys = groupsMap.keys.sorted()

        val openingBalancesMap = mutableMapOf<String, Map<String, BigDecimal>>()
        val closingBalancesMap = mutableMapOf<String, Map<String, BigDecimal>>()

        // One running balance per (account, currency) ledger, in that currency's own units.
        val ledgerBalances = mutableMapOf<Pair<String, String>, BigDecimal>()
        balanceBaseline.forEach { (accountId, byCurrency) ->
            byCurrency.forEach { (currency, balance) -> ledgerBalances[accountId to currency] = balance }
        }
        // A ledger that has rows is anchored by its first row's balance-before, which comes from the
        // full ledger and so stays exact even if the baseline was cut at a tied timestamp. The
        // baseline only has to cover ledgers with no row in the window. Rows without per-currency
        // balances (not built by LedgerService) fall back to the blended account-currency balance,
        // keyed under the account's currency.
        val anchored = mutableSetOf<Pair<String, String>>()
        sortedHistory.forEach { row ->
            val accountId = row.transaction.accountId ?: return@forEach
            val ledger = ledgerOf(row, accountMap, baseCurrency)
            val ledgerKey = accountId to ledger.currency
            if (anchored.add(ledgerKey)) ledgerBalances[ledgerKey] = ledger.before
        }

        fun captureBalances(): Map<String, BigDecimal> {
            val balancesByCurrency = mutableMapOf<String, BigDecimal>()
            ledgerBalances.forEach { (ledgerKey, balance) ->
                val currency = ledgerKey.second
                balancesByCurrency[currency] = (balancesByCurrency[currency] ?: BigDecimal.ZERO).add(balance)
            }
            return balancesByCurrency
        }

        var historyIdx = 0
        sortedGroupKeys.forEach { key ->
            openingBalancesMap[key] = captureBalances()

            while (historyIdx < sortedHistory.size) {
                val txWithBalance = sortedHistory[historyIdx]
                val txKey = getGroupKey(txWithBalance.transaction.timestamp, groupingType)
                if (txKey > key) break

                txWithBalance.transaction.accountId?.let { accId ->
                    val ledger = ledgerOf(txWithBalance, accountMap, baseCurrency)
                    ledgerBalances[accId to ledger.currency] = ledger.after
                }
                historyIdx++
            }

            closingBalancesMap[key] = captureBalances()
        }

        // 3. Final Group Construction
        return groupsMap.keys.sortedDescending().map { key ->
            val groupItems = groupsMap[key] ?: emptyList()
            val opening = openingBalancesMap[key] ?: emptyMap()
            val closing = closingBalancesMap[key] ?: emptyMap()

            val totalsTransactions = totalsBasisGroupsMap?.get(key)?.map { it.transaction }
                ?: groupItems.filterIsInstance<ConfirmedTransactionUiModel>()
                    .map { it.item.transaction }
            val summaryByCurrency = AggregationService.calculateSummaryByCurrency(totalsTransactions)
            val incomeByCurrency = summaryByCurrency.mapValues { it.value.income }
            val expenseByCurrency = summaryByCurrency.mapValues { it.value.expense }

            val incomeBase = CurrencyService.calculateTotalInCurrency(
                incomeByCurrency,
                baseCurrency,
                exchangeRates,
                precision
            )
            val expenseBase = CurrencyService.calculateTotalInCurrency(
                expenseByCurrency,
                baseCurrency,
                exchangeRates,
                precision
            )
            val totalOpeningBase = CurrencyService.calculateTotalInCurrency(
                opening,
                baseCurrency,
                exchangeRates,
                precision
            )
            val totalClosingBase = CurrencyService.calculateTotalInCurrency(
                closing,
                baseCurrency,
                exchangeRates,
                precision
            )

            TransactionGroup(
                key = key,
                headerData = GroupHeaderData(
                    title = formatGroupTitle(key, groupingType),
                    subtitle = formatGroupSubtitle(key, groupingType),
                    incomeByCurrency = incomeByCurrency,
                    expenseByCurrency = expenseByCurrency,
                    openingBalancesByCurrency = opening,
                    closingBalancesByCurrency = closing,
                    allCurrencies = (incomeByCurrency.keys + expenseByCurrency.keys + opening.keys + closing.keys).distinct()
                        .sorted(),
                    incomeBase = incomeBase,
                    expenseBase = expenseBase,
                    netBase = incomeBase.add(expenseBase),
                    totalOpeningBalanceBase = totalOpeningBase,
                    totalClosingBalanceBase = totalClosingBase
                ),
                transactions = groupItems
            )
        }
    }

    private data class LedgerPosition(val currency: String, val before: BigDecimal, val after: BigDecimal)

    /** The (currency, before, after) of the ledger a history row belongs to. */
    private fun ledgerOf(
        row: TransactionWithBalance,
        accountMap: Map<String, Account>,
        baseCurrency: String
    ): LedgerPosition {
        val before = row.currencyBalanceBefore
        val after = row.currencyBalanceAfter
        return if (before != null && after != null) {
            LedgerPosition(row.transaction.currency, before, after)
        } else {
            val accountCurrency = accountMap[row.transaction.accountId]?.currencyCode ?: baseCurrency
            LedgerPosition(accountCurrency, row.balanceBefore, row.balanceAfter)
        }
    }

    private fun formatGroupTitle(key: String, groupingType: TransactionGroupingType): String {
        return when (groupingType) {
            TransactionGroupingType.BY_DAY -> {
                val date = LocalDate.parse(key)
                val today = LocalDate.now(systemZoneId)
                when (date) {
                    today -> "Today"
                    today.minusDays(1) -> "Yesterday"
                    else -> date.dayOfWeek.getDisplayName(
                        java.time.format.TextStyle.FULL,
                        Locale.getDefault()
                    )
                }
            }

            TransactionGroupingType.BY_WEEK -> "WEEK ${key.split("-W")[1]}"
        }
    }

    private fun formatGroupSubtitle(key: String, groupingType: TransactionGroupingType): String {
        return when (groupingType) {
            TransactionGroupingType.BY_DAY -> LocalDate.parse(key).format(dateFormatter)
            TransactionGroupingType.BY_WEEK -> {
                val parts = key.split("-W")
                val year = parts[0].toInt()
                val week = parts[1].toInt()
                val start = LocalDate.now(systemZoneId).withYear(year)
                    .with(weekFields.weekOfWeekBasedYear(), week.toLong())
                    .with(weekFields.dayOfWeek(), 1)
                "${start.format(shortDateFormatter)} - ${start.plusDays(6).format(dateFormatter)}"
            }
        }
    }

}

data class TimeBucket(val start: Long, val end: Long)

data class TrajectoryPoint<K>(
    val key: K,
    val income: BigDecimal,
    val expense: BigDecimal,
    val totalAmount: BigDecimal,
    val cumulativeBalance: BigDecimal,
    val transactionCount: Int
)
