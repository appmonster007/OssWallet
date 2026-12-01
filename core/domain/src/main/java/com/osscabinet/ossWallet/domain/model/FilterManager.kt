package com.osscabinet.ossWallet.domain.model

import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Lightweight filter manager that layers multiple named TransactionFilters into a single
 * merged filter, in the order they were first added (see [mergeFilters]/[overlayWith]): a
 * later layer's explicitly set fields replace an earlier layer's, so e.g. a "manual" layer
 * added after a "base"/preset layer can fully override it field by field, not just add to it.
 * Adding/removing filters automatically recomputes the merged filter.
 */
class FilterManager {
    private val activeFilters = mutableMapOf<String, TransactionFilter>()

    private val _mergedFilter = MutableStateFlow(mergeFilters(emptyList()))

    /**
     * The merged filter combining all active filters with AND logic.
     * This is automatically recomputed whenever filters are added or removed.
     */
    val mergedFilter: StateFlow<TransactionFilter> = _mergedFilter

    /**
     * Add or update a filter with a unique key.
     * If a filter with the same key already exists, it will be replaced.
     * 
     * @param key Unique identifier for this filter (e.g., "account", "category", "timeline")
     * @param filter The filter to add/update
     */
    fun setFilter(key: String, filter: TransactionFilter) {
        activeFilters[key] = filter
        _mergedFilter.value = mergeFilters(activeFilters.values.toList())
    }

    /**
     * Remove a filter by key.
     * 
     * @param key The unique identifier of the filter to remove
     */
    fun removeFilter(key: String) {
        activeFilters.remove(key)
        _mergedFilter.value = mergeFilters(activeFilters.values.toList())
    }

    /**
     * Check if a filter exists.
     * 
     * @param key The unique identifier of the filter to check
     * @return true if the filter exists, false otherwise
     */
    fun hasFilter(key: String): Boolean = activeFilters.containsKey(key)

    /**
     * Get a specific filter.
     * 
     * @param key The unique identifier of the filter to get
     * @return The filter if it exists, null otherwise
     */
    fun getFilter(key: String): TransactionFilter? = activeFilters[key]

    /**
     * Clear all filters.
     */
    fun clear() {
        activeFilters.clear()
        _mergedFilter.value = mergeFilters(emptyList())
    }

    /**
     * Get all active filter keys.
     * 
     * @return Set of all active filter keys
     */
    fun getFilterKeys(): Set<String> = activeFilters.keys

    /**
     * Get the number of active filters.
     * 
     * @return Number of active filters
     */
    fun getFilterCount(): Int = activeFilters.size

    /**
     * Layers multiple TransactionFilters in insertion order (map iteration preserves it, and
     * re-setting an existing key keeps its original position), each later filter's explicitly
     * set fields replacing the accumulated result via [overlayWith].
     *
     * This is deliberately an override, not a union: callers add filters under stable keys
     * like "base"/"transient" (a screen's always-present preset, which only ever sets a few
     * fields) and "manual" (the user's own, always-complete current selection). "manual" must
     * be able to fully replace — including clearing to null/unconstrained, or to an explicit
     * empty "match nothing" — whatever a preset layer set for the same field; unioning the two
     * together would make a field the user explicitly cleared or changed keep reappearing
     * because the preset layer that set it originally never goes away.
     *
     * @param filters List of TransactionFilters to merge, in layering order (earliest first)
     * @return The layered TransactionFilter
     */
    private fun mergeFilters(filters: List<TransactionFilter>): TransactionFilter {
        val default = TransactionFilter(timelineRange = TimelineRange.AllTime(excludeFuture = true))
        return filters.fold(default) { acc, next -> acc.overlayWith(next) }
    }
}
