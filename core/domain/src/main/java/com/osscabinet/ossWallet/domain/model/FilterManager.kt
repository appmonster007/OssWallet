package com.osscabinet.ossWallet.domain.model

import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Layers named TransactionFilters into one, later layers overriding earlier ones field by field (see [overlayWith]). */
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

    /** Folds [filters] via [overlayWith], in insertion order - deliberately an override, not a union. */
    private fun mergeFilters(filters: List<TransactionFilter>): TransactionFilter {
        val default = TransactionFilter(timelineRange = TimelineRange.AllTime(excludeFuture = true))
        return filters.fold(default) { acc, next -> acc.overlayWith(next) }
    }
}
