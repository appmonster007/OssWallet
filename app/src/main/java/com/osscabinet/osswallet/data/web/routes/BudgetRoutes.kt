package com.osscabinet.ossWallet.data.web.routes

import com.osscabinet.ossWallet.data.web.AuthSessionManager
import com.osscabinet.ossWallet.data.web.authenticate
import com.osscabinet.ossWallet.data.web.dto.ApiResponse
import com.osscabinet.ossWallet.data.web.dto.BudgetDto
import com.osscabinet.ossWallet.data.web.dto.CreateBudgetRequest
import com.osscabinet.ossWallet.data.web.dto.UpdateBudgetRequest
import com.osscabinet.ossWallet.domain.model.Budget
import com.osscabinet.ossWallet.domain.model.BudgetProgress
import com.osscabinet.ossWallet.domain.model.TransactionType
import com.osscabinet.ossWallet.domain.model.timeline.ThisPeriodType
import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import com.osscabinet.ossWallet.domain.repository.*
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import com.osscabinet.ossWallet.domain.service.management.BudgetService
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.flow.first
import java.math.BigDecimal

// "MONTHLY" is the fallback for any TimelineRange that isn't a ThisPeriod (e.g. a custom range or
// periodic budget) since the wire format for budgets' timelineType only has ThisPeriod names.
private fun TimelineRange.toBudgetTimelineTypeWire(): String = when (this) {
    is TimelineRange.ThisPeriod -> when (period) {
        ThisPeriodType.MONTH -> "MONTHLY"
        ThisPeriodType.YEAR -> "YEARLY"
        ThisPeriodType.WEEK -> "WEEKLY"
        ThisPeriodType.BIWEEKLY -> "BIWEEKLY"
        ThisPeriodType.TODAY -> "TODAY"
        ThisPeriodType.QUARTER -> "QUARTER"
        ThisPeriodType.HALF_YEAR -> "HALF_YEAR"
    }
    else -> "MONTHLY"
}

private fun String?.toBudgetTimelineRange(fallback: TimelineRange): TimelineRange =
    when (this?.uppercase()) {
        "MONTHLY" -> TimelineRange.ThisPeriod(ThisPeriodType.MONTH)
        "YEARLY" -> TimelineRange.ThisPeriod(ThisPeriodType.YEAR)
        "WEEKLY" -> TimelineRange.ThisPeriod(ThisPeriodType.WEEK)
        "TODAY" -> TimelineRange.ThisPeriod(ThisPeriodType.TODAY)
        "QUARTER" -> TimelineRange.ThisPeriod(ThisPeriodType.QUARTER)
        else -> fallback
    }

private suspend fun CurrencyRepository.snapshotRatesFor(baseCurrency: String): ExchangeRateSnapshot =
    ExchangeRateSnapshot(
        anchor = baseCurrency,
        rates = runCatching {
            getExchangeRates(baseCurrency).mapValues { BigDecimal.valueOf(it.value) }
        }.getOrDefault(emptyMap())
    )

private fun BudgetProgress.toBudgetDto() = BudgetDto(
    id = budget.id,
    name = budget.name,
    currency = budget.currency,
    limitAmount = budget.limitAmount.toDouble(),
    spent = spent.toDouble(),
    remaining = remaining.toDouble(),
    percentage = percentage.toDouble(),
    alertLevel = alertLevel.name,
    period = budget.timelineRange.toDisplayString(),
    isArchived = budget.isArchived,
    alertThreshold = budget.alertThreshold.toDouble(),
    timelineType = budget.timelineRange.toBudgetTimelineTypeWire(),
    categoryIds = budget.categoryIds.toList(),
    accountIds = budget.accountIds.toList(),
    rollover = budget.rollover
)

fun Route.budgetRoutes(
    authSessionManager: AuthSessionManager,
    budgetRepository: BudgetRepository,
    transactionRepository: TransactionRepository,
    categoryRepository: CategoryRepository,
    settingsRepository: SettingsRepository,
    currencyRepository: CurrencyRepository
) {
    route("/budgets") {
        get {
            if (!authenticate(authSessionManager)) return@get
            val profileId = settingsRepository.currentProfileId.first()
            val baseCurrency = settingsRepository.currency.first()
            val precision = settingsRepository.decimalPrecision.first()
            val now = System.currentTimeMillis()
            val allTransactions =
                transactionRepository.getAllTransactionsSync(profileId)
            val includeArchived = call.request.queryParameters["includeArchived"]?.toBoolean() ?: false
            val budgets = if (includeArchived) {
                budgetRepository.getAllBudgets(profileId).first()
            } else {
                budgetRepository.getActiveBudgetsSync(profileId)
            }
            val categories = categoryRepository.getAllCategoriesSync()
            val exchangeRates = currencyRepository.snapshotRatesFor(baseCurrency)

            val dtos = budgets.map { budget ->
                val spent = BudgetService.calculateSpent(
                    budget,
                    allTransactions,
                    exchangeRates,
                    baseCurrency,
                    now,
                    categories,
                    precision
                )
                BudgetService.buildProgress(budget, spent).toBudgetDto()
            }
            call.respond(ApiResponse(success = true, data = dtos))
        }

        post {
            if (!authenticate(authSessionManager)) return@post
            val profileId = settingsRepository.currentProfileId.first()
            val req = call.receive<CreateBudgetRequest>()
            val timelineRange = req.timelineType.toBudgetTimelineRange(
                fallback = TimelineRange.ThisPeriod(ThisPeriodType.MONTH)
            )
            val budget = Budget(
                name = req.name,
                currency = req.currency,
                limitAmount = BigDecimal.valueOf(req.limitAmount),
                timelineRange = timelineRange,
                categoryIds = req.categoryIds.toSet(),
                alertThreshold = req.alertThreshold.toFloat(),
                rollover = req.rollover,
                profileId = profileId,
                accountIds = req.accountIds.toSet(),
                trackTypes = req.trackTypes.mapNotNull { t ->
                    TransactionType.entries.find {
                        it.name.equals(
                            t,
                            ignoreCase = true
                        )
                    }
                }.toSet(),
                filterId = req.filterId
            )
            val newId = budgetRepository.insert(budget)
            call.respond(
                HttpStatusCode.Created,
                ApiResponse(success = true, data = mapOf("id" to newId))
            )
        }

        get("/{id}") {
            if (!authenticate(authSessionManager)) return@get
            val profileId = settingsRepository.currentProfileId.first()
            val baseCurrency = settingsRepository.currency.first()
            val precision = settingsRepository.decimalPrecision.first()
            val now = System.currentTimeMillis()
            val id = call.parameters["id"]?.toLongOrNull()
                ?: return@get call.respond(
                    HttpStatusCode.BadRequest,
                    ApiResponse<Unit>(success = false, error = "Invalid id")
                )
            val budget = budgetRepository.getById(id, profileId)
                ?: return@get call.respond(
                    HttpStatusCode.NotFound,
                    ApiResponse<Unit>(success = false, error = "Budget not found")
                )
            val allTransactions =
                transactionRepository.getAllTransactionsSync(profileId)
            val categories = categoryRepository.getAllCategoriesSync()
            val exchangeRates = currencyRepository.snapshotRatesFor(baseCurrency)
            val spent = BudgetService.calculateSpent(
                budget,
                allTransactions,
                exchangeRates,
                baseCurrency,
                now,
                categories,
                precision
            )
            val progress = BudgetService.buildProgress(budget, spent)
            call.respond(ApiResponse(success = true, data = progress.toBudgetDto()))
        }

        put("/{id}") {
            if (!authenticate(authSessionManager)) return@put
            val profileId = settingsRepository.currentProfileId.first()
            val id = call.parameters["id"]?.toLongOrNull()
                ?: return@put call.respond(
                    HttpStatusCode.BadRequest,
                    ApiResponse<Unit>(success = false, error = "Invalid id")
                )
            val existing = budgetRepository.getById(id, profileId)
                ?: return@put call.respond(
                    HttpStatusCode.NotFound,
                    ApiResponse<Unit>(success = false, error = "Budget not found")
                )
            val req = call.receive<UpdateBudgetRequest>()
            val timelineRange = req.timelineType.toBudgetTimelineRange(fallback = existing.timelineRange)
            val updated = existing.copy(
                name = req.name ?: existing.name,
                currency = req.currency ?: existing.currency,
                limitAmount = req.limitAmount?.let { BigDecimal.valueOf(it) }
                    ?: existing.limitAmount,
                timelineRange = timelineRange,
                categoryIds = req.categoryIds?.toSet() ?: existing.categoryIds,
                alertThreshold = req.alertThreshold?.toFloat()
                    ?: existing.alertThreshold,
                rollover = req.rollover ?: existing.rollover,
                isArchived = req.isArchived ?: existing.isArchived,
                accountIds = req.accountIds?.toSet() ?: existing.accountIds,
                trackTypes = req.trackTypes?.mapNotNull { t ->
                    TransactionType.entries.find {
                        it.name.equals(
                            t,
                            ignoreCase = true
                        )
                    }
                }?.toSet() ?: existing.trackTypes,
                filterId = req.filterId ?: existing.filterId
            )
            budgetRepository.update(updated)
            call.respond(ApiResponse(success = true, data = mapOf("updated" to id)))
        }

        delete("/{id}") {
            if (!authenticate(authSessionManager)) return@delete
            val id = call.parameters["id"]?.toLongOrNull()
                ?: return@delete call.respond(
                    HttpStatusCode.BadRequest,
                    ApiResponse<Unit>(success = false, error = "Invalid id")
                )
            budgetRepository.delete(id)
            call.respond(ApiResponse(success = true, data = mapOf("deleted" to id)))
        }
    }
}
