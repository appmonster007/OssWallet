package com.osscabinet.ossWallet.data.web.routes

import com.osscabinet.ossWallet.data.web.AuthSessionManager
import com.osscabinet.ossWallet.data.web.authenticate
import com.osscabinet.ossWallet.data.web.buildCardAssemblyContext
import com.osscabinet.ossWallet.data.web.computeCardResults
import com.osscabinet.ossWallet.data.web.dto.*
import com.osscabinet.ossWallet.data.web.toDomain
import com.osscabinet.ossWallet.data.web.withExtraSettings
import com.osscabinet.ossWallet.data.web.withFilter
import com.osscabinet.ossWallet.data.web.withOrder
import com.osscabinet.ossWallet.domain.card.CardComputerRegistry
import com.osscabinet.ossWallet.domain.model.settings.ScreenContext
import com.osscabinet.ossWallet.domain.repository.*
import com.osscabinet.ossWallet.domain.service.category.CategoryHierarchyCache
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.flow.first

fun Route.analyticsRoutes(
    authSessionManager: AuthSessionManager,
    transactionRepository: TransactionRepository,
    categoryRepository: CategoryRepository,
    accountRepository: AccountRepository,
    tagRepository: TagRepository,
    plannedPaymentRepository: PlannedPaymentRepository,
    budgetRepository: BudgetRepository,
    loanRepository: LoanRepository,
    currencyRepository: CurrencyRepository,
    settingsRepository: SettingsRepository,
    cardRepository: CardRepository,
    cardComputerRegistry: CardComputerRegistry
) {
    route("/analytics") {
        get {
            if (!authenticate(authSessionManager)) return@get
            println("WEB_API: Received GET /analytics")
            try {
                val commonFilterEnabled = settingsRepository.analyticsCommonFilterEnabled.first()

                val context = buildCardAssemblyContext(
                    settingsRepository = settingsRepository,
                    accountRepository = accountRepository,
                    categoryRepository = categoryRepository,
                    transactionRepository = transactionRepository,
                    tagRepository = tagRepository,
                    budgetRepository = budgetRepository,
                    loanRepository = loanRepository,
                    plannedPaymentRepository = plannedPaymentRepository,
                    currencyRepository = currencyRepository,
                    screenContext = ScreenContext.ANALYTICS,
                    commonFilterEnabled = commonFilterEnabled,
                    categoryHierarchy = { categories -> CategoryHierarchyCache.build(categories) }
                )

                val analyticsConfig = cardRepository.getCardsConfig(ScreenContext.ANALYTICS).first()
                val enabledCards = analyticsConfig.cards
                    .filter { it.isEnabled }
                    .sortedBy { it.order }

                val cardResults = computeCardResults(cardComputerRegistry, context, enabledCards)

                call.respond(ApiResponse(
                    success = true,
                    data = AnalyticsResponseDto(
                        cards = cardResults,
                        commonFilterEnabled = commonFilterEnabled
                    )
                ))
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    ApiResponse<Unit>(
                        success = false,
                        error = "Internal error: ${e.message ?: e.toString()}"
                    )
                )
            }
        }

        put("/cards/{id}") {
            if (!authenticate(authSessionManager)) return@put
            try {
                val id = call.parameters["id"]
                    ?: return@put call.respond(
                        HttpStatusCode.BadRequest,
                        ApiResponse<Unit>(success = false, error = "Invalid id")
                    )
                val update = call.receive<CardFilterUpdateDto>()
                cardRepository.updateCard(ScreenContext.ANALYTICS, id) { config ->
                    config.withFilter(update.toDomain())
                }

                call.respond(ApiResponse(success = true, data = mapOf("updated" to id)))
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    ApiResponse<Unit>(
                        success = false,
                        error = "Internal error: ${e.message ?: e.toString()}"
                    )
                )
            }
        }

        put("/cards/{id}/settings") {
            if (!authenticate(authSessionManager)) return@put
            try {
                val id = call.parameters["id"]
                    ?: return@put call.respond(
                        HttpStatusCode.BadRequest,
                        ApiResponse<Unit>(success = false, error = "Invalid id")
                    )
                val update = call.receive<CardSettingsUpdateDto>()
                cardRepository.updateCard(ScreenContext.ANALYTICS, id) { config ->
                    config.withExtraSettings(update)
                }

                call.respond(ApiResponse(success = true, data = mapOf("updated" to id)))
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    ApiResponse<Unit>(
                        success = false,
                        error = "Internal error: ${e.message ?: e.toString()}"
                    )
                )
            }
        }

        put("/cards/reorder") {
            if (!authenticate(authSessionManager)) return@put
            try {
                val req = call.receive<ReorderCardsRequest>()
                val analyticsConfig = cardRepository.getCardsConfig(ScreenContext.ANALYTICS).first()
                val configs = analyticsConfig.cards
                val configMap = configs.associateBy { it.cardId }

                val updated = req.cardIds.mapIndexedNotNull { index, id ->
                    configMap[id]?.withOrder(index)
                }
                cardRepository.reorderCards(ScreenContext.ANALYTICS, updated)
                call.respond(
                    ApiResponse(
                        success = true,
                        data = mapOf("reordered" to updated.size)
                    )
                )
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    ApiResponse<Unit>(
                        success = false,
                        error = "Internal error: ${e.message ?: e.toString()}"
                    )
                )
            }
        }

        post("/common-filter") {
            if (!authenticate(authSessionManager)) return@post
            try {
                val enabled = call.receive<Boolean>()
                settingsRepository.saveAnalyticsCommonFilterEnabled(enabled)
                if (enabled) {
                    cardRepository.resetAllCardFilters(ScreenContext.ANALYTICS)
                }
                call.respond(ApiResponse(success = true, data = Unit))
            } catch (e: Exception) {
                call.respond(HttpStatusCode.InternalServerError, ApiResponse<Unit>(success = false, error = "Internal error"))
            }
        }
    }
}
