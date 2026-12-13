package com.osscabinet.ossWallet.data.web

import com.osscabinet.ossWallet.data.web.dto.CardPayloadDto
import com.osscabinet.ossWallet.domain.card.CardRenderData
import com.osscabinet.ossWallet.domain.model.Account
import com.osscabinet.ossWallet.domain.model.AccountStructureType
import com.osscabinet.ossWallet.domain.model.ConfirmedTransactionUiModel
import com.osscabinet.ossWallet.domain.model.Transaction
import com.osscabinet.ossWallet.domain.model.TransactionGroup
import com.osscabinet.ossWallet.domain.model.TransactionListState
import com.osscabinet.ossWallet.domain.model.TransactionType
import com.osscabinet.ossWallet.domain.model.TransactionWithBalance
import com.osscabinet.ossWallet.domain.model.settings.RecentActivitiesCardConfig
import com.osscabinet.ossWallet.domain.model.timeline.GroupHeaderData
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class WebRecentActivitiesPayloadTest {

    private fun bd(v: String) = BigDecimal(v)

    private val account = Account(
        id = "A", name = "Wallet", currencyCode = "USD",
        structureType = AccountStructureType.CASH, colorHex = "#000000", icon = "ic"
    )

    private fun row(withCurrencyLedger: Boolean) = ConfirmedTransactionUiModel(
        item = TransactionWithBalance(
            transaction = Transaction(
                id = 1, name = "Coffee", amount = bd("-20"), timestamp = 1L, currency = "EUR",
                transactionType = TransactionType.EXPENSE, accountId = "A", categoryId = 1L
            ),
            balanceBefore = bd("1400"), balanceAfter = bd("1380"),
            currencyBalanceBefore = if (withCurrencyLedger) bd("250") else null,
            currencyBalanceAfter = if (withCurrencyLedger) bd("230") else null
        ),
        accountName = "Wallet", accountCurrency = "USD",
        categoryName = "Food", categoryIcon = null, categoryColor = 0
    )

    private fun payload(withCurrencyLedger: Boolean): CardPayloadDto.RecentActivities {
        val header = GroupHeaderData(
            title = "Today", subtitle = "",
            incomeByCurrency = emptyMap(), expenseByCurrency = emptyMap(),
            openingBalancesByCurrency = mapOf("USD" to bd("1000"), "EUR" to bd("250")),
            closingBalancesByCurrency = mapOf("USD" to bd("1000"), "EUR" to bd("230")),
            allCurrencies = listOf("EUR", "USD"),
            incomeBase = BigDecimal.ZERO, expenseBase = BigDecimal.ZERO, netBase = BigDecimal.ZERO,
            totalOpeningBalanceBase = bd("1500"), totalClosingBalanceBase = bd("1460")
        )
        val data = CardRenderData.RecentActivities(
            config = RecentActivitiesCardConfig(
                cardId = "recent", showOpeningBalance = true, showClosingBalance = true
            ),
            listState = TransactionListState(
                groups = listOf(TransactionGroup("2024-01-01", header, listOf(row(withCurrencyLedger)))),
                isEmpty = false
            ),
            currency = "USD",
            exchangeRates = ExchangeRateSnapshot.EMPTY
        )
        return data.toPayloadDto(now = 0L, categoryMap = emptyMap(), accountMap = mapOf("A" to account))
            as CardPayloadDto.RecentActivities
    }

    @Test
    fun `group carries per-currency balances and base totals`() {
        val group = payload(withCurrencyLedger = true).groups.single()

        assertEquals(1000.0, group.openingBalances.getValue("USD"), 0.0)
        assertEquals(250.0, group.openingBalances.getValue("EUR"), 0.0)
        assertEquals(230.0, group.closingBalances.getValue("EUR"), 0.0)
        assertEquals(1500.0, group.openingBalanceBase!!, 0.0)
        assertEquals(1460.0, group.closingBalanceBase!!, 0.0)
    }

    @Test
    fun `row carries its own ledger balances in the transaction currency`() {
        val tx = payload(withCurrencyLedger = true).groups.single().transactions.single()

        assertEquals("EUR", tx.currency)
        assertEquals(250.0, tx.balanceBefore!!, 0.0)
        assertEquals(230.0, tx.balanceAfter!!, 0.0)
    }

    @Test
    fun `row without a currency ledger sends no balance rather than a mismatched one`() {
        val tx = payload(withCurrencyLedger = false).groups.single().transactions.single()

        assertNull(tx.balanceBefore)
        assertNull(tx.balanceAfter)
    }

    @Test
    fun `payload keeps the balance flags and sends the base currency`() {
        val payload = payload(withCurrencyLedger = true)

        assertTrue(payload.showOpeningBalance)
        assertTrue(payload.showClosingBalance)
        assertEquals("USD", payload.baseCurrency)
    }
}
