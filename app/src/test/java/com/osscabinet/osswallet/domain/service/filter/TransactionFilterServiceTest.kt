package com.osscabinet.ossWallet.domain.service.filter

import com.osscabinet.ossWallet.domain.model.PaymentMethod
import com.osscabinet.ossWallet.domain.model.Transaction
import com.osscabinet.ossWallet.domain.model.TransactionFilter
import com.osscabinet.ossWallet.domain.model.TransactionStatus
import com.osscabinet.ossWallet.domain.model.TransactionType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class TransactionFilterServiceTest {

    private fun tx(
        id: Long = 1,
        categoryId: Long = 100L,
        accountId: String = "acc1",
        type: TransactionType = TransactionType.EXPENSE,
        currency: String = "USD",
        status: TransactionStatus = TransactionStatus.CLEARED,
        paymentMethod: PaymentMethod = PaymentMethod.CASH,
        tags: Set<String> = emptySet()
    ) = Transaction(
        id = id,
        name = "t",
        amount = BigDecimal("10"),
        timestamp = 0L,
        currency = currency,
        transactionType = type,
        accountId = accountId,
        categoryId = categoryId,
        tags = tags,
        paymentMethod = paymentMethod,
        status = status
    )

    // categoryIds
    @Test fun `null categoryIds matches any transaction`() {
        assertTrue(TransactionFilterService.matches(tx(categoryId = 999L), TransactionFilter(categoryIds = null)))
    }

    @Test fun `empty categoryIds matches no transaction`() {
        assertFalse(TransactionFilterService.matches(tx(categoryId = 999L), TransactionFilter(categoryIds = emptySet())))
    }

    @Test fun `a real categoryIds subset matches only its members`() {
        val filter = TransactionFilter(categoryIds = setOf(1L, 2L))
        assertTrue(TransactionFilterService.matches(tx(categoryId = 1L), filter))
        assertFalse(TransactionFilterService.matches(tx(categoryId = 3L), filter))
    }

    // accountIds
    @Test fun `null accountIds matches any transaction`() {
        assertTrue(TransactionFilterService.matches(tx(accountId = "x"), TransactionFilter(accountIds = null)))
    }

    @Test fun `empty accountIds matches no transaction`() {
        assertFalse(TransactionFilterService.matches(tx(accountId = "x"), TransactionFilter(accountIds = emptySet())))
    }

    @Test fun `a real accountIds subset matches only its members`() {
        val filter = TransactionFilter(accountIds = setOf("a", "b"))
        assertTrue(TransactionFilterService.matches(tx(accountId = "a"), filter))
        assertFalse(TransactionFilterService.matches(tx(accountId = "c"), filter))
    }

    // paymentMethods
    @Test fun `null paymentMethods matches any transaction`() {
        assertTrue(TransactionFilterService.matches(tx(), TransactionFilter(paymentMethods = null)))
    }

    @Test fun `empty paymentMethods matches no transaction`() {
        assertFalse(TransactionFilterService.matches(tx(), TransactionFilter(paymentMethods = emptySet())))
    }

    @Test fun `a real paymentMethods subset matches only its members`() {
        val filter = TransactionFilter(paymentMethods = setOf(PaymentMethod.CASH))
        assertTrue(TransactionFilterService.matches(tx(paymentMethod = PaymentMethod.CASH), filter))
        assertFalse(TransactionFilterService.matches(tx(paymentMethod = PaymentMethod.CREDIT_CARD), filter))
    }

    // transactionTypes
    @Test fun `null transactionTypes matches any transaction`() {
        assertTrue(TransactionFilterService.matches(tx(type = TransactionType.INCOME), TransactionFilter(transactionTypes = null)))
    }

    @Test fun `empty transactionTypes matches no transaction`() {
        assertFalse(TransactionFilterService.matches(tx(), TransactionFilter(transactionTypes = emptySet())))
    }

    @Test fun `a real transactionTypes subset matches only its members`() {
        val filter = TransactionFilter(transactionTypes = setOf(TransactionType.EXPENSE))
        assertTrue(TransactionFilterService.matches(tx(type = TransactionType.EXPENSE), filter))
        assertFalse(TransactionFilterService.matches(tx(type = TransactionType.INCOME), filter))
    }

    // currencies
    @Test fun `null currencies matches any transaction`() {
        assertTrue(TransactionFilterService.matches(tx(currency = "EUR"), TransactionFilter(currencies = null)))
    }

    @Test fun `empty currencies matches no transaction`() {
        assertFalse(TransactionFilterService.matches(tx(currency = "EUR"), TransactionFilter(currencies = emptySet())))
    }

    @Test fun `a real currencies subset matches only its members`() {
        val filter = TransactionFilter(currencies = setOf("USD"))
        assertTrue(TransactionFilterService.matches(tx(currency = "USD"), filter))
        assertFalse(TransactionFilterService.matches(tx(currency = "EUR"), filter))
    }

    // statuses
    @Test fun `null statuses matches any transaction`() {
        assertTrue(TransactionFilterService.matches(tx(status = TransactionStatus.UNCLEARED), TransactionFilter(statuses = null)))
    }

    @Test fun `empty statuses matches no transaction`() {
        assertFalse(TransactionFilterService.matches(tx(), TransactionFilter(statuses = emptySet())))
    }

    @Test fun `a real statuses subset matches only its members`() {
        val filter = TransactionFilter(statuses = setOf(TransactionStatus.CLEARED))
        assertTrue(TransactionFilterService.matches(tx(status = TransactionStatus.CLEARED), filter))
        assertFalse(TransactionFilterService.matches(tx(status = TransactionStatus.UNCLEARED), filter))
    }

    // linkedTransactionIds
    @Test fun `null linkedTransactionIds matches any transaction`() {
        assertTrue(TransactionFilterService.matches(tx(id = 5L), TransactionFilter(linkedTransactionIds = null)))
    }

    @Test fun `empty linkedTransactionIds matches no transaction`() {
        assertFalse(TransactionFilterService.matches(tx(id = 5L), TransactionFilter(linkedTransactionIds = emptySet())))
    }

    @Test fun `a real linkedTransactionIds subset matches only its members`() {
        val filter = TransactionFilter(linkedTransactionIds = setOf(5L, 6L))
        assertTrue(TransactionFilterService.matches(tx(id = 5L), filter))
        assertFalse(TransactionFilterService.matches(tx(id = 7L), filter))
    }

    // tags (AND logic by default; explicit empty is a special "matches nothing" case)
    @Test fun `null tags matches any transaction`() {
        assertTrue(TransactionFilterService.matches(tx(tags = setOf("x")), TransactionFilter(tags = null)))
    }

    @Test fun `empty tags matches no transaction, even one with no tags`() {
        assertFalse(TransactionFilterService.matches(tx(tags = emptySet()), TransactionFilter(tags = emptySet())))
    }

    @Test fun `a real tags subset under AND logic requires all of them`() {
        val filter = TransactionFilter(tags = setOf("a", "b"), matchAllTags = true)
        assertTrue(TransactionFilterService.matches(tx(tags = setOf("a", "b", "c")), filter))
        assertFalse(TransactionFilterService.matches(tx(tags = setOf("a")), filter))
    }

    @Test fun `a real tags subset under OR logic requires any of them`() {
        val filter = TransactionFilter(tags = setOf("a", "b"), matchAllTags = false)
        assertTrue(TransactionFilterService.matches(tx(tags = setOf("a")), filter))
        assertFalse(TransactionFilterService.matches(tx(tags = setOf("c")), filter))
    }
}
