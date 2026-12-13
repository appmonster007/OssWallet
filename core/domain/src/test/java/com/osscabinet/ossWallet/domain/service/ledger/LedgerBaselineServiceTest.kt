package com.osscabinet.ossWallet.domain.service.ledger

import com.osscabinet.ossWallet.domain.model.Account
import com.osscabinet.ossWallet.domain.model.AccountStructureType
import com.osscabinet.ossWallet.domain.model.Transaction
import com.osscabinet.ossWallet.domain.model.TransactionFilter
import com.osscabinet.ossWallet.domain.model.query.AggregatedData
import com.osscabinet.ossWallet.domain.model.query.AggregationDimension
import com.osscabinet.ossWallet.domain.model.query.MetricConfig
import com.osscabinet.ossWallet.domain.model.query.TimeGranularity
import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import com.osscabinet.ossWallet.domain.service.query.AggregationPlanner
import com.osscabinet.ossWallet.domain.service.query.DatabaseQueryService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class LedgerBaselineServiceTest {

    private fun bd(v: String) = BigDecimal(v)

    private class FakeQueryService(
        private val result: Result<List<AggregatedData>>
    ) : DatabaseQueryService {
        var lastDimensions: List<AggregationDimension>? = null
        var lastFilter: TransactionFilter? = null
        var lastExcludeInternal: Boolean? = null

        override suspend fun aggregate(
            profileId: Int,
            dimensions: List<AggregationDimension>,
            metrics: List<MetricConfig>,
            filter: TransactionFilter,
            timeGranularity: TimeGranularity?,
            useCase: AggregationPlanner.UseCase,
            excludeInternalTransfers: Boolean
        ): Result<List<AggregatedData>> {
            lastDimensions = dimensions
            lastFilter = filter
            lastExcludeInternal = excludeInternalTransfers
            return result
        }

        override fun observeAggregate(
            profileId: Int,
            dimensions: List<AggregationDimension>,
            metrics: List<MetricConfig>,
            filter: TransactionFilter,
            timeGranularity: TimeGranularity?,
            useCase: AggregationPlanner.UseCase
        ): Flow<Result<List<AggregatedData>>> = flowOf(result)

        override fun observeFilteredTransactions(
            profileId: Int,
            filter: TransactionFilter,
            limit: Int?
        ): Flow<List<Transaction>> = flowOf(emptyList())

        override suspend fun getMinTransactionTimestamp(profileId: Int): Long? = null
    }

    private fun row(account: String, currency: String, income: String = "0", expense: String = "0") =
        AggregatedData(
            dimensions = mapOf(
                AggregationDimension.ACCOUNT to account,
                AggregationDimension.CURRENCY to currency
            ),
            metrics = mapOf("income" to bd(income), "expense" to bd(expense)),
            count = 1
        )

    @Test
    fun `before keys the net balance by account and currency`() = runBlocking {
        val service = FakeQueryService(
            Result.success(
                listOf(
                    row("A", "USD", income = "1500", expense = "-500"),
                    row("A", "EUR", income = "200"),
                    row("B", "USD", expense = "-40")
                )
            )
        )

        val baseline = LedgerBaselineService.before(service, 1, TransactionFilter(), windowStart = 1_000L).getOrThrow()

        assertEquals(0, bd("1000").compareTo(baseline.byAccountCurrency.getValue("A").getValue("USD")))
        assertEquals(0, bd("200").compareTo(baseline.byAccountCurrency.getValue("A").getValue("EUR")))
        assertEquals(0, bd("-40").compareTo(baseline.byAccountCurrency.getValue("B").getValue("USD")))
        assertEquals(
            listOf(AggregationDimension.ACCOUNT, AggregationDimension.CURRENCY),
            service.lastDimensions
        )
    }

    @Test
    fun `before queries everything strictly before the window and keeps only account scope`() = runBlocking {
        val service = FakeQueryService(Result.success(emptyList()))
        val filter = TransactionFilter(
            accountIds = setOf("A"),
            categoryIds = setOf(7L),
            timelineRange = TimelineRange.CustomRange(start = 500L, end = 9_999L)
        )

        LedgerBaselineService.before(service, 1, filter, windowStart = 1_000L)

        val sent = service.lastFilter!!
        assertEquals(setOf("A"), sent.accountIds)
        assertNull("display-only criteria must not narrow a balance", sent.categoryIds)
        val range = sent.timelineRange as TimelineRange.CustomRange
        assertNull("the baseline runs from the beginning of time", range.start)
        assertEquals(999L, range.end)
        assertEquals(false, service.lastExcludeInternal)
    }

    @Test
    fun `before passes a failure through`() = runBlocking {
        val boom = IllegalStateException("db closed")
        val result = LedgerBaselineService.before(
            FakeQueryService(Result.failure(boom)), 1, TransactionFilter(), windowStart = 1_000L
        )

        assertSame(boom, result.exceptionOrNull())
    }

    @Test
    fun `before returns an empty baseline when nothing precedes the window`() = runBlocking {
        val baseline = LedgerBaselineService.before(
            FakeQueryService(Result.success(emptyList())), 1, TransactionFilter(), windowStart = 1_000L
        ).getOrThrow()

        assertTrue(baseline.byAccountCurrency.isEmpty())
    }

    @Test
    fun `inAccountCurrency blends each account into its own currency`() {
        val baseline = LedgerBaseline(
            mapOf(
                "A" to mapOf("USD" to bd("1000"), "EUR" to bd("200")),
                "B" to mapOf("EUR" to bd("50"))
            )
        )
        val accounts = listOf(account("A", "USD"), account("B", "EUR"))
        // EUR rate 0.5 per USD: 1 EUR = 2 USD.
        val rates = ExchangeRateSnapshot("USD", mapOf("EUR" to bd("0.5")))

        val blended = baseline.inAccountCurrency(accounts, fallbackCurrency = "USD", rates = rates)

        assertEquals(0, bd("1400").compareTo(blended.getValue("A"))) // 1000 + 200 EUR * 2
        assertEquals(0, bd("50").compareTo(blended.getValue("B")))   // already in its own currency
    }

    @Test
    fun `inAccountCurrency uses the fallback currency for an unknown account`() {
        val baseline = LedgerBaseline(mapOf("ghost" to mapOf("USD" to bd("10"))))

        val blended = baseline.inAccountCurrency(emptyList(), "USD", ExchangeRateSnapshot.EMPTY)

        assertEquals(0, bd("10").compareTo(blended.getValue("ghost")))
    }

    @Test
    fun `EMPTY holds no ledgers`() {
        assertTrue(LedgerBaseline.EMPTY.byAccountCurrency.isEmpty())
        assertTrue(
            LedgerBaseline.EMPTY.inAccountCurrency(emptyList(), "USD", ExchangeRateSnapshot.EMPTY).isEmpty()
        )
    }

    private fun account(id: String, currency: String) = Account(
        id = id, name = id, currencyCode = currency,
        structureType = AccountStructureType.CASH, colorHex = "#000000", icon = "ic"
    )
}
