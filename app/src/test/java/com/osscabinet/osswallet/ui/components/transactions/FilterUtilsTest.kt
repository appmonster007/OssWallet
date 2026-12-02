package com.osscabinet.ossWallet.ui.components.transactions

import com.osscabinet.ossWallet.domain.model.TransactionFilter
import org.junit.Assert.assertEquals
import org.junit.Test

class FilterUtilsTest {

    @Test fun `countActiveFilters counts a warranty-only filter as one active criterion`() {
        val filter = TransactionFilter(hasWarranty = true)
        assertEquals(1, countActiveFilters(filter))
    }

    @Test fun `countActiveFilters counts a warranty expiration range as one active criterion`() {
        val filter = TransactionFilter(warrantyExpirationStart = 1L, warrantyExpirationEnd = 2L)
        assertEquals(1, countActiveFilters(filter))
    }

    @Test fun `countActiveFilters counts a linkedTransactionIds-only filter as one active criterion`() {
        val filter = TransactionFilter(linkedTransactionIds = setOf(1L, 2L))
        assertEquals(1, countActiveFilters(filter))
    }

    @Test fun `countActiveFilters is zero for the default filter`() {
        assertEquals(0, countActiveFilters(TransactionFilter()))
    }
}
