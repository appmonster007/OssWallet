package com.osscabinet.ossWallet.data.web.routes

import com.osscabinet.ossWallet.data.web.AuthSessionManager
import com.osscabinet.ossWallet.data.web.authenticate
import com.osscabinet.ossWallet.data.web.dto.*
import com.osscabinet.ossWallet.data.web.toDto
import com.osscabinet.ossWallet.domain.model.AccountStructureType
import com.osscabinet.ossWallet.domain.model.Transaction
import com.osscabinet.ossWallet.domain.repository.AccountRepository
import com.osscabinet.ossWallet.domain.repository.CategoryRepository
import com.osscabinet.ossWallet.domain.repository.SettingsRepository
import com.osscabinet.ossWallet.domain.repository.TransactionRepository
import com.osscabinet.ossWallet.domain.service.aggregation.AggregationService
import com.osscabinet.ossWallet.domain.service.financial.FinancialSummary
import com.osscabinet.ossWallet.domain.service.management.TransactionManager
import com.osscabinet.ossWallet.domain.usecase.AccountUseCases
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.flow.first
import java.math.BigDecimal

/**
 * Account balance/income/expense/distribution — shared by the account list, detail, and
 * update handlers below, all three of which used to hand-roll the same `fold()` math
 * independently. Now backed by [AggregationService.calculateSummaryByCurrency], the same
 * shared engine mobile's AggregationService calls use.
 */
private data class AccountMetrics(
    val balance: BigDecimal,
    val income: BigDecimal,
    val expense: BigDecimal,
    val transferIn: BigDecimal,
    val transferOut: BigDecimal,
    val distribution: Map<String, Double>
)

private fun computeAccountMetrics(transactions: List<Transaction>): AccountMetrics {
    val summariesByCurrency = AggregationService.calculateSummaryByCurrency(transactions)
    val totals = FinancialSummary.aggregate(summariesByCurrency.values)
    return AccountMetrics(
        balance = totals.netFlow,
        income = totals.income.abs(),
        expense = totals.expense.abs(),
        transferIn = totals.transferIn.abs(),
        transferOut = totals.transferOut.abs(),
        distribution = summariesByCurrency
            .mapValues { it.value.netFlow.toDouble() }
            .filter { it.value != 0.0 }
    )
}

fun Route.accountRoutes(
    authSessionManager: AuthSessionManager,
    accountRepository: AccountRepository,
    transactionRepository: TransactionRepository,
    settingsRepository: SettingsRepository,
    categoryRepository: CategoryRepository,
    accountUseCases: AccountUseCases
) {
    route("/accounts") {
        get {
            if (!authenticate(authSessionManager)) return@get
            try {
                val profileId = settingsRepository.currentProfileId.first()
                val allTransactions =
                    transactionRepository.getAllTransactionsSync(profileId)
                val accounts = accountRepository.getAllAccountsSync(profileId)

                val txByAccount = allTransactions.groupBy { it.accountId }
                val dtos = accounts.map { account ->
                    val metrics = computeAccountMetrics(txByAccount[account.id] ?: emptyList())
                    AccountDto(
                        id = account.id,
                        name = account.name,
                        currency = account.currencyCode,
                        balance = metrics.balance.toDouble(),
                        type = account.structureType.name,
                        colorHex = account.colorHex,
                        income = metrics.income.toDouble(),
                        expense = metrics.expense.toDouble(),
                        transferIn = metrics.transferIn.toDouble(),
                        transferOut = metrics.transferOut.toDouble(),
                        distribution = metrics.distribution
                    )
                }
                call.respond(ApiResponse(success = true, data = dtos))
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    ApiResponse<Unit>(
                        success = false,
                        error = "Internal error"
                    )
                )
            }
        }

        post {
            if (!authenticate(authSessionManager)) return@post
            try {
                val profileId = settingsRepository.currentProfileId.first()
                val req = call.receive<CreateAccountRequest>()
                val accountId = accountUseCases.createAccountWithInitialBalances(
                    name = req.name,
                    initialBalances = if (req.initialBalance != null && req.initialBalance != 0.0)
                        mapOf(req.currencyCode to req.initialBalance.toString()) else emptyMap(),
                    currency = req.currencyCode,
                    structureType = AccountStructureType.fromString(req.structureType),
                    colorHex = req.colorHex,
                    icon = req.icon,
                    allowedCurrencies = req.allowedCurrencies,
                    profileId = profileId
                )

                call.respond(
                    HttpStatusCode.Created, ApiResponse(
                        success = true, data = AccountDto(
                            id = accountId,
                            name = req.name,
                            currency = req.currencyCode,
                            balance = req.initialBalance ?: 0.0,
                            type = req.structureType
                        )
                    )
                )
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    ApiResponse<Unit>(
                        success = false,
                        error = "Internal error"
                    )
                )
            }
        }

        get("/{id}") {
            if (!authenticate(authSessionManager)) return@get
            try {
                val profileId = settingsRepository.currentProfileId.first()
                val id = call.parameters["id"]
                    ?: return@get call.respond(HttpStatusCode.BadRequest, ApiResponse<Unit>(success = false, error = "Invalid id"))
                val account = accountRepository.getAllAccountsSync(profileId).find { it.id == id }
                    ?: return@get call.respond(HttpStatusCode.NotFound, ApiResponse<Unit>(success = false, error = "Account not found"))
                val allTransactions = transactionRepository.getAllTransactionsSync(profileId)
                val txForAccount = allTransactions.filter { it.accountId == account.id }
                val metrics = computeAccountMetrics(txForAccount)
                val categoryMap = categoryRepository.getAllCategoriesSync().associateBy { it.id }
                val accountMap = accountRepository.getAllAccountsSync(profileId).associateBy { it.id }
                val recentTx = txForAccount.sortedByDescending { it.timestamp }.take(20).map { it.toDto(categoryMap, accountMap) }
                val accountDto = AccountDto(
                    id = account.id, name = account.name, currency = account.currencyCode,
                    balance = metrics.balance.toDouble(), type = account.structureType.name,
                    colorHex = account.colorHex,
                    income = metrics.income.toDouble(), expense = metrics.expense.toDouble(),
                    transferIn = metrics.transferIn.toDouble(), transferOut = metrics.transferOut.toDouble(),
                    distribution = metrics.distribution
                )
                call.respond(ApiResponse(success = true, data = AccountDetailDto(
                    account = accountDto,
                    recentTransactions = recentTx
                )))
            } catch (e: Exception) {
                call.respond(HttpStatusCode.InternalServerError, ApiResponse<Unit>(success = false, error = e.message ?: "Internal error"))
            }
        }

        put("/{id}") {
            if (!authenticate(authSessionManager)) return@put
            try {
                val profileId = settingsRepository.currentProfileId.first()
                val id = call.parameters["id"]
                    ?: return@put call.respond(
                        HttpStatusCode.BadRequest,
                        ApiResponse<Unit>(success = false, error = "Invalid id")
                    )
                val existing =
                    accountRepository.getAllAccountsSync(profileId).find { it.id == id }
                        ?: return@put call.respond(
                            HttpStatusCode.NotFound,
                            ApiResponse<Unit>(success = false, error = "Account not found")
                        )
                val req = call.receive<UpdateAccountRequest>()
                val updated = existing.copy(
                    name = req.name ?: existing.name,
                    currencyCode = req.currencyCode ?: existing.currencyCode,
                    structureType = req.structureType?.let { AccountStructureType.fromString(it) } ?: existing.structureType,
                    colorHex = req.colorHex ?: existing.colorHex,
                    icon = req.icon ?: existing.icon,
                    isArchived = req.isArchived ?: existing.isArchived,
                    allowedCurrencies = req.allowedCurrencies ?: existing.allowedCurrencies
                )
                accountRepository.updateAccount(updated, profileId)
                val allTransactions =
                    transactionRepository.getAllTransactionsSync(profileId)
                val balance = computeAccountMetrics(
                    allTransactions.filter { it.accountId == updated.id }
                ).balance
                call.respond(
                    ApiResponse(
                        success = true, data = AccountDto(
                            id = updated.id,
                            name = updated.name,
                            currency = updated.currencyCode,
                            balance = balance.toDouble(),
                            type = updated.structureType.name
                        )
                    )
                )
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    ApiResponse<Unit>(
                        success = false,
                        error = "Internal error"
                    )
                )
            }
        }

        delete("/{id}") {
            if (!authenticate(authSessionManager)) return@delete
            try {
                val id = call.parameters["id"]
                    ?: return@delete call.respond(
                        HttpStatusCode.BadRequest,
                        ApiResponse<Unit>(success = false, error = "Invalid id")
                    )
                val profileId = settingsRepository.currentProfileId.first()
                accountRepository.deleteAccount(id, profileId)
                call.respond(ApiResponse(success = true, data = mapOf("deleted" to id)))
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    ApiResponse<Unit>(
                        success = false,
                        error = "Internal error"
                    )
                )
            }
        }

        put("/reorder") {
            if (!authenticate(authSessionManager)) return@put
            try {
                val profileId = settingsRepository.currentProfileId.first()
                val req = call.receive<ReorderAccountsRequest>()
                val allAccounts = accountRepository.getAllAccountsSync(profileId)
                val accountMap = allAccounts.associateBy { it.id }
                val reordered = req.accountIds.mapNotNull { accountMap[it] }
                accountRepository.updateAccounts(reordered, profileId)
                call.respond(
                    ApiResponse(
                        success = true,
                        data = mapOf("reordered" to reordered.size)
                    )
                )
            } catch (e: Exception) {
                call.respond(
                    HttpStatusCode.InternalServerError,
                    ApiResponse<Unit>(
                        success = false,
                        error = "Internal error"
                    )
                )
            }
        }
    }
}
