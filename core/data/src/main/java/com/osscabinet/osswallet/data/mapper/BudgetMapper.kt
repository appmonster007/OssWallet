package com.osscabinet.ossWallet.data.mapper

import com.osscabinet.ossWallet.data.local.entity.BudgetEntity
import com.osscabinet.ossWallet.data.local.entity.BudgetWithFilter
import com.osscabinet.ossWallet.domain.model.AdvancedFilterCriteria
import com.osscabinet.ossWallet.domain.model.Budget

fun BudgetWithFilter.toDomain(): Budget {
    val filterDomain = filter.toDomain()
    return Budget(
        id = budget.id,
        name = budget.name,
        currency = budget.currency,
        limitAmount = budget.limitAmount,
        timelineRange = filterDomain.filter.timelineRange,
        categoryIds = filterDomain.filter.categoryIds.orEmpty(),
        accountIds = filterDomain.filter.accountIds.orEmpty(),
        tags = filterDomain.filter.tags.orEmpty(),
        matchAllTags = filterDomain.filter.matchAllTags,
        paymentMethods = filterDomain.filter.paymentMethods.orEmpty(),
        statuses = filterDomain.filter.statuses.orEmpty(),
        currencies = filterDomain.filter.currencies.orEmpty(),
        linkedTransactionIds = filterDomain.filter.linkedTransactionIds.orEmpty(),
        alertThreshold = budget.alertThreshold,
        rollover = budget.rollover,
        trackTypes = filterDomain.filter.transactionTypes.orEmpty(),
        isArchived = budget.isArchived,
        profileId = budget.profileId,
        note = budget.note,
        advanced = AdvancedFilterCriteria.from(filterDomain.filter),
        filterId = budget.filterId
    )
}

fun Budget.toEntity(filterId: Long): BudgetEntity = BudgetEntity(
    id = id,
    name = name,
    currency = currency,
    limitAmount = limitAmount,
    alertThreshold = alertThreshold,
    rollover = rollover,
    isArchived = isArchived,
    profileId = profileId,
    note = note,
    filterId = filterId
)
