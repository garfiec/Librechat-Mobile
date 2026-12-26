package com.garfiec.librechat

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.ShareLinkMatcher
import com.garfiec.librechat.core.common.locale.deviceLocaleTags
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.data.datastore.AgentQuickAccessStore
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.FavoritesRepository
import com.garfiec.librechat.core.model.AgentQuickAccess
import com.garfiec.librechat.core.model.AgentShortcutRecord
import com.garfiec.librechat.core.model.CachedAgentSummary
import com.garfiec.librechat.core.model.ModelRef
import com.garfiec.librechat.core.model.SHORTCUT_CANDIDATE_FACTOR
import com.garfiec.librechat.core.model.config.localeCandidates
import com.garfiec.librechat.core.model.offeredSpecs
import com.garfiec.librechat.core.model.reconciledWith
import com.garfiec.librechat.core.ui.components.AgentPinTarget
import com.garfiec.librechat.core.ui.components.ProvideAddAgentToHomeScreen
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.feature.chat.ShareIntentConsumer
import com.garfiec.librechat.feature.chat.SharedContent
import com.garfiec.librechat.feature.chat.components.artifact.artifactAppIntent
import com.garfiec.librechat.feature.chat.components.artifact.retargetPinnedArtifactShortcuts
import com.garfiec.librechat.navigation.LibreChatNavHost
import com.garfiec.librechat.navigation.toDeepLinkUri
import com.garfiec.librechat.shared.navigation.AppShortcuts
import com.garfiec.librechat.shared.navigation.DeepLinkInbox
import com.garfiec.librechat.shared.navigation.DeepLinkResolution
import com.garfiec.librechat.shared.navigation.DeepLinks
import com.garfiec.librechat.shortcuts.ModelShortcuts
import com.garfiec.librechat.shortcuts.requestPinAgentShortcut
import com.garfiec.librechat.shortcuts.syncPinnedAgentShortcuts
import com.garfiec.librechat.widget.AgentDockWidgetProvider
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

private const val KEY_PENDING_SHARED_LINK = "pending_shared_link"

private enum class IntentOutcome { Handled, ArtifactApp }

private data class ShortcutPublishSnapshot(
    val accountId: String?,
    val models: List<ModelRef>,
    val shareAgents: List<CachedAgentSummary>,
    val serverUrl: String,
)

class MainActivity : ComponentActivity() {

    private val connectivityObserver: ConnectivityObserver by inject()
    private val settingsDataStore: SettingsDataStore by inject()
    private val configRepository: ConfigRepository by inject()
    private val deepLinkInbox: DeepLinkInbox by inject()
    private val activeAccountProvider: ActiveAccountProvider by inject()
    private val agentQuickAccessStore: AgentQuickAccessStore by inject()
    private val favoritesRepository: FavoritesRepository by inject()
    private val serverDataStore: ServerDataStore by inject()

    /** Shared-in text that is exactly one `/share/` link, waiting for the nav host to route it. */
    private var sharedLinkText by mutableStateOf<String?>(null)

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Only process the launch intent on a genuinely fresh start. On recreation (a theme or
        // locale change, a restore) it is still sticky; re-processing would re-fire the deep link
        // and yank the user back to it. A link not yet placed survives a recreation in DeepLinkInbox.
        // Restore a shared-in link the nav host hadn't consumed (see onSaveInstanceState).
        if (savedInstanceState == null) {
            retargetPinnedArtifactShortcuts(this)
            // Started only to hand a pinned artifact to its own app: there is no Switchboard to show.
            if (handleIntent(intent) == IntentOutcome.ArtifactApp) {
                finishAndRemoveTask()
                return
            }
        } else {
            sharedLinkText = savedInstanceState.getString(KEY_PENDING_SHARED_LINK)
        }

        observeShortcutsAndWidgets()

        setContent {
            val isConnected by connectivityObserver.isConnected.collectAsStateWithLifecycle(initialValue = true)
            val accountState by activeAccountProvider.state.collectAsStateWithLifecycle()
            val activeAccountId = (accountState as? AccountState.Resolved)?.id?.value
            val canPinShortcuts = remember { ShortcutManagerCompat.isRequestPinShortcutSupported(this@MainActivity) }
            val addAgentToHomeScreen: ((AgentPinTarget, String, String?) -> Unit)? =
                remember(canPinShortcuts, activeAccountId) {
                    val accountId = activeAccountId?.takeIf { canPinShortcuts } ?: return@remember null
                    val pinAction: (AgentPinTarget, String, String?) -> Unit = { target, label, emoji ->
                        lifecycleScope.launch {
                            requestPinAgentShortcut(
                                context = this@MainActivity,
                                accountId = accountId,
                                target = target,
                                label = label,
                                emoji = emoji,
                                save = agentQuickAccessStore::savePinnedShortcut,
                            )
                        }
                    }
                    pinAction
                }
            SwitchboardTheme(window) { appLocale ->
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .clearFocusOnTap()
                        .semantics { testTagsAsResourceId = true },
                ) {
                    ProvideAddAgentToHomeScreen(addAction = addAgentToHomeScreen) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            AnimatedVisibility(
                                visible = !isConnected,
                                enter = expandVertically(),
                                exit = shrinkVertically(),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.errorContainer)
                                        .windowInsetsPadding(WindowInsets.statusBars)
                                        .padding(vertical = 6.dp, horizontal = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(R.string.no_connection),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                }
                            }
                            LibreChatNavHost(
                                sharedLinkText = sharedLinkText,
                                onSharedLinkConsume = { sharedLinkText = null },
                                appLocaleTag = appLocale,
                                modifier = Modifier
                                    .weight(1f)
                                    .then(
                                        if (!isConnected) {
                                            Modifier.consumeWindowInsets(WindowInsets.statusBars)
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Keeps dynamic app-icon shortcuts, Direct Share agent targets, pinned agent shortcut metadata,
     * and the Agent Dock home-screen widget in sync with the active account. Emitting a null
     * account clears dynamic/cached shortcuts and flips the widget to its signed-out prompt.
     */
    private fun observeShortcutsAndWidgets() {
        val activeAccountIdFlow = activeAccountProvider.state
            .map { (it as? AccountState.Resolved)?.id?.value }
            .distinctUntilChanged()

        val agentContextFlow = combine(
            favoritesRepository.favorites,
            agentQuickAccessStore.cachedAgents,
            agentQuickAccessStore.recentAgentIds,
            serverDataStore.currentUrlFlow.map { it.orEmpty() },
            activeAccountIdFlow,
        ) { favorites, cachedAgents, recentAgentIds, serverUrl, accountId ->
            AgentShortcutContext(
                accountId = accountId,
                favorites = favorites,
                cachedAgents = cachedAgents,
                recentAgentIds = recentAgentIds,
                serverUrl = serverUrl,
            )
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(
                        settingsDataStore.topUsedModels(ModelShortcuts.maxCount * SHORTCUT_CANDIDATE_FACTOR),
                        configRepository.startupConfig,
                        configRepository.endpointConfigs,
                        settingsDataStore.selectedLanguage,
                        agentContextFlow,
                    ) { models, config, endpoints, language, agentCtx ->
                        val reconciled = models.reconciledWith(
                            specs = config.offeredSpecs,
                            locales = localeCandidates(language, deviceLocaleTags()),
                            endpointConfigs = endpoints,
                            agents = agentCtx.cachedAgents,
                        )
                        val ranked = AgentQuickAccess.rankShortcutsWithFavorites(
                            topUsed = reconciled,
                            favorites = agentCtx.favorites,
                            knownAgents = agentCtx.cachedAgents,
                            limit = ModelShortcuts.maxCount,
                        )
                        val starred = AgentQuickAccess.resolveStarredAgents(
                            favorites = agentCtx.favorites,
                            liveAgents = emptyList(),
                            cachedAgents = agentCtx.cachedAgents,
                            recentAgentIds = agentCtx.recentAgentIds,
                        )
                        val shareAgents = if (starred.isNotEmpty()) {
                            starred
                        } else {
                            agentCtx.cachedAgents.take(ModelShortcuts.maxCount)
                        }
                        ShortcutPublishSnapshot(
                            accountId = agentCtx.accountId,
                            models = ranked,
                            shareAgents = shareAgents,
                            serverUrl = agentCtx.serverUrl,
                        )
                    }
                        .distinctUntilChanged()
                        .collect { snapshot ->
                            ModelShortcuts.publish(
                                context = this@MainActivity,
                                accountId = snapshot.accountId,
                                models = snapshot.models,
                                shareAgents = snapshot.shareAgents,
                                serverUrl = snapshot.serverUrl,
                            )
                            AgentDockWidgetProvider.requestUpdate(this@MainActivity)
                        }
                }

                launch {
                    combine(
                        activeAccountIdFlow,
                        agentQuickAccessStore.cachedAgents,
                        agentQuickAccessStore.pinnedShortcuts,
                        serverDataStore.currentUrlFlow.map { it.orEmpty() },
                    ) { accountId, cached, pinned, serverUrl ->
                        PinnedSyncInput(accountId, cached, pinned, serverUrl)
                    }
                        .distinctUntilChanged()
                        .collect { input ->
                            val accountId = input.accountId ?: return@collect
                            syncPinnedAgentShortcuts(
                                context = this@MainActivity,
                                accountId = accountId,
                                cachedAgents = input.cached,
                                pinnedRecords = input.pinned,
                                serverUrl = input.serverUrl,
                                onRecordUpdated = agentQuickAccessStore::savePinnedShortcut,
                            )
                        }
                }

                observeAgentUsageReporting(this)
            }
        }
    }

    private fun observeAgentUsageReporting(scope: kotlinx.coroutines.CoroutineScope) {
        scope.launch {
            agentQuickAccessStore.agentUsedEvents.collect { (accountId, agentId) ->
                runCatching {
                    ShortcutManagerCompat.reportShortcutUsed(
                        this@MainActivity,
                        AgentShortcutRecord.idFor(accountId, agentId),
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Preserve a shared-in link the nav host hasn't consumed yet, so a recreation during the
        // warm-up gate doesn't drop it (restored in onCreate). A consumed link is already null.
        sharedLinkText?.let { outState.putString(KEY_PENDING_SHARED_LINK, it) }
    }

    // Ctrl/⌘+Shift+F is caught here, before Compose, which misses it while nothing holds focus (see AppShortcuts).
    // RestrictedApi: overriding dispatchKeyEvent is public Activity API; lint resolves the super call to
    // androidx.core's ComponentActivity override, which is marked library-group only.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val searchShortcut = event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
            event.keyCode == KeyEvent.KEYCODE_F && event.isShiftPressed && (event.isCtrlPressed || event.isMetaPressed)
        if (searchShortcut && AppShortcuts.openSearch?.invoke() == true) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Keep getIntent() pointing at the latest intent so a later recreation doesn't re-read a stale one.
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?): IntentOutcome {
        if (intent == null) return IntentOutcome.Handled

        when {
            intent.action == Intent.ACTION_SEND -> handleShareIntent(intent)
            intent.action == Intent.ACTION_SEND_MULTIPLE -> handleShareMultipleIntent(intent)
            intent.action == Intent.ACTION_VIEW && intent.data?.scheme == ContentResolver.SCHEME_CONTENT ->
                handleOpenWithIntent(intent)
            else -> return handleDeepLink(intent)
        }
        return IntentOutcome.Handled
    }

    private fun handleOpenWithIntent(intent: Intent) {
        val uri = intent.data ?: return
        Logger.d { "Open-with intent received" }
        ShareIntentConsumer.setPendingShare(SharedContent(fileUris = listOf(uri)))
    }

    private fun handleDeepLink(intent: Intent): IntentOutcome {
        val uri = intent.data?.takeIf { it.scheme == DeepLinks.SCHEME } ?: return IntentOutcome.Handled
        // Same resolver the nav host uses — the accept decision and the routing decision can't
        // drift because they're one source of truth. Anything it doesn't route is dropped here.
        val link = uri.toDeepLinkUri()
        when (val resolution = DeepLinks.resolve(link)) {
            DeepLinkResolution.None -> Logger.w { "Ignoring unhandled deep link: $uri" }
            // Icons pinned by older builds still target this activity.
            is DeepLinkResolution.ArtifactApp -> {
                startActivity(artifactAppIntent(this, resolution.snapshotId))
                return IntentOutcome.ArtifactApp
            }
            else -> deepLinkInbox.post(link)
        }
        return IntentOutcome.Handled
    }

    private fun handleShareIntent(intent: Intent) {
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)

        @Suppress("DEPRECATION")
        val sharedUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

        val fileUris = if (sharedUri != null) listOf(sharedUri) else emptyList()
        val directShareTarget = parseDirectShareTarget(intent)

        // Text that is exactly one shared-chat link goes to the nav host: only it can tell whether a
        // signed-in account is on that server, and it sends anything it can't open to the composer.
        // Skip this shortcut if the user explicitly picked a Direct Share agent target.
        if (directShareTarget == null && sharedText != null && fileUris.isEmpty() && ShareLinkMatcher.parse(sharedText) != null) {
            Logger.d { "Share intent received: a shared-chat link" }
            sharedLinkText = sharedText
            return
        }

        if (sharedText != null || fileUris.isNotEmpty()) {
            Logger.d {
                "Share intent received: text=${sharedText != null}, uris=${fileUris.size}, " +
                    "directAgent=${directShareTarget != null}"
            }
            // Staged only — the nav host addresses it to whichever chat is on screen (or the target agent).
            ShareIntentConsumer.setPendingShare(
                SharedContent(
                    text = sharedText,
                    fileUris = fileUris,
                    targetAccountId = directShareTarget?.first,
                    targetAgentId = directShareTarget?.second,
                ),
            )
        }
    }

    private fun handleShareMultipleIntent(intent: Intent) {
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)

        @Suppress("DEPRECATION")
        val sharedUris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
        }

        val directShareTarget = parseDirectShareTarget(intent)
        if (sharedText != null || !sharedUris.isNullOrEmpty()) {
            Logger.d {
                "Share multiple intent received: text=${sharedText != null}, " +
                    "uris=${sharedUris?.size ?: 0}, directAgent=${directShareTarget != null}"
            }
            ShareIntentConsumer.setPendingShare(
                SharedContent(
                    text = sharedText,
                    fileUris = sharedUris.orEmpty(),
                    targetAccountId = directShareTarget?.first,
                    targetAgentId = directShareTarget?.second,
                ),
            )
        }
    }

    private fun parseDirectShareTarget(intent: Intent): Pair<String, String>? {
        val shortcutId = intent.getStringExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID) ?: return null
        return AgentShortcutRecord.parseId(shortcutId)
    }
}

private data class AgentShortcutContext(
    val accountId: String?,
    val favorites: List<com.garfiec.librechat.core.model.UserFavorite>,
    val cachedAgents: List<CachedAgentSummary>,
    val recentAgentIds: List<String>,
    val serverUrl: String,
)

private data class PinnedSyncInput(
    val accountId: String?,
    val cached: List<CachedAgentSummary>,
    val pinned: List<AgentShortcutRecord>,
    val serverUrl: String,
)
