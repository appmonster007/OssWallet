package com.osscabinet.ossWallet.data.web

import com.osscabinet.ossWallet.data.web.dto.TransactionDto
import com.osscabinet.ossWallet.domain.model.Transaction
import com.osscabinet.ossWallet.domain.model.TransactionType
import com.osscabinet.ossWallet.domain.model.TransactionWithBalance
import com.osscabinet.ossWallet.domain.model.timeline.GroupHeaderData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.math.BigDecimal

/** The helpers the web Records endpoint and the Recent Activities card share. */
class WebRecordsBalancesTest {

    private fun bd(v: String) = BigDecimal(v)

    private val dto = TransactionDto(
        id = 1, title = "Coffee", amount = -20.0, currency = "EUR", type = "EXPENSE",
        categoryId = 1L, categoryName = "Food", accountId = "A", accountName = "Wallet", date = 1L
    )

    private fun row(before: String?, after: String?) = TransactionWithBalance(
        transaction = Transaction(
            id = 1, name = "Coffee", amount = bd("-20"), timestamp = 1L, currency = "EUR",
            transactionType = TransactionType.EXPENSE, accountId = "A", categoryId = 1L
        ),
        balanceBefore = bd("1400"), balanceAfter = bd("1380"),
        currencyBalanceBefore = before?.let(::bd), currencyBalanceAfter = after?.let(::bd)
    )

    @Test
    fun `withLedgerBalances adds the row's own ledger balances`() {
        val result = dto.withLedgerBalances(row("250", "230"))

        assertEquals(250.0, result.balanceBefore!!, 0.0)
        assertEquals(230.0, result.balanceAfter!!, 0.0)
        assertEquals("EUR", result.currency)
    }

    @Test
    fun `withLedgerBalances leaves a row without a ledger untouched`() {
        assertSame(dto, dto.withLedgerBalances(null))
        assertSame(dto, dto.withLedgerBalances(row(null, null)))
    }

    @Test
    fun `withLedgerBalances needs both balances`() {
        val result = dto.withLedgerBalances(row("250", null))

        assertNull(result.balanceBefore)
        assertNull(result.balanceAfter)
    }

    @Test
    fun `toBalancesDto carries per-currency balances and base totals`() {
        val header = GroupHeaderData(
            title = "Today", subtitle = "",
            incomeByCurrency = emptyMap(), expenseByCurrency = emptyMap(),
            openingBalancesByCurrency = mapOf("USD" to bd("1000"), "EUR" to bd("250")),
            closingBalancesByCurrency = mapOf("USD" to bd("1000"), "EUR" to bd("230")),
            allCurrencies = listOf("EUR", "USD"),
            incomeBase = BigDecimal.ZERO, expenseBase = BigDecimal.ZERO, netBase = BigDecimal.ZERO,
            totalOpeningBalanceBase = bd("1500"), totalClosingBalanceBase = bd("1460")
        )

        val result = header.toBalancesDto(baseCurrency = "USD")

        assertEquals(250.0, result.openingBalances.getValue("EUR"), 0.0)
        assertEquals(230.0, result.closingBalances.getValue("EUR"), 0.0)
        assertEquals(1500.0, result.openingBalanceBase!!, 0.0)
        assertEquals(1460.0, result.closingBalanceBase!!, 0.0)
        assertEquals("USD", result.baseCurrency)
    }
}
