package com.osscabinet.ossWallet.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal

class TransactionWithBalanceTest {

    private fun tx(currency: String) = Transaction(
        id = 1, name = "t", amount = BigDecimal("-20"), timestamp = 1L, currency = currency,
        transactionType = TransactionType.EXPENSE, accountId = "A", categoryId = 1L
    )

    @Test
    fun `displayBalance uses the row's own currency ledger when a ledger produced it`() {
        val row = TransactionWithBalance(
            tx("EUR"), BigDecimal("1400"), BigDecimal("1380"),
            currencyBalanceBefore = BigDecimal("250"), currencyBalanceAfter = BigDecimal("230")
        )

        val balance = row.displayBalance(accountCurrency = "USD")

        assertEquals("EUR", balance.currency)
        assertEquals(0, BigDecimal("250").compareTo(balance.before))
        assertEquals(0, BigDecimal("230").compareTo(balance.after))
    }

    @Test
    fun `displayBalance falls back to the blended balance in the account currency`() {
        val row = TransactionWithBalance(tx("EUR"), BigDecimal("1400"), BigDecimal("1380"))

        val balance = row.displayBalance(accountCurrency = "USD")

        assertEquals("USD", balance.currency)
        assertEquals(0, BigDecimal("1400").compareTo(balance.before))
        assertEquals(0, BigDecimal("1380").compareTo(balance.after))
    }

    @Test
    fun `displayBalance needs both currency balances to use the ledger`() {
        val row = TransactionWithBalance(
            tx("EUR"), BigDecimal("1400"), BigDecimal("1380"), currencyBalanceBefore = BigDecimal("250")
        )

        assertEquals("USD", row.displayBalance("USD").currency)
    }
}
