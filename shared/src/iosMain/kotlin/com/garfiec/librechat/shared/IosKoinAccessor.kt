package com.garfiec.librechat.shared

import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.lifecycle.DeferredWorkWindow
import com.garfiec.librechat.core.common.locale.deviceLocaleTags
import com.garfiec.librechat.core.data.datastore.AgentQuickAccessStore
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.prefetch.PrefetchBackgroundRunner
import com.garfiec.librechat.core.data.prefetch.PrefetchController
import com.garfiec.librechat.core.data.prefetch.PrefetchScheduler
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.FavoritesRepository
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.model.AgentQuickAccess
import com.garfiec.librechat.core.model.ModelRef
import com.garfiec.librechat.core.model.SHORTCUT_CANDIDATE_FACTOR
import com.garfiec.librechat.core.model.config.localeCandidates
import com.garfiec.librechat.core.model.offeredSpecs
import com.garfiec.librechat.core.model.prefetch.PrefetchRunOutcome
import com.garfiec.librechat.core.model.reconciledWith
import com.garfiec.librechat.shared.navigation.DeepLinkInbox
import com.garfiec.librechat.shared.navigation.DeepLinkUri
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.koin.core.Koin
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Swift-callable accessors for Koin-managed singletons.
 * The Koin instance is stored here by startIosKoin() and used
 * by Swift via typed helper functions.
 *
 * All functions use @Throws to ensure Kotlin exceptions propagate
 * as NSError to Swift rather than causing SIGABRT via
 * trapOnUndeclaredException.
 */
@Suppress("TooManyFunctions") // Swift-callable Koin bridge surface
object IosKoinAccessor {

    internal lateinit var koin: Koin

    @Throws(Exception::class)
    fun getSDK(): LibreChatSDK = koin.get()

    @Throws(Exception::class)
    fun getServerDataStore(): ServerDataStore = koin.get()

    @Throws(Exception::class)
    fun getAuthRepository(): AuthRepository = koin.get()

    @Throws(Exception::class)
    fun getFileRepository(): FileRepository = koin.get()

    @Throws(Exception::class)
    fun getConfigRepository(): ConfigRepository = koin.get()

    /** Active signed-in account id, or null while warming or logged out. */
    @Throws(Exception::class)
    fun currentActiveAccountId(): String? = koin.get<ActiveAccountProvider>().currentAccountId()?.value

    /**
     * Snapshot of the account's top models and agents, for the Swift layer to publish as
     * home-screen quick actions (typically read when the app backgrounds). Combines usage ranking
     * with server-synced favorites boost/backfill and persisted agent display names.
     */
    @Throws(Exception::class)
    suspend fun currentTopModels(limit: Int): List<ModelRef> {
        currentActiveAccountId() ?: return emptyList()
        val config = koin.get<ConfigRepository>()
        val settings = koin.get<SettingsDataStore>()
        val favorites = koin.get<FavoritesRepository>().favorites.first()
        val cachedAgents = koin.get<AgentQuickAccessStore>().cachedAgents.first()
        val reconciled = settings.topUsedModels(limit * SHORTCUT_CANDIDATE_FACTOR).first().reconciledWith(
            specs = config.startupConfig.value.offeredSpecs,
            locales = localeCandidates(settings.selectedLanguage.first(), deviceLocaleTags()),
            endpointConfigs = config.endpointConfigs.value,
            agents = cachedAgents,
        )
        return AgentQuickAccess.rankShortcutsWithFavorites(
            topUsed = reconciled,
            favorites = favorites,
            knownAgents = cachedAgents,
            limit = limit,
        )
    }

    /**
     * Routes a tapped model quick action into the shared navigation host — opens a new chat on the
     * model, or on [spec] when the quick action was recorded from one.
     */
    @Throws(Exception::class)
    fun requestModelShortcut(endpoint: String, model: String, spec: String?, accountId: String? = null) {
        val query = buildMap {
            put("endpoint", endpoint)
            put("model", model)
            spec?.let { put("spec", it) }
            accountId?.takeIf { it.isNotBlank() }?.let { put("account", it) }
        }
        koin.get<DeepLinkInbox>().post(DeepLinkUri(host = "model", pathSegments = emptyList(), query = query))
    }

    /** Routes a tapped agent quick action into the shared navigation host. */
    @Throws(Exception::class)
    fun requestAgentShortcut(agentId: String, accountId: String? = null) {
        val query = buildMap {
            accountId?.takeIf { it.isNotBlank() }?.let { put("account", it) }
        }
        koin.get<DeepLinkInbox>().post(DeepLinkUri(host = "agent", pathSegments = listOf(agentId), query = query))
    }

    /** Routes a `librechat://` URL the scene received into the shared navigation host; anything else is ignored. */
    @Throws(Exception::class)
    fun openDeepLink(url: String) {
        val link = DeepLinkUri.parse(url) ?: return
        koin.get<DeepLinkInbox>().post(link)
    }

    /**
     * Serializes background runs. iOS may launch both task types into the same process, and the
     * second's start handshake would latch onto the pass the first is waiting on, wait it out, and
     * record that result as its own — overwriting the first's entry in the readout.
     */
    private val backgroundRunLock = Mutex()

    /**
     * Runs one prefetch pass for a `BGTask` handler and queues the next occurrence, returning whether
     * it reached a verdict — which is what the handler reports to `setTaskCompleted`.
     *
     * iOS drops a task request once it launches the task, so something has to queue the next one or
     * the feature fires exactly once — and the coordinator cannot: it acts only when its decision
     * *changes*, so in a process already running with prefetching on it stays silent.
     */
    @Throws(Exception::class)
    suspend fun runBackgroundPrefetch(budgetSeconds: Double): Boolean {
        // A second concurrent launch has nothing to do — the first run's reschedule re-queues both
        // identifiers — so it reports success rather than starting a competing pass.
        if (!backgroundRunLock.tryLock()) return true
        try {
            var outcome = PrefetchRunOutcome.INTERRUPTED
            try {
                outcome = koin.get<PrefetchBackgroundRunner>().runOnce(budgetSeconds.seconds)
                return outcome != PrefetchRunOutcome.INTERRUPTED
            } finally {
                // On the way out however we leave, and uncancellable: expiration cancels this
                // coroutine, and by then iOS has already consumed the request that launched us —
                // skipping the re-queue there takes the feature off the air for good.
                withContext(NonCancellable) { rescheduleAfter(outcome) }
            }
        } finally {
            backgroundRunLock.unlock()
        }
    }

    /**
     * Queues the next occurrence, unless this run found the conditions the coordinator schedules on
     * to be unmet. Re-queueing on either verdict resurrects work the coordinator has just cancelled —
     * and `AppPreferences.PrefetchEnabled` is global rather than account-scoped, so nothing would ever cancel it
     * again and a signed-out device would keep waking every few hours indefinitely.
     */
    private suspend fun rescheduleAfter(outcome: PrefetchRunOutcome) {
        if (outcome == PrefetchRunOutcome.DISABLED || outcome == PrefetchRunOutcome.NO_SESSION) return
        koin.get<PrefetchScheduler>()
            .ensureScheduled(koin.get<PreferenceStore>().observe(AppPreferences.PrefetchOnMetered).first())
    }

    /**
     * Whether a pass is running right now. Read as the app backgrounds, to decide whether taking a
     * background task assertion is worth it — see `PrefetchBackgroundTasks.holdIfPassRunning`.
     */
    @Throws(Exception::class)
    fun isPrefetchPassInProgress(): Boolean = koin.get<PrefetchController>().passInProgress.value

    /**
     * Returns once no pass is running, so the caller can release its background task assertion.
     *
     * The settle delay is load-bearing: [PrefetchController] runs queued triggers through a single
     * collector, so the in-progress flag drops to false *between* two passes, and releasing on the
     * first false drops the assertion in that gap and lets iOS suspend the app mid-run.
     */
    @Throws(Exception::class)
    suspend fun awaitPrefetchPassEnd() {
        val controller = koin.get<PrefetchController>()
        while (true) {
            controller.passInProgress.first { !it }
            delay(PASS_SETTLE)
            if (!controller.passInProgress.value) return
        }
    }

    /**
     * Pins the deferred-work window open for exactly as long as the caller holds an OS background
     * assertion, so a pass can never outlive the thing keeping the process alive. Must be balanced by
     * [endPrefetchBackgroundRun].
     */
    @Throws(Exception::class)
    fun beginPrefetchBackgroundRun() {
        koin.get<DeferredWorkWindow>().beginBackgroundRun()
    }

    /** Releases the pin. Closing the window is what cancels a pass that is still going. */
    @Throws(Exception::class)
    fun endPrefetchBackgroundRun() {
        koin.get<DeferredWorkWindow>().endBackgroundRun()
    }

    private val PASS_SETTLE = 250.milliseconds
}
