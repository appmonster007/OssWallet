package com.osscabinet.ossWallet.data.web.routes

import com.osscabinet.ossWallet.domain.model.EntryMode
import com.osscabinet.ossWallet.data.web.AuthSessionManager
import com.osscabinet.ossWallet.data.web.authenticate
import com.osscabinet.ossWallet.data.web.dto.*
import com.osscabinet.ossWallet.data.web.toDto
import com.osscabinet.ossWallet.domain.model.*
import com.osscabinet.ossWallet.domain.model.dto.TransactionRequest
import com.osscabinet.ossWallet.domain.model.settings.TransactionGroupingType
import com.osscabinet.ossWallet.domain.model.timeline.ThisPeriodType
import com.osscabinet.ossWallet.domain.model.timeline.TimelineRange
import com.osscabinet.ossWallet.domain.repository.AccountRepository
import com.osscabinet.ossWallet.domain.repository.AttachmentRepository
import com.osscabinet.ossWallet.domain.repository.CategoryRepository
import com.osscabinet.ossWallet.domain.repository.CurrencyRepository
import com.osscabinet.ossWallet.domain.repository.PlannedPaymentRepository
import com.osscabinet.ossWallet.domain.repository.SettingsRepository
import com.osscabinet.ossWallet.domain.repository.TagRepository
import com.osscabinet.ossWallet.domain.repository.TransactionRepository
import com.osscabinet.ossWallet.domain.service.aggregation.AggregationService
import com.osscabinet.ossWallet.domain.service.currency.CurrencyService
import com.osscabinet.ossWallet.domain.service.currency.ExchangeRateSnapshot
import com.osscabinet.ossWallet.domain.service.filter.TransactionFilterService
import com.osscabinet.ossWallet.domain.service.management.PlannedPaymentService
import com.osscabinet.ossWallet.domain.service.management.TransactionEntryService
import com.osscabinet.ossWallet.domain.service.management.TransactionManager
import com.osscabinet.ossWallet.domain.service.timeline.TimelineService
import com.osscabinet.ossWallet.domain.usecase.TransactionUseCases
import kotlinx.coroutines.flow.firstOrNull
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.flow.first
import java.math.BigDecimal
import java.util.*

private suspend fun resolveExchangeContext(
    settingsRepository: SettingsRepository,
    currencyRepository: CurrencyRepository
): Pair<String, ExchangeRateSnapshot> {
    val baseCurrency = settingsRepository.currency.first()
    val exchangeRateSnapshot = ExchangeRateSnapshot(
        anchor = baseCurrency,
        rates = runCatching {
            currencyRepository.getExchangeRates(baseCurrency).mapValues { BigDecimal.valueOf(it.value) }
        }.getOrDefault(emptyMap())
    )
    return baseCurrency to exchangeRateSnapshot
}

fun Route.transactionRoutes(
    authSessionManager: AuthSessionManager,
    transactionRepository: TransactionRepository,
    accountRepository: AccountRepository,
    categoryRepository: CategoryRepository,
    settingsRepository: SettingsRepository,
    plannedPaymentRepository: PlannedPaymentRepository,
    transactionManager: TransactionManager,
    transactionUseCases: TransactionUseCases,
    attachmentRepository: AttachmentRepository,
    tagRepository: TagRepository,
    currencyRepository: CurrencyRepository
) {
    route("/transactions") {
        get {
            if (!authenticate(authSessionManager)) return@get
            try {
                val profileId = settingsRepository.currentProfileId.first()
                val page =
                    call.request.queryParameters["page"]?.toIntOrNull()?.coerceAtLeast(0)
                        ?: 0
                val limit =
                    call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, 100)
                        ?: 25
                // Parse a date param that may be epoch-millis or ISO date string (yyyy-MM-dd)
                fun parseDateMs(param: String?): Long? {
                    if (param == null) return null
                    param.toLongOrNull()?.let { return it }
                    return try {
                        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                        sdf.timeZone = java.util.TimeZone.getDefault()
                        sdf.parse(param)?.time
                    } catch (_: Exception) { null }
                }

                // Comma-separated multi-value helper; merges singular (legacy) + plural (new) params
                fun splitMulti(vararg keys: String): List<String> =
                    keys.flatMap { key ->
                        call.request.queryParameters[key]
                            ?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() }
                            ?: emptyList()
                    }.distinct()

                // Absent param falls back to the same persisted setting mobile's Records screen
                // defaults from (DisplaySettings.showPlannedPayments, default false) - an explicit
                // param (the web filter sheet's checkbox) still wins as a session-level override.
                val includePlanned = call.request.queryParameters["includePlanned"]?.toBoolean()
                    ?: settingsRepository.recordsSettings.first().showPlannedPayments
                val excludeFuture  = call.request.queryParameters["excludeFuture"]?.toBoolean() ?: false
                val dateFrom = parseDateMs(call.request.queryParameters["dateFrom"])
                // dateTo from ISO string is start-of-day; extend to end-of-day for inclusive filtering
                val dateToRaw = parseDateMs(call.request.queryParameters["dateTo"])
                val dateTo = dateToRaw?.let { raw ->
                    if (call.request.queryParameters["dateTo"]?.contains("-") == true &&
                        call.request.queryParameters["dateTo"]?.toLongOrNull() == null
                    ) raw + 86_399_999L else raw
                }

                val accountIds     = splitMulti("accountId", "accountIds")
                val typeStrings    = splitMulti("type", "types")
                val categoryIds    = splitMulti("categoryId", "categoryIds").mapNotNull { it.toLongOrNull() }
                val statusStrings  = splitMulti("status", "statuses")
                val methodStrings  = splitMulti("paymentMethods")
                val tagNamesParam  = call.request.queryParameters["tagNames"]
                val minAmountParam = call.request.queryParameters["minAmount"]?.toDoubleOrNull()
                val maxAmountParam = call.request.queryParameters["maxAmount"]?.toDoubleOrNull()
                val currencyParam  = call.request.queryParameters["currency"]
                val payeeParam     = call.request.queryParameters["payee"]
                val hasWarrantyParam = call.request.queryParameters["hasWarranty"]?.toBooleanStrictOrNull()
                val groupByParam   = call.request.queryParameters["groupBy"] ?: "date"

                val allTransactions =
                    transactionRepository.getAllTransactionsSync(profileId)
                val categoryMap =
                    categoryRepository.getAllCategoriesSync().associateBy { it.id }
                val accountMap =
                    accountRepository.getAllAccountsSync(profileId).associateBy { it.id }

                val timelineRange = if (dateFrom != null || dateTo != null) {
                    TimelineRange.CustomRange(start = dateFrom, end = dateTo, excludeFuture = excludeFuture)
                } else {
                    TimelineRange.AllTime(excludeFuture = excludeFuture)
                }

                // TransactionFilter's set fields are null = unconstrained, non-null emptySet() =
                // matches nothing (see TransactionFilterService.matches()) - an absent query param
                // must become null, not emptySet(), or a default/unfiltered Records load would
                // match zero transactions instead of everything.
                val filter = TransactionFilter(
                    timelineRange = timelineRange,
                    accountIds     = accountIds.toSet().ifEmpty { null },
                    transactionTypes = typeStrings.mapNotNull { t ->
                        TransactionType.entries.find { it.name.equals(t, ignoreCase = true) }
                    }.toSet().ifEmpty { null },
                    categoryIds    = categoryIds.toSet().ifEmpty { null },
                    statuses       = statusStrings.mapNotNull { s ->
                        TransactionStatus.entries.find { it.name.equals(s, ignoreCase = true) }
                    }.toSet().ifEmpty { null },
                    paymentMethods = methodStrings.mapNotNull { m ->
                        PaymentMethod.entries.find { it.name.equals(m, ignoreCase = true) }
                    }.toSet().ifEmpty { null },
                    tags           = if (!tagNamesParam.isNullOrBlank())
                        tagNamesParam.split(",").map { it.trim() }.toSet() else null,
                    minAmount      = minAmountParam?.let { BigDecimal.valueOf(it) },
                    maxAmount      = maxAmountParam?.let { BigDecimal.valueOf(it) },
                    currencies     = if (!currencyParam.isNullOrBlank()) setOf(currencyParam) else null,
                    queryPayee     = payeeParam,
                    hasWarranty    = hasWarrantyParam
                )

                val filtered =
                    TransactionFilterService.filterTransactions(allTransactions, filter)

                // Group totals are computed by the exact same engine mobile's Records screen uses
                // (TimelineService.getGroupedData, called identically in TransactionViewModel.kt's
                // listState) rather than re-summed here - web is a frontend for the same backend,
                // not a second implementation of the grouping math. "date" is the only real
                // Records grouping on mobile (day/week); web only exposes day, so BY_DAY is used
                // whenever grouping is requested.
                val (baseCurrency, exchangeRateSnapshot) =
                    resolveExchangeContext(settingsRepository, currencyRepository)
                val groupTotals = if (groupByParam == "date") {
                    val absoluteTxsWithBalance = transactionUseCases.observeHistoryWithBalances(
                        profileId = profileId,
                        filter = TransactionFilter(timelineRange = TimelineRange.AllTime(excludeFuture = false)),
                        baseCurrency = baseCurrency,
                        exchangeRates = exchangeRateSnapshot
                    ).firstOrNull()?.getOrNull() ?: emptyList()
                    val filteredWithBalance =
                        TransactionFilterService.filterTransactionsWithBalance(absoluteTxsWithBalance, filter)
                    val allTags = tagRepository.getAllTags().first()
                    val accounts = accountMap.values.toList()
                    val categories = categoryMap.values.toList()

                    val dayGroups = TimelineService.getGroupedData(
                        transactions = filteredWithBalance,
                        absoluteHistory = absoluteTxsWithBalance,
                        groupingType = TransactionGroupingType.BY_DAY,
                        accounts = accounts,
                        categories = categories,
                        allTags = allTags,
                        baseCurrency = baseCurrency,
                        exchangeRates = exchangeRateSnapshot,
                    )
                    dayGroups.associate { it.key to it.headerData.netBase.toDouble() }
                } else {
                    // Ungrouped view: a single "all" bucket's net total doesn't need the
                    // per-day balance/grouping walk at all - the cheap AggregationService path
                    // (same one /summary uses) is enough.
                    val netByCurrency = AggregationService.calculateSummaryByCurrency(filtered)
                        .mapValues { it.value.netFlow }
                    mapOf("all" to CurrencyService.calculateTotalInCurrency(
                        netByCurrency, baseCurrency, exchangeRateSnapshot
                    ).toDouble())
                }

                val transactionDtos = filtered.map { tx ->
                    tx.toDto(categoryMap, accountMap)
                }.toMutableList()

                if (includePlanned) {
                    val now = System.currentTimeMillis()
                    val (startTime, endTime) = TimelineService.getDateRange(filter.timelineRange)
                    val limitDate = now + 365L * 24 * 60 * 60 * 1000
                    val effectiveEndTime = when {
                        endTime != null -> minOf(endTime, limitDate)
                        else -> limitDate
                    }

                    val payments = plannedPaymentRepository.getActivePlannedPayments(profileId).first()
                    val occurrences = PlannedPaymentService.generateUpcoming(
                        payments = payments,
                        fromDate = startTime ?: minOf(now, payments.minOfOrNull { it.schedule.nextDueDate } ?: now),
                        daysAhead = ((effectiveEndTime - (startTime ?: now)) / (24 * 60 * 60 * 1000)).toInt().coerceAtLeast(0)
                    )

                    val filteredOccurrences = if (excludeFuture) {
                        occurrences.filter { it.scheduledDate <= now }
                    } else {
                        occurrences
                    }

                    val plannedDtos = filteredOccurrences.map { item ->
                        val pp = item.plannedPayment
                        TransactionDto(
                            id = 0, // Virtual item
                            title = pp.name,
                            amount = pp.amount.toDouble(),
                            currency = pp.currency,
                            type = pp.entryMode.name,
                            categoryId = pp.categoryId,
                            categoryName = categoryMap[pp.categoryId]?.name,
                            accountId = pp.accountId,
                            accountName = accountMap[pp.accountId]?.name ?: "",
                            date = item.scheduledDate,
                            note = pp.note,
                            payee = pp.payee,
                            tags = pp.tags.toList(),
                            status = pp.transactionStatus.name,
                            paymentMethod = pp.paymentMethod?.name,
                            isPlanned = true,
                            isOverdue = item.isOverdue,
                            occurrenceId = item.occurrenceId.toString(),
                            paymentId = pp.id,
                            groupDateKey = java.time.Instant.ofEpochMilli(item.scheduledDate)
                                .atZone(TimelineService.systemZoneId).toLocalDate().toString()
                        )
                    }
                    transactionDtos.addAll(plannedDtos)
                }

                val sorted = transactionDtos.sortedByDescending { it.date }
                val paged = sorted.drop(page * limit).take(limit)

                call.respond(
                    ApiResponse(
                        success = true,
                        data = PagedResponse(
                            items = paged,
                            total = sorted.size,
                            page = page,
                            limit = limit,
                            hasMore = page * limit + limit < sorted.size,
                            groupTotals = groupTotals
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

        post {
            if (!authenticate(authSessionManager)) return@post
            try {
                val profileId = settingsRepository.currentProfileId.first()
                val req = call.receive<CreateTransactionRequest>()

                val txType = EntryMode.entries.find {
                    it.name.equals(req.transactionType, ignoreCase = true)
                } ?: EntryMode.EXPENSE

                val domainRequest = TransactionRequest(
                    name = req.name,
                    amount = TransactionEntryService.getMagnitude(BigDecimal.valueOf(req.amount)),
                    timestamp = req.timestamp,
                    currency = req.currency,
                    entryMode = txType,
                    accountId = req.accountId,
                    categoryId = req.categoryId,
                    tags = req.tags.toSet(),
                    paymentMethod = PaymentMethod.entries.find {
                        it.name.equals(req.paymentMethod, ignoreCase = true)
                    } ?: PaymentMethod.CASH,
                    payee = req.payee,
                    note = req.note,
                    status = TransactionStatus.entries.find {
                        it.name.equals(req.status, ignoreCase = true)
                    } ?: TransactionStatus.CLEARED,
                    gpsLocation = req.gpsLocation,
                    location = req.location,
                    warrantyExpiration = req.warrantyExpiration,
                    targetAccountId = req.targetAccountId,
                    targetCurrency = req.targetCurrency,
                    transferRate = BigDecimal.valueOf(req.transferRate)
                )

                val allCategories = categoryRepository.getAllCategoriesSync()

                val newId = if (req.splits.isNotEmpty()) {
                    transactionManager.handleSaveSplitTransactions(
                        existingTransactionId = null,
                        splits = req.splits.map {
                            TransactionSplit(
                                categoryId = it.categoryId,
                                amount = it.amount.toString(),
                                note = it.note
                            )
                        },
                        baseRequest = domainRequest,
                        profileId = profileId,
                        categoryNameLookup = { catId ->
                            allCategories.find { it.id == catId }?.name ?: "Split"
                        }
                    )
                } else {
                    transactionManager.handleSaveTransaction(
                        existingTransaction = null,
                        request = domainRequest,
                        profileId = profileId,
                        linkedTransactionIds = req.linkedTransactionIds
                    )
                }

                val created = transactionUseCases.getTransactionById(newId, profileId)
                val categoryMap = allCategories.associateBy { it.id }
                val accountMap = accountRepository.getAllAccountsSync(profileId).associateBy { it.id }

                if (created != null) {
                    call.respond(HttpStatusCode.Created, ApiResponse(success = true, data = created.toDto(categoryMap, accountMap)))
                } else {
                    call.respond(HttpStatusCode.Created, ApiResponse(success = true, data = mapOf("id" to newId)))
                }
            } catch (e: Exception) {
                call.respond(HttpStatusCode.InternalServerError, ApiResponse<Unit>(success = false, error = e.message ?: "Internal error"))
            }
        }

        get("/{id}") {
            if (!authenticate(authSessionManager)) return@get
            try {
                val profileId = settingsRepository.currentProfileId.first()
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@get call.respond(
                        HttpStatusCode.BadRequest,
                        ApiResponse<Unit>(success = false, error = "Invalid id")
                    )
                val tx = transactionRepository.getTransactionById(id, profileId)
                    ?: return@get call.respond(
                        HttpStatusCode.NotFound,
                        ApiResponse<Unit>(success = false, error = "Transaction not found")
                    )
                val categoryMap =
                    categoryRepository.getAllCategoriesSync().associateBy { it.id }
                val accountMap =
                    accountRepository.getAllAccountsSync(profileId).associateBy { it.id }
                call.respond(ApiResponse(success = true, data = tx.toDto(categoryMap, accountMap)))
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

        put("/{id}") {
            if (!authenticate(authSessionManager)) return@put
            try {
                val profileId = settingsRepository.currentProfileId.first()
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@put call.respond(
                        HttpStatusCode.BadRequest,
                        ApiResponse<Unit>(success = false, error = "Invalid id")
                    )
                val old = transactionUseCases.getTransactionById(id, profileId)
                    ?: return@put call.respond(
                        HttpStatusCode.NotFound,
                        ApiResponse<Unit>(success = false, error = "Transaction not found")
                    )
                val req = call.receive<UpdateTransactionRequest>()

                val txType = req.transactionType?.let {
                    EntryMode.entries.find { t -> t.name.equals(it, ignoreCase = true) }
                } ?: old.transactionType.toEntryMode()

                val domainRequest = TransactionRequest(
                    name = req.name ?: old.name,
                    amount = req.amount?.let { TransactionEntryService.getMagnitude(BigDecimal.valueOf(it)) } ?: old.amount,
                    timestamp = req.timestamp ?: old.timestamp,
                    currency = req.currency ?: old.currency,
                    entryMode = txType,
                    accountId = req.accountId ?: old.accountId,
                    categoryId = req.categoryId ?: old.categoryId,
                    tags = req.tags?.toSet() ?: old.tags,
                    paymentMethod = req.paymentMethod?.let {
                        PaymentMethod.entries.find { p -> p.name.equals(it, ignoreCase = true) }
                    } ?: old.paymentMethod,
                    payee = req.payee ?: old.payee,
                    note = req.note ?: old.note,
                    status = req.status?.let {
                        TransactionStatus.entries.find { s -> s.name.equals(it, ignoreCase = true) }
                    } ?: old.status,
                    gpsLocation = req.gpsLocation ?: old.gpsLocation,
                    location = req.location ?: old.location,
                    warrantyExpiration = req.warrantyExpiration ?: old.warrantyExpiration,
                    targetAccountId = req.targetAccountId ?: old.targetAccountId,
                    targetCurrency = req.targetCurrency ?: old.targetCurrency,
                    transferRate = req.transferRate?.let { BigDecimal.valueOf(it) } ?: old.transferRate
                )

                if (!req.splits.isNullOrEmpty()) {
                    val allCategories = categoryRepository.getAllCategoriesSync()
                    transactionManager.handleSaveSplitTransactions(
                        existingTransactionId = id,
                        splits = req.splits.map {
                            TransactionSplit(
                                categoryId = it.categoryId,
                                amount = it.amount.toString(),
                                note = it.note
                            )
                        },
                        baseRequest = domainRequest,
                        profileId = profileId,
                        categoryNameLookup = { catId ->
                            allCategories.find { it.id == catId }?.name ?: "Split"
                        }
                    )
                } else {
                    transactionManager.handleSaveTransaction(
                        existingTransaction = old,
                        request = domainRequest,
                        profileId = profileId,
                        linkedTransactionIds = req.linkedTransactionIds ?: emptyList()
                    )
                }

                call.respond(HttpStatusCode.OK, ApiResponse(success = true, data = "Updated"))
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
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@delete call.respond(
                        HttpStatusCode.BadRequest,
                        ApiResponse<Unit>(success = false, error = "Invalid id")
                    )
                val profileId = settingsRepository.currentProfileId.first()
                transactionRepository.deleteTransaction(id, profileId)
                runCatching { attachmentRepository.deleteForTransaction(id, profileId) }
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

        post("/{id}/clone") {
            if (!authenticate(authSessionManager)) return@post
            try {
                val profileId = settingsRepository.currentProfileId.first()
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ApiResponse<Unit>(success = false, error = "Invalid id")
                    )
                val original = transactionRepository.getTransactionById(id, profileId)
                    ?: return@post call.respond(
                        HttpStatusCode.NotFound,
                        ApiResponse<Unit>(success = false, error = "Transaction not found")
                    )
                val clone = original.copy(id = 0, timestamp = System.currentTimeMillis())
                val newId = transactionRepository.insertTransaction(clone, profileId)
                call.respond(
                    HttpStatusCode.Created,
                    ApiResponse(success = true, data = mapOf("id" to newId))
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

    get("/summary") {
        if (!authenticate(authSessionManager)) return@get
        try {
            val profileId = settingsRepository.currentProfileId.first()
            val allTransactions = transactionRepository.getAllTransactionsSync(profileId)
            val accounts = accountRepository.getAllAccountsSync(profileId)
            // Matches mobile's default account scope (e.g. TransactionViewModel's activeIds /
            // CardInput.effectiveAccountIds) - archived accounts are excluded from net worth.
            val targetAccountIds = accounts.filter { !it.isArchived }.map { it.id }.toSet()

            val (baseCurrency, exchangeRateSnapshot) =
                resolveExchangeContext(settingsRepository, currencyRepository)

            val (monthStart, monthEnd) = TimelineService.getRangeForThis(ThisPeriodType.MONTH)
            val monthCal = Calendar.getInstance().also { it.timeInMillis = monthStart }
            val year = monthCal.get(Calendar.YEAR)
            val month = monthCal.get(Calendar.MONTH) + 1

            // Sums must convert each currency's total into one base currency first (as
            // CardAggregationService.computeNetWorthCard does via CurrencyService.calculateTotalInCurrency) -
            // summing raw per-currency BigDecimals is meaningless for a multi-currency profile.
            val netWorthTransactions = allTransactions.filter { it.accountId in targetAccountIds }
            val netWorthByCurrency = AggregationService.calculateSummaryByCurrency(netWorthTransactions)
                .mapValues { it.value.netFlow }
            val netWorthSum = CurrencyService.calculateTotalInCurrency(netWorthByCurrency, baseCurrency, exchangeRateSnapshot)

            val monthlyTransactions = allTransactions.filter { it.timestamp in monthStart..monthEnd }
            val monthlySummariesByCurrency = AggregationService.calculateSummaryByCurrency(monthlyTransactions)
            val monthlyIncome = CurrencyService.calculateTotalInCurrency(
                monthlySummariesByCurrency.mapValues { it.value.income }, baseCurrency, exchangeRateSnapshot
            )
            val monthlyExpenses = CurrencyService.calculateTotalInCurrency(
                monthlySummariesByCurrency.mapValues { it.value.expense }, baseCurrency, exchangeRateSnapshot
            )

            call.respond(
                ApiResponse(
                    success = true,
                    data = MonthlySummaryDto(
                        netWorth = netWorthSum.toDouble(),
                        monthlyIncome = monthlyIncome.toDouble(),
                        monthlyExpenses = monthlyExpenses.toDouble(),
                        month = "$year-${month.toString().padStart(2, '0')}"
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
}
