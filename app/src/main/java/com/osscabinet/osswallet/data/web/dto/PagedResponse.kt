package com.osscabinet.ossWallet.data.web.dto

import kotlinx.serialization.Serializable

@Serializable
data class PagedResponse<T>(
    val items: List<T>,
    val total: Int,
    val page: Int,
    val limit: Int,
    val hasMore: Boolean,
    /**
     * Net total per group, keyed the same way a client derives a group key from one of its
     * [items] (see [com.osscabinet.ossWallet.data.web.routes.transactionRoutes]'s groupKeyOf).
     * Computed from the FULL filtered set, not just [items]'s page, so a group spanning more
     * than one page still reports its true total instead of under-counting.
     */
    val groupTotals: Map<String, Double>? = null
)
