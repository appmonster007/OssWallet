package com.osscabinet.ossWallet.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regression tests for FilterManager's layered merge (see [TransactionFilter.overlayWith]).
 * TransactionViewModel/AccountDetailViewModel always keep an always-present "base"/"transient"
 * preset layer alongside a "manual" layer carrying the user's real, complete selection - the
 * later layer must fully override the earlier one field by field, not be unioned with it.
 */
class FilterManagerTest {

    @Test
    fun `a real constraint from the later layer survives alongside an unconstrained base layer`() {
        val manager = FilterManager()
        manager.setFilter("base", TransactionFilter())
        manager.setFilter("manual", TransactionFilter(accountIds = setOf("acc1", "acc2")))

        assertEquals(setOf("acc1", "acc2"), manager.mergedFilter.value.accountIds)
    }

    @Test
    fun `an explicit empty selection from the later layer survives alongside an unconstrained base layer`() {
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
    fun `a later layer fully overrides a preset layer's constraint on the same field`() {
        // Opening Records from Account Detail presets accountIds to the locked account; picking
        // a different account (or deselecting everything) in the sheet must replace that preset,
        // not get unioned with it - this is the exact bug reported when it unioned instead.
        val manager = FilterManager()
        manager.setFilter("transient", TransactionFilter(accountIds = setOf("accX")))
        manager.setFilter("manual", TransactionFilter(accountIds = setOf("accY")))

        assertEquals(setOf("accY"), manager.mergedFilter.value.accountIds)
    }

    @Test
    fun `deselecting everything in the later layer clears a preset layer's constraint`() {
        val manager = FilterManager()
        manager.setFilter("transient", TransactionFilter(accountIds = setOf("accX")))
        manager.setFilter("manual", TransactionFilter(accountIds = emptySet()))

        assertEquals(emptySet<String>(), manager.mergedFilter.value.accountIds)
    }

    @Test
    fun `clearing a field back to unconstrained in the later layer still falls back to the preset`() {
        // overlayWith treats null as "no opinion" - a later layer can only replace a field by
        // setting it to a concrete value (including empty), not by explicitly asking for null.
        // The preset layer's value is what's shown as "unconstrained" would otherwise collapse to.
        val manager = FilterManager()
        manager.setFilter("transient", TransactionFilter(accountIds = setOf("accX")))
        manager.setFilter("manual", TransactionFilter(accountIds = null))

        assertEquals(setOf("accX"), manager.mergedFilter.value.accountIds)
    }

    @Test
    fun `a later layer replaces, rather than unions with, an earlier layer's constraint on a different field type`() {
        val manager = FilterManager()
        manager.setFilter("a", TransactionFilter(categoryIds = setOf(1L, 2L)))
        manager.setFilter("b", TransactionFilter(categoryIds = setOf(3L)))

        assertEquals(setOf(3L), manager.mergedFilter.value.categoryIds)
    }

    @Test
    fun `removing the later layer falls back to the earlier layer's constraint`() {
        val manager = FilterManager()
        manager.setFilter("transient", TransactionFilter(accountIds = setOf("accX")))
        manager.setFilter("manual", TransactionFilter(accountIds = setOf("accY")))
        manager.removeFilter("manual")

        assertEquals(setOf("accX"), manager.mergedFilter.value.accountIds)
    }
}
