package com.osscabinet.ossWallet.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regression tests for FilterManager.mergeFilters' set-field union. TransactionViewModel always
 * keeps an always-present "base" layer whose set fields are untouched (null), alongside a
 * "manual"/"transient" layer carrying the user's real selection - the union must honor that real
 * selection rather than letting the base layer's null dominate it.
 */
class FilterManagerTest {

    @Test
    fun `a real constraint from one layer survives alongside an unconstrained base layer`() {
        val manager = FilterManager()
        manager.setFilter("base", TransactionFilter())
        manager.setFilter("manual", TransactionFilter(accountIds = setOf("acc1", "acc2")))

        assertEquals(setOf("acc1", "acc2"), manager.mergedFilter.value.accountIds)
    }

    @Test
    fun `an explicit empty selection from one layer survives alongside an unconstrained base layer`() {
        val manager = FilterManager()
        manager.setFilter("base", TransactionFilter())
        manager.setFilter("manual", TransactionFilter(accountIds = emptySet()))

        assertEquals(emptySet<String>(), manager.mergedFilter.value.accountIds)
    }

    @Test
    fun `when every layer is unconstrained the merge stays unconstrained`() {
        val manager = FilterManager()
        manager.setFilter("base", TransactionFilter())
        manager.setFilter("manual", TransactionFilter())

        assertNull(manager.mergedFilter.value.accountIds)
    }

    @Test
    fun `constraints from two layers union together`() {
        val manager = FilterManager()
        manager.setFilter("a", TransactionFilter(categoryIds = setOf(1L, 2L)))
        manager.setFilter("b", TransactionFilter(categoryIds = setOf(3L)))

        assertEquals(setOf(1L, 2L, 3L), manager.mergedFilter.value.categoryIds)
    }
}
