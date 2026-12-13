package com.osscabinet.ossWallet.domain.service.timeline

import com.osscabinet.ossWallet.domain.model.Account
import com.osscabinet.ossWallet.domain.model.AccountStructureType
import com.osscabinet.ossWallet.domain.model.EntryMode
import com.osscabinet.ossWallet.domain.model.PaymentSchedule
import com.osscabinet.ossWallet.domain.model.PlannedPayment
import com.osscabinet.ossWallet.domain.model.PlannedPaymentStatus
import com.osscabinet.ossWallet.domain.model.RecurrenceRule
import com.osscabinet.ossWallet.domain.model.RecurrenceType
import com.osscabinet.ossWallet.domain.model.Transaction
import com.osscabinet.ossWallet.domain.model.TransactionStatus
import com.osscabinet.ossWallet.domain.model.TransactionWithBalance
import com.osscabinet.ossWallet.domain.model.UpcomingPaymentItem
import com.osscabinet.ossWallet.domain.model.TransactionGroup
import com.osscabinet.ossWallet.domain.model.TransactionType
import com.osscabinet.ossWallet.domain.model.settings.TransactionGroupingType
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import com.osscabinet.ossWallet.domain.service.ledger.LedgerBaseline
import com.osscabinet.ossWallet.domain.service.ledger.LedgerService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class TimelineHeaderBalancesTest {

    private val day3 = 1_700_000_000_000L
    private val day4 = day3 + 24 * 60 * 60 * 1000L

    private fun bd(v: String) = BigDecimal(v)

    private fun assertBd(expected: String, actual: BigDecimal) =
        assertEquals("expected $expected but was $actual", 0, bd(expected).compareTo(actual))

    private fun account(id: String, currency: String) = Account(
        id = id, name = id, currencyCode = currency,
        structureType = AccountStructureType.CASH, colorHex = "#000000", icon = "ic"
    )

    private fun tx(id: Long, account: String, amount: String, currency: String, at: Long) = Transaction(
        id = id, name = "t$id", amount = bd(amount), timestamp = at, currency = currency,
        transactionType = if (amount.startsWith("-")) TransactionType.EXPENSE else TransactionType.INCOME,
        accountId = account, categoryId = 1000L
    )

    private val accounts = listOf(account("A", "USD"), account("B", "USD"))

    // A holds USD 1000 + EUR 200 and B holds USD 500 before the window; B has no row in it.
    private val baseline = LedgerBaseline(
        mapOf(
            "A" to mapOf("USD" to bd("1000"), "EUR" to bd("200")),
            "B" to mapOf("USD" to bd("500"))
        )
    )

    private val rows = listOf(
        tx(1, "A", "-100", "USD", day3),
        tx(2, "A", "50", "EUR", day3),
        tx(3, "A", "-20", "USD", day4)
    )

    private fun groups(withBaseline: Boolean, history: List<Transaction> = rows): List<TransactionGroup> {
        val ledger = LedgerService.withBalances(
            history,
            startingBalances = baseline.inAccountCurrency(accounts, "USD", ExchangeRateSnapshot.EMPTY),
            scale = 2,
            currencyStartingBalances = baseline.byAccountCurrency
        ) { if (it.currency == "USD") it.amount else BigDecimal.ZERO }
        return TimelineService.getGroupedData(
            transactions = ledger,
            absoluteHistory = ledger,
            groupingType = TransactionGroupingType.BY_DAY,
            accounts = accounts,
            categories = emptyList(),
            baseCurrency = "USD",
            exchangeRates = ExchangeRateSnapshot.EMPTY,
            balanceBaseline = if (withBaseline) baseline.byAccountCurrency else emptyMap()
        )
    }

    @Test
    fun `headers break balances down per currency and seed untouched accounts from the baseline`() {
        val result = groups(withBaseline = true).sortedBy { it.key }
        val first = result[0].headerData
        val second = result[1].headerData

        // USD: A 1000 + B 500 (untouched, baseline only); EUR: A 200.
        assertBd("1500", first.openingBalancesByCurrency.getValue("USD"))
        assertBd("200", first.openingBalancesByCurrency.getValue("EUR"))
        assertBd("1400", first.closingBalancesByCurrency.getValue("USD"))
        assertBd("250", first.closingBalancesByCurrency.getValue("EUR"))

        // Each day opens exactly where the previous day closed.
        assertEquals(first.closingBalancesByCurrency, second.openingBalancesByCurrency)
        assertBd("1380", second.closingBalancesByCurrency.getValue("USD"))
        assertBd("250", second.closingBalancesByCurrency.getValue("EUR"))
    }

    @Test
    fun `without a baseline touched ledgers still seed from their first row`() {
        val first = groups(withBaseline = false).minByOrNull { it.key }!!.headerData

        // A's ledgers are recovered from its rows; B has no rows so it can only come from the baseline.
        assertBd("1000", first.openingBalancesByCurrency.getValue("USD"))
        assertBd("200", first.openingBalancesByCurrency.getValue("EUR"))
        assertNull(first.openingBalancesByCurrency["GBP"])
    }

    @Test
    fun `a ledger's own rows win over a baseline cut at a tied timestamp`() {
        val ledger = LedgerService.withBalances(
            rows, mapOf("A" to bd("1400")), scale = 2,
            currencyStartingBalances = baseline.byAccountCurrency
        ) { if (it.currency == "USD") it.amount else BigDecimal.ZERO }
        // A stale A/USD baseline (999) must not displace the exact balance carried by A's first row.
        val stale = mapOf(
            "A" to mapOf("USD" to bd("999"), "EUR" to bd("200")),
            "B" to mapOf("USD" to bd("500"))
        )

        val first = TimelineService.getGroupedData(
            transactions = ledger, absoluteHistory = ledger,
            groupingType = TransactionGroupingType.BY_DAY, accounts = accounts, categories = emptyList(),
            baseCurrency = "USD", exchangeRates = ExchangeRateSnapshot.EMPTY, balanceBaseline = stale
        ).minByOrNull { it.key }!!.headerData

        assertBd("1500", first.openingBalancesByCurrency.getValue("USD"))
    }

    @Test
    fun `base-currency totals convert each currency at the supplied rates`() {
        // EUR rate 0.5 per USD, so 200 EUR is 400 USD.
        val rates = ExchangeRateSnapshot("USD", mapOf("EUR" to bd("0.5")))
        val ledger = LedgerService.withBalances(
            rows, mapOf("A" to bd("1400")), scale = 2,
            currencyStartingBalances = baseline.byAccountCurrency
        ) { it.amount }

        val first = TimelineService.getGroupedData(
            transactions = ledger, absoluteHistory = ledger,
            groupingType = TransactionGroupingType.BY_DAY, accounts = accounts, categories = emptyList(),
            baseCurrency = "USD", exchangeRates = rates, balanceBaseline = baseline.byAccountCurrency
        ).minByOrNull { it.key }!!.headerData

        assertBd("1900", first.totalOpeningBalanceBase) // 1500 USD + 200 EUR * 2
        assertBd("1900", first.totalClosingBalanceBase) // -100 USD and +50 EUR (= +100 USD) cancel
    }

    @Test
    fun `weekly grouping spans days and still opens at the baseline`() {
        val ledger = LedgerService.withBalances(
            rows, emptyMap(), scale = 2, currencyStartingBalances = baseline.byAccountCurrency
        ) { it.amount }

        val groups = TimelineService.getGroupedData(
            transactions = ledger, absoluteHistory = ledger,
            groupingType = TransactionGroupingType.BY_WEEK, accounts = accounts, categories = emptyList(),
            baseCurrency = "USD", exchangeRates = ExchangeRateSnapshot.EMPTY,
            balanceBaseline = baseline.byAccountCurrency
        ).sortedBy { it.key }

        val first = groups.first().headerData
        val last = groups.last().headerData
        assertBd("1500", first.openingBalancesByCurrency.getValue("USD"))
        assertBd("1380", last.closingBalancesByCurrency.getValue("USD"))
        assertBd("250", last.closingBalancesByCurrency.getValue("EUR"))
    }

    @Test
    fun `rows without per-currency balances fall back to the account currency`() {
        val legacy = listOf(
            TransactionWithBalance(tx(1, "A", "-100", "USD", day3), bd("1000"), bd("900")),
            TransactionWithBalance(tx(2, "A", "-20", "USD", day4), bd("900"), bd("880"))
        )

        val groups = TimelineService.getGroupedData(
            transactions = legacy, absoluteHistory = legacy,
            groupingType = TransactionGroupingType.BY_DAY, accounts = accounts, categories = emptyList(),
            baseCurrency = "USD", exchangeRates = ExchangeRateSnapshot.EMPTY
        ).sortedBy { it.key }

        assertBd("1000", groups.first().headerData.openingBalancesByCurrency.getValue("USD"))
        assertBd("880", groups.last().headerData.closingBalancesByCurrency.getValue("USD"))
    }

    @Test
    fun `an untouched ledger appears in every header while a touched one moves`() {
        val groups = groups(withBaseline = true).sortedBy { it.key }

        groups.forEach { group ->
            // B (USD 500) has no row anywhere, so it is in every opening and closing USD total.
            assertTrue(group.headerData.openingBalancesByCurrency.getValue("USD") >= bd("500"))
            assertTrue(group.headerData.closingBalancesByCurrency.getValue("USD") >= bd("500"))
        }
    }

    @Test
    fun `no history and no baseline produce no groups`() {
        val result = TimelineService.getGroupedData(
            transactions = emptyList(), absoluteHistory = emptyList(),
            groupingType = TransactionGroupingType.BY_DAY, accounts = accounts, categories = emptyList(),
            baseCurrency = "USD", exchangeRates = ExchangeRateSnapshot.EMPTY,
            balanceBaseline = baseline.byAccountCurrency
        )

        assertTrue(result.isEmpty())
    }

    @Test
    fun `a planned-only group after the history carries the last closing balances forward`() {
        val ledger = LedgerService.withBalances(
            rows, emptyMap(), scale = 2, currencyStartingBalances = baseline.byAccountCurrency
        ) { it.amount }
        val later = day4 + 10 * 24 * 60 * 60 * 1000L
        val planned = listOf(
            UpcomingPaymentItem(
                plannedPayment = PlannedPayment(
                    id = 1L, name = "Rent", categoryId = 1L, amount = bd("10"),
                    entryMode = EntryMode.EXPENSE, currency = "USD",
                    schedule = PaymentSchedule(
                        recurrenceRule = RecurrenceRule(RecurrenceType.DAILY),
                        startDate = later, nextDueDate = later
                    ),
                    status = PlannedPaymentStatus.ACTIVE, transactionStatus = TransactionStatus.CLEARED
                ),
                scheduledDate = later, isOverdue = false
            )
        )

        val groups = TimelineService.getGroupedData(
            transactions = ledger, absoluteHistory = ledger,
            groupingType = TransactionGroupingType.BY_DAY, accounts = accounts, categories = emptyList(),
            baseCurrency = "USD", exchangeRates = ExchangeRateSnapshot.EMPTY,
            plannedPayments = planned, balanceBaseline = baseline.byAccountCurrency
        ).sortedBy { it.key }

        val plannedGroup = groups.last().headerData
        assertEquals(3, groups.size)
        assertEquals(groups[1].headerData.closingBalancesByCurrency, plannedGroup.openingBalancesByCurrency)
        assertEquals(plannedGroup.openingBalancesByCurrency, plannedGroup.closingBalancesByCurrency)
    }
}
