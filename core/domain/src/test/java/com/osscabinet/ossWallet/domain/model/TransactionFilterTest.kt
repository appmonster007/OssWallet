package com.osscabinet.ossWallet.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransactionFilterTest {

    @Test fun `merging two unconstrained filters stays unconstrained`() {
        val result = TransactionFilter().merge(TransactionFilter())
        assertNull(result.categoryIds)
        assertNull(result.accountIds)
    }

    @Test fun `merging unconstrained with a real set keeps the real set`() {
        val base = TransactionFilter(categoryIds = null)
        val other = TransactionFilter(categoryIds = setOf(1L, 2L))
        assertEquals(setOf(1L, 2L), base.merge(other).categoryIds)
    }

    @Test fun `merging a real set with unconstrained keeps the real set`() {
        val base = TransactionFilter(categoryIds = setOf(1L, 2L))
        val other = TransactionFilter(categoryIds = null)
        assertEquals(setOf(1L, 2L), base.merge(other).categoryIds)
    }

    @Test fun `merging an explicit empty set with a real filter stays explicitly empty`() {
        val base = TransactionFilter(categoryIds = emptySet())
        val other = TransactionFilter(categoryIds = setOf(1L, 2L))
        val merged = base.merge(other).categoryIds
        assertEquals(emptySet<Long>(), merged)
    }

    @Test fun `merging two overlapping sets intersects them`() {
        val base = TransactionFilter(accountIds = setOf("a", "b", "c"))
        val other = TransactionFilter(accountIds = setOf("b", "c", "d"))
        assertEquals(setOf("b", "c"), base.merge(other).accountIds)
    }

    @Test fun `select-all collapses to unconstrained`() {
        val all = setOf(1L, 2L, 3L)
        assertNull(all.asFilterSelection(all))
    }

    @Test fun `an explicit empty selection stays a non-null empty set`() {
        val all = setOf(1L, 2L, 3L)
        val result = emptySet<Long>().asFilterSelection(all)
        assertEquals(emptySet<Long>(), result)
        assertEquals(true, result != null)
    }

    @Test fun `a partial subset round-trips unchanged through asFilterSelection and orAll`() {
        val all = setOf(1L, 2L, 3L)
        val subset = setOf(1L, 3L)
        val stored = subset.asFilterSelection(all)
        assertEquals(subset, stored)
        assertEquals(subset, stored.orAll(all))
    }

    @Test fun `orAll shows everything checked when unconstrained, and nothing when explicitly empty`() {
        val all = setOf(1L, 2L, 3L)
        assertEquals(all, (null as Set<Long>?).orAll(all))
        assertEquals(emptySet<Long>(), emptySet<Long>().orAll(all))
    }

    @Test fun `select-all then deselect-all then reopen round trip for categoryIds`() {
        val all = setOf(10L, 20L, 30L)

        // Untouched filter: opening the sheet shows everything checked.
        var categoryIds: Set<Long>? = null
        assertEquals(all, categoryIds.orAll(all))

        // User taps "deselect all" (AeonSelectionSheet's Deselect = selectedIds - filteredIds).
        val deselected = all - all
        categoryIds = deselected.asFilterSelection(all)
        assertEquals(emptySet<Long>(), categoryIds)

        // Reopening the sheet must show nothing checked, not everything.
        assertEquals(emptySet<Long>(), categoryIds.orAll(all))

        // User taps "select all" again (selectedIds + filteredIds).
        val reselected = emptySet<Long>() + all
        categoryIds = reselected.asFilterSelection(all)
        assertNull(categoryIds)

        // A real partial subset round-trips as itself.
        val partial = setOf(10L, 30L)
        categoryIds = partial.asFilterSelection(all)
        assertEquals(partial, categoryIds)
        assertEquals(partial, categoryIds.orAll(all))
    }

    @Test fun `select-all then deselect-all then reopen round trip for paymentMethods`() {
        val all = setOf(PaymentMethod.CASH, PaymentMethod.CREDIT_CARD, PaymentMethod.BANK_TRANSFER)

        var methods: Set<PaymentMethod>? = null
        assertEquals(all, methods.orAll(all))

        val deselected = all - all
        methods = deselected.asFilterSelection(all)
        assertEquals(emptySet<PaymentMethod>(), methods)
        assertEquals(emptySet<PaymentMethod>(), methods.orAll(all))

        val reselected = emptySet<PaymentMethod>() + all
        methods = reselected.asFilterSelection(all)
        assertNull(methods)

        val partial = setOf(PaymentMethod.CASH)
        methods = partial.asFilterSelection(all)
        assertEquals(partial, methods)
        assertEquals(partial, methods.orAll(all))
    }

    @Test fun `overlayWith a set field replaces, not unions with, the base filter's value`() {
        val base = TransactionFilter(accountIds = setOf("accX"))
        val next = TransactionFilter(accountIds = setOf("accY"))
        assertEquals(setOf("accY"), base.overlayWith(next).accountIds)
    }

    @Test fun `overlayWith an explicit empty set field fully replaces a non-empty base value`() {
        val base = TransactionFilter(accountIds = setOf("accX"))
        val next = TransactionFilter(accountIds = emptySet())
        assertEquals(emptySet<String>(), base.overlayWith(next).accountIds)
    }

    @Test fun `overlayWith a null field keeps the base filter's value`() {
        val base = TransactionFilter(accountIds = setOf("accX"))
        val next = TransactionFilter(accountIds = null)
        assertEquals(setOf("accX"), base.overlayWith(next).accountIds)
    }

    @Test fun `overlayWith always takes the later timelineRange`() {
        val base = TransactionFilter(timelineRange = com.osscabinet.ossWallet.domain.model.timeline.TimelineRange.AllTime())
        val next = TransactionFilter(timelineRange = com.osscabinet.ossWallet.domain.model.timeline.TimelineRange.ThisPeriod(com.osscabinet.ossWallet.domain.model.timeline.ThisPeriodType.MONTH))
        assertEquals(next.timelineRange, base.overlayWith(next).timelineRange)
    }
}
