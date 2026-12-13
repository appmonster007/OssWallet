package com.osscabinet.ossWallet.data.web

import android.content.Context
import com.osscabinet.ossWallet.domain.card.CardComputerRegistry
import com.osscabinet.ossWallet.domain.model.web.WebServerState
import com.osscabinet.ossWallet.domain.repository.AccountRepository
import com.osscabinet.ossWallet.domain.repository.AttachmentProcessor
import com.osscabinet.ossWallet.domain.repository.AttachmentRepository
import com.osscabinet.ossWallet.domain.repository.BudgetRepository
import com.osscabinet.ossWallet.domain.repository.CardRepository
import com.osscabinet.ossWallet.domain.repository.CategoryRepository
import com.osscabinet.ossWallet.domain.repository.CurrencyRepository
import com.osscabinet.ossWallet.domain.repository.FilterRepository
import com.osscabinet.ossWallet.domain.repository.LoanRepository
import com.osscabinet.ossWallet.domain.repository.PlannedPaymentRepository
import com.osscabinet.ossWallet.domain.repository.SettingsRepository
import com.osscabinet.ossWallet.domain.repository.TagRepository
import com.osscabinet.ossWallet.domain.repository.TemplateRepository
import com.osscabinet.ossWallet.domain.repository.TransactionRepository
import com.osscabinet.ossWallet.domain.repository.WebServerRepository
import com.osscabinet.ossWallet.domain.service.management.PlannedPaymentConfirmer
import com.osscabinet.ossWallet.domain.service.management.TransactionManager
import com.osscabinet.ossWallet.domain.service.security.AppLockGate
import com.osscabinet.ossWallet.domain.usecase.AccountUseCases
import com.osscabinet.ossWallet.domain.usecase.TransactionUseCases
import dagger.hilt.android.qualifiers.ApplicationContext
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.compression.Compression
import io.ktor.server.plugins.compression.gzip
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.response.respond
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

@Singleton
class WebServerManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val transactionRepository: TransactionRepository,
    private val accountRepository: AccountRepository,
    private val categoryRepository: CategoryRepository,
    private val settingsRepository: SettingsRepository,
    private val webServerPreferences: WebServerPreferences,
    private val budgetRepository: BudgetRepository,
    private val loanRepository: LoanRepository,
    private val plannedPaymentRepository: PlannedPaymentRepository,
    private val tagRepository: TagRepository,
    private val currencyRepository: CurrencyRepository,
    private val filterRepository: FilterRepository,
    private val cardRepository: CardRepository,
    private val cardComputerRegistry: CardComputerRegistry,
    private val templateRepository: TemplateRepository,
    private val transactionManager: TransactionManager,
    private val plannedPaymentConfirmer: PlannedPaymentConfirmer,
    private val transactionUseCases: TransactionUseCases,
    private val accountUseCases: AccountUseCases,
    private val appLockGate: AppLockGate,
    private val attachmentRepository: AttachmentRepository,
    private val attachmentProcessor: AttachmentProcessor
) : WebServerRepository {

    private val _serverState = MutableStateFlow<WebServerState>(WebServerState.Stopped)
    override val serverState: StateFlow<WebServerState> = _serverState.asStateFlow()
    override val isEnabled: Flow<Boolean> = webServerPreferences.isEnabled
    override val stayAlive: Flow<Boolean> = webServerPreferences.stayAlive

    private val serverMutex = Mutex()
    private var engine: EmbeddedServer<*, *>? = null
    private var serverScope: CoroutineScope? = null
    private val authSessionManager = AuthSessionManager()
    private var lastActivityTime = System.currentTimeMillis()

    private val activityTrackerPlugin = createApplicationPlugin("ActivityTracker") {
        onCall { _ ->
            lastActivityTime = System.currentTimeMillis()
        }
    }

    override fun isRunning(): Boolean = _serverState.value is WebServerState.Running

    override fun getAccessUrl(): String? =
        (_serverState.value as? WebServerState.Running)?.accessUrl

    override fun getAccessCode(): String? =
        (_serverState.value as? WebServerState.Running)?.accessCode

    override suspend fun setEnabled(enabled: Boolean) = webServerPreferences.setEnabled(enabled)

    override suspend fun setStayAlive(stayAlive: Boolean) = webServerPreferences.setStayAlive(stayAlive)

    override fun isConnectedToWifi(): Boolean = NetworkUtils.isConnectedToWifi(context)

    override suspend fun start() = serverMutex.withLock {
        if (isRunning()) return@withLock
        _serverState.value = WebServerState.Starting
        lastActivityTime = System.currentTimeMillis()

        val ip = NetworkUtils.getWifiInterfaceIp(context)
            ?: NetworkUtils.getAnyAvailableIp()
            ?: "127.0.0.1"

        authSessionManager.initialize()
        val accessCode = authSessionManager.getAccessCode()

        val routes = WebApiRoutes(
            context = context,
            authSessionManager = authSessionManager,
            transactionRepository = transactionRepository,
            accountRepository = accountRepository,
            categoryRepository = categoryRepository,
            settingsRepository = settingsRepository,
            budgetRepository = budgetRepository,
            loanRepository = loanRepository,
            plannedPaymentRepository = plannedPaymentRepository,
            tagRepository = tagRepository,
            currencyRepository = currencyRepository,
            filterRepository = filterRepository,
            cardRepository = cardRepository,
            cardComputerRegistry = cardComputerRegistry,
            templateRepository = templateRepository,
            transactionManager = transactionManager,
            plannedPaymentConfirmer = plannedPaymentConfirmer,
            transactionUseCases = transactionUseCases,
            accountUseCases = accountUseCases,
            appLockGate = appLockGate,
            attachmentRepository = attachmentRepository,
            attachmentProcessor = attachmentProcessor
        )

        try {
            val serverJson = Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
                allowSpecialFloatingPointValues = true
            }
            engine = embeddedServer(CIO, host = ip, port = SERVER_PORT) {
                install(ContentNegotiation) { json(serverJson) }
                install(Compression) { gzip() }
                install(activityTrackerPlugin)
                install(StatusPages) {
                    exception<Throwable> { call, cause ->
                        call.respond(
                            HttpStatusCode.InternalServerError,
                            mapOf("success" to false, "error" to "Internal server error: ${cause.message ?: cause.toString()}")
                        )
                    }
                }
                install(DefaultHeaders) {
                    header(
                        "Content-Security-Policy",
                        "default-src 'self'; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'"
                    )
                    header("X-Content-Type-Options", "nosniff")
                    header("X-Frame-Options", "DENY")
                    header("Referrer-Policy", "no-referrer")
                }
                installDebugPlugins()
                with(routes) { installRoutes() }
            }.start(wait = false)

            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            serverScope = scope

            scope.launch {
                while (isActive) {
                    delay(5 * 60 * 1000L) // Check every 5 minutes
                    authSessionManager.purgeExpiredSessions()

                    // Auto-stop if idle for more than IDLE_TIMEOUT
                    if (System.currentTimeMillis() - lastActivityTime > IDLE_TIMEOUT_MS) {
                        stop()
                    }
                }
            }

            _serverState.value = WebServerState.Running(
                ip = ip,
                port = SERVER_PORT,
                accessCode = accessCode
            )
        } catch (e: Exception) {
            _serverState.value = WebServerState.Error(e.message ?: "Failed to start server")
            engine = null
            serverScope?.cancel()
            serverScope = null
        }
    }

    override suspend fun stop() = serverMutex.withLock {
        authSessionManager.invalidateSession()
        engine?.stop(gracePeriodMillis = 500, timeoutMillis = 2000)
        engine = null
        serverScope?.cancel()
        serverScope = null
        _serverState.value = WebServerState.Stopped

        // Also ensure preference is updated to reflect stopped state
        webServerPreferences.setEnabled(false)
    }

    companion object {
        const val SERVER_PORT = 8192
        private const val IDLE_TIMEOUT_MS = 2 * 60 * 60 * 1000L // 2 hours
    }
}
