package com.osscabinet.ossWallet.domain.service.timeline

import com.osscabinet.ossWallet.domain.model.UpcomingPaymentItem
import com.osscabinet.ossWallet.domain.model.settings.TransactionGroupingType
import com.osscabinet.ossWallet.domain.model.PlannedPayment
import com.osscabinet.ossWallet.domain.model.EntryMode
import com.osscabinet.ossWallet.domain.model.PaymentSchedule
import com.osscabinet.ossWallet.domain.model.RecurrenceRule
import com.osscabinet.ossWallet.domain.model.RecurrenceType
import com.osscabinet.ossWallet.domain.model.PlannedPaymentStatus
import com.osscabinet.ossWallet.domain.model.TransactionStatus
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import org.junit.Test
import org.junit.Assert.*
import java.math.BigDecimal

class TimelineServiceTest {

    private fun txAt(id: Long, timestamp: Long) =
        com.osscabinet.ossWallet.domain.model.TransactionWithBalance(
            transaction = com.osscabinet.ossWallet.domain.model.Transaction(
                id = id,
                name = "tx$id",
                amount = BigDecimal.TEN,
                timestamp = timestamp,
                currency = "USD",
                transactionType = com.osscabinet.ossWallet.domain.model.TransactionType.EXPENSE,
                accountId = "acc1",
                categoryId = com.osscabinet.ossWallet.domain.model.Category.SYSTEM_OTHERS
            ),
            balanceBefore = BigDecimal.ZERO,
            balanceAfter = BigDecimal.ZERO
        )

    @Test
    fun `getGroupedData handles empty transactions with planned payments without crashing`() {
        val now = System.currentTimeMillis()
        val planned = listOf(
            UpcomingPaymentItem(
                plannedPayment = PlannedPayment(
                    id = 1L,
                    name = "Test Planned",
                    categoryId = 1L,
                    amount = BigDecimal("10.00"),
                    entryMode = EntryMode.EXPENSE,
                    currency = "USD",
                    schedule = PaymentSchedule(
                        recurrenceRule = RecurrenceRule(RecurrenceType.DAILY),
                        startDate = now,
                        nextDueDate = now
                    ),
                    status = PlannedPaymentStatus.ACTIVE,
                    transactionStatus = TransactionStatus.CLEARED
                ),
                scheduledDate = now,
                isOverdue = false
            )
        )

        val result = TimelineService.getGroupedData(
            transactions = emptyList(),
            absoluteHistory = emptyList(),
            groupingType = TransactionGroupingType.BY_DAY,
            accounts = emptyList(),
            categories = emptyList(),
            baseCurrency = "USD",
            exchangeRates = ExchangeRateSnapshot.EMPTY,
            plannedPayments = planned
        )

        assertNotNull(result)
        assertEquals(1, result.size)
        assertEquals(1, result[0].transactions.size)
        // Header title should be "Today" (since now is today)
        assertEquals("Today", result[0].headerData.title)
    }

    @Test
    fun `group with no confirmed transactions reports a Today header with zero income and expense`() {
        val now = System.currentTimeMillis()
        // A group containing only a planned payment (no confirmed transactions) must
        // still produce a valid header with zero income/expense, not crash.
        val planned = listOf(
            UpcomingPaymentItem(
                plannedPayment = PlannedPayment(
                    id = 1L,
                    name = "Test Planned",
                    categoryId = 1L,
                    amount = BigDecimal("10.00"),
                    entryMode = EntryMode.EXPENSE,
                    currency = "USD",
                    schedule = PaymentSchedule(
                        recurrenceRule = RecurrenceRule(RecurrenceType.DAILY),
                        startDate = now,
                        nextDueDate = now
                    ),
                    status = PlannedPaymentStatus.ACTIVE,
                    transactionStatus = TransactionStatus.CLEARED
                ),
                scheduledDate = now,
                isOverdue = false
            )
        )

        val result = TimelineService.getGroupedData(
            transactions = emptyList(),
            absoluteHistory = emptyList(),
            groupingType = TransactionGroupingType.BY_DAY,
            accounts = emptyList(),
            categories = emptyList(),
            baseCurrency = "USD",
            exchangeRates = ExchangeRateSnapshot.EMPTY,
            plannedPayments = planned
        )

        assertEquals(1, result.size)
        val headerData = result[0].headerData
        assertEquals("Today", headerData.title)
        assertEquals(0, headerData.incomeBase.compareTo(BigDecimal.ZERO))
        assertEquals(0, headerData.expenseBase.compareTo(BigDecimal.ZERO))
    }

    @Test
    fun `running balances start at zero and carry the opening balance row forward`() {
        val day1 = 1_700_000_000_000L
        val day2 = day1 + 2 * 24 * 60 * 60 * 1000L
        val account = com.osscabinet.ossWallet.domain.model.Account(
            id = "acc1",
            name = "Cash",
            currencyCode = "USD",
            structureType = com.osscabinet.ossWallet.domain.model.AccountStructureType.CASH,
            colorHex = "#000000",
            icon = "ic"
        )
        // balanceAfter is the running balance the repository computes from the account's first row
        fun row(
            id: Long,
            amount: String,
            after: String,
            ts: Long,
            type: com.osscabinet.ossWallet.domain.model.TransactionType,
            category: Long
        ) =
            com.osscabinet.ossWallet.domain.model.TransactionWithBalance(
                transaction = com.osscabinet.ossWallet.domain.model.Transaction(
                    id = id,
                    name = "row$id",
                    amount = BigDecimal(amount),
                    timestamp = ts,
                    currency = "USD",
                    transactionType = type,
                    accountId = "acc1",
                    categoryId = category
                ),
                balanceBefore = BigDecimal.ZERO,
                balanceAfter = BigDecimal(after)
            )
        val history = listOf(
            row(1L, "1000", "1000", day1, com.osscabinet.ossWallet.domain.model.TransactionType.INCOME,
                com.osscabinet.ossWallet.domain.model.Category.SYSTEM_INITIAL_BALANCE),
            row(2L, "-200", "800", day2, com.osscabinet.ossWallet.domain.model.TransactionType.EXPENSE,
                com.osscabinet.ossWallet.domain.model.Category.SYSTEM_OTHERS)
        )

        val groups = TimelineService.getGroupedData(
            transactions = history,
            absoluteHistory = history,
            groupingType = TransactionGroupingType.BY_DAY,
            accounts = listOf(account),
            categories = emptyList(),
            baseCurrency = "USD",
            exchangeRates = ExchangeRateSnapshot.EMPTY
        )

        val openingDay = groups.single { it.headerData.incomeBase.signum() != 0 }.headerData
        assertEquals(0, BigDecimal.ZERO.compareTo(openingDay.openingBalancesByCurrency["USD"]))
        assertEquals(0, BigDecimal("1000").compareTo(openingDay.closingBalancesByCurrency["USD"]))

        val expenseDay = groups.single { it.headerData.expenseBase.signum() != 0 }.headerData
        assertEquals(0, BigDecimal("1000").compareTo(expenseDay.openingBalancesByCurrency["USD"]))
        assertEquals(0, BigDecimal("800").compareTo(expenseDay.closingBalancesByCurrency["USD"]))
    }

    @Test
    fun `getRangeForThis BIWEEKLY returns 14-day window`() {
        val now = System.currentTimeMillis()
        val (start, end) = TimelineService.getRangeForThis(
            com.osscabinet.ossWallet.domain.model.timeline.ThisPeriodType.BIWEEKLY,
            referenceTime = now
        )
        assertTrue(start <= now)
        assertTrue(end >= now)
        assertTrue(end - start >= 13 * 86400000L)
    }

    @Test
    fun `getDateRange for TimelineRange Periodic calculates correct period bounds and shifts`() {
        val startMs = 1_700_000_000_000L
        val rule = RecurrenceRule(RecurrenceType.EVERY_N_WEEKS, interval = 2)
        val range = com.osscabinet.ossWallet.domain.model.timeline.TimelineRange.Periodic(
            recurrenceRule = rule,
            startDate = startMs,
            offset = 0
        )

        val (start, end) = TimelineService.getDateRange(range, referenceTime = startMs + 86400000L * 3)
        assertNotNull(start)
        assertNotNull(end)
        assertTrue(start!! <= startMs + 86400000L * 3)
        assertTrue(end!! >= startMs + 86400000L * 3)

        val shifted = TimelineService.shiftRange(range, 1) as com.osscabinet.ossWallet.domain.model.timeline.TimelineRange.Periodic
        assertEquals(1, shifted.offset)
    }

    // region capToRecentFeed

    @Test
    fun `capToRecentFeed returns the list unchanged when at or below minimumCount`() {
        val now = 10_000_000_000L
        val list = (1L..5L).map { txAt(it, now - it * 86_400_000L) }

        val result = TimelineService.capToRecentFeed(list, minimumCount = 20, referenceTime = now)

        assertEquals(list, result)
    }

    @Test
    fun `capToRecentFeed falls back to minimumCount when the recent window is empty`() {
        val now = 10_000_000_000L
        // 30 rows, all 100+ days old - none fall inside the default 7-day window.
        val list = (1L..30L).map { txAt(it, now - (100L + it) * 86_400_000L) }
            .sortedByDescending { it.transaction.timestamp }

        val result = TimelineService.capToRecentFeed(list, referenceTime = now)

        assertEquals(20, result.size)
        assertEquals(list.take(20), result)
    }

    @Test
    fun `capToRecentFeed extends past minimumCount to cover every row inside the window`() {
        val now = 10_000_000_000L
        // 25 rows inside the trailing 7 days, 5 rows well outside it.
        val recent = (1L..25L).map { txAt(it, now - it * 60_000L) }
        val old = (26L..30L).map { txAt(it, now - (100L + it) * 86_400_000L) }
        val list = (recent + old).sortedByDescending { it.transaction.timestamp }

        val result = TimelineService.capToRecentFeed(list, referenceTime = now)

        assertEquals(25, result.size)
        assertEquals(recent.sortedByDescending { it.transaction.timestamp }, result)
    }

    @Test
    fun `capToRecentFeed includes a row exactly at the window cutoff`() {
        val now = 10_000_000_000L
        val windowDays = 1L
        val cutoff = now - windowDays * 86_400_000L
        val list = listOf(
            txAt(1L, now),           // inside the window
            txAt(2L, cutoff),        // exactly at the cutoff - must be included
            txAt(3L, cutoff - 1L)    // just past the cutoff - must be excluded
        )

        val result = TimelineService.capToRecentFeed(
            list,
            minimumCount = 1,
            windowDays = windowDays,
            referenceTime = now
        )

        assertEquals(listOf(1L, 2L), result.map { it.transaction.id })
    }

    @Test
    fun `capToRecentFeed honors a custom minimumCount larger than the window's contents`() {
        val now = 10_000_000_000L
        // Only 2 rows fall inside the window; minimumCount asks for 5.
        val list = listOf(
            txAt(1L, now),
            txAt(2L, now - 60_000L),
            txAt(3L, now - 100L * 86_400_000L),
            txAt(4L, now - 101L * 86_400_000L),
            txAt(5L, now - 102L * 86_400_000L),
            txAt(6L, now - 103L * 86_400_000L)
        )

        val result = TimelineService.capToRecentFeed(list, minimumCount = 5, referenceTime = now)

        assertEquals(5, result.size)
        assertEquals(list.take(5), result)
    }

    @Test
    fun `capToRecentFeed on an empty list returns an empty list`() {
        assertTrue(TimelineService.capToRecentFeed(emptyList()).isEmpty())
    }

    // endregion

    // region BY_WEEK grouping near a week-based-year boundary

    @Test
    fun `BY_WEEK header shows the correct year for a transaction near the year boundary`() {
        // Jan 1, 2027 is a Friday - under ISO week rules it falls in week 53 of week-based-year
        // 2026, not calendar year 2027. getGroupKey must key it "2026-W53", and
        // formatGroupSubtitle must print a header whose year matches that key, not a mismatched
        // "2027" derived from the plain calendar year of a transaction stamped on that date.
        val zone = TimelineService.systemZoneId
        val boundaryDate = java.time.LocalDate.of(2027, 1, 1)
        val ts = boundaryDate.atStartOfDay(zone).toInstant().toEpochMilli()

        val tx = com.osscabinet.ossWallet.domain.model.TransactionWithBalance(
            transaction = com.osscabinet.ossWallet.domain.model.Transaction(
                id = 1L,
                name = "boundary",
                amount = BigDecimal.TEN,
                timestamp = ts,
                currency = "USD",
                transactionType = com.osscabinet.ossWallet.domain.model.TransactionType.EXPENSE,
                accountId = "acc1",
                categoryId = com.osscabinet.ossWallet.domain.model.Category.SYSTEM_OTHERS
            ),
            balanceBefore = BigDecimal.ZERO,
            balanceAfter = BigDecimal.ZERO
        )

        val groups = TimelineService.getGroupedData(
            transactions = listOf(tx),
            absoluteHistory = listOf(tx),
            groupingType = TransactionGroupingType.BY_WEEK,
            accounts = emptyList(),
            categories = emptyList(),
            baseCurrency = "USD",
            exchangeRates = ExchangeRateSnapshot.EMPTY
        )

        assertEquals(1, groups.size)
        val weekFields = java.time.temporal.WeekFields.of(java.util.Locale.getDefault())
        val weekBasedYearField: java.time.temporal.TemporalField = weekFields.weekBasedYear()
        val expectedWeekBasedYear = boundaryDate.get(weekBasedYearField)
        assertTrue(groups[0].headerData.subtitle.endsWith(", $expectedWeekBasedYear"))
    }

    // endregion
}
