package com.garfiec.librechat.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import co.touchlab.kermit.Logger
import com.garfiec.librechat.MainActivity
import com.garfiec.librechat.R
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.data.datastore.AgentQuickAccessStore
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.FavoritesRepository
import com.garfiec.librechat.core.model.AgentQuickAccess
import com.garfiec.librechat.core.model.CachedAgentSummary
import com.garfiec.librechat.core.model.media.resolveAvatarUrl
import com.garfiec.librechat.shortcuts.AgentShortcutIcons
import com.garfiec.librechat.shortcuts.agentShortcutIntent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.context.GlobalContext

/**
 * 4x1 home-screen "Agent Dock" widget surfacing up to 4 starred/recent agents plus a quick
 * New Chat button. Refreshed whenever agent favorites, cached metadata, or the active account
 * changes; shows a clean signed-out prompt when no account is active.
 */
class AgentDockWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        widgetScope.launch {
            try {
                withTimeoutOrNull(WIDGET_UPDATE_TIMEOUT_MS) {
                    updateWidgets(appContext, appWidgetManager, appWidgetIds)
                }
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) { // a widget refresh must never crash the host
                Logger.w(e) { "Failed to update Agent Dock widget" }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val MAX_DOCK_AGENTS = 4
        private const val DATA_READ_TIMEOUT_MS = 3_000L
        private const val WIDGET_UPDATE_TIMEOUT_MS = 8_000L
        private const val NEW_CHAT_REQUEST_CODE = 10_000

        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private val slotIds = intArrayOf(
            R.id.agent_slot_0,
            R.id.agent_slot_1,
            R.id.agent_slot_2,
            R.id.agent_slot_3,
        )
        private val avatarIds = intArrayOf(
            R.id.agent_avatar_0,
            R.id.agent_avatar_1,
            R.id.agent_avatar_2,
            R.id.agent_avatar_3,
        )
        private val labelIds = intArrayOf(
            R.id.agent_label_0,
            R.id.agent_label_1,
            R.id.agent_label_2,
            R.id.agent_label_3,
        )

        /** Triggers an immediate asynchronous refresh of all placed Agent Dock widgets. */
        fun requestUpdate(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val ids = manager.getAppWidgetIds(ComponentName(appContext, AgentDockWidgetProvider::class.java))
            if (ids.isEmpty()) return
            widgetScope.launch {
                runCatching {
                    withTimeoutOrNull(WIDGET_UPDATE_TIMEOUT_MS) {
                        updateWidgets(appContext, manager, ids)
                    }
                }.onFailure { Logger.w(it) { "Failed to refresh Agent Dock widget" } }
            }
        }

        private suspend fun updateWidgets(
            context: Context,
            manager: AppWidgetManager,
            widgetIds: IntArray,
        ) {
            val snapshot = loadSnapshot()
            val views = RemoteViews(context.packageName, R.layout.widget_agent_dock)

            val openAppIntent = PendingIntent.getActivity(
                context,
                NEW_CHAT_REQUEST_CODE,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val newChatIntent = PendingIntent.getActivity(
                context,
                NEW_CHAT_REQUEST_CODE + MAX_DOCK_AGENTS + 1,
                Intent(Intent.ACTION_VIEW, Uri.parse("librechat://new-chat"), context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_new_chat_btn, newChatIntent)
            views.setOnClickPendingIntent(R.id.widget_empty_message, openAppIntent)

            val accountId = snapshot.accountId
            if (accountId == null) {
                hideAllSlots(views)
                views.setTextViewText(R.id.widget_empty_message, context.getString(R.string.widget_agent_dock_signed_out))
                views.setViewVisibility(R.id.widget_empty_message, View.VISIBLE)
                views.setViewVisibility(R.id.widget_new_chat_btn, View.GONE)
            } else if (snapshot.agents.isEmpty()) {
                hideAllSlots(views)
                views.setTextViewText(R.id.widget_empty_message, context.getString(R.string.widget_agent_dock_empty))
                views.setViewVisibility(R.id.widget_empty_message, View.VISIBLE)
                views.setViewVisibility(R.id.widget_new_chat_btn, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_empty_message, View.GONE)
                views.setViewVisibility(R.id.widget_new_chat_btn, View.VISIBLE)
                val avatars = coroutineScope {
                    snapshot.agents.map { agent ->
                        async {
                            AgentShortcutIcons.renderWidgetAvatarBitmap(
                                context = context,
                                agentId = agent.id,
                                label = agent.name,
                                avatarUrl = resolveAvatarUrl(agent.avatarUrl, snapshot.serverUrl),
                            )
                        }
                    }.awaitAll()
                }
                for (i in 0 until MAX_DOCK_AGENTS) {
                    val agent = snapshot.agents.getOrNull(i)
                    if (agent == null) {
                        views.setViewVisibility(slotIds[i], View.GONE)
                        continue
                    }
                    views.setViewVisibility(slotIds[i], View.VISIBLE)
                    views.setTextViewText(labelIds[i], agent.name)
                    views.setImageViewBitmap(avatarIds[i], avatars[i])
                    val launchIntent = agentShortcutIntent(context, agent.id, accountId).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    }
                    val pendingIntent = PendingIntent.getActivity(
                        context,
                        NEW_CHAT_REQUEST_CODE + 1 + i,
                        launchIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    views.setOnClickPendingIntent(slotIds[i], pendingIntent)
                }
            }

            widgetIds.forEach { id -> manager.updateAppWidget(id, views) }
        }

        private fun hideAllSlots(views: RemoteViews) {
            slotIds.forEach { id -> views.setViewVisibility(id, View.GONE) }
        }

        // The widget provider is instantiated by the system, so Koin is reached via the global context.
        @Suppress("NoGlobalContextAccess")
        private suspend fun loadSnapshot(): DockSnapshot {
            val koin = GlobalContext.getOrNull() ?: return DockSnapshot(null, emptyList(), "")
            return withTimeoutOrNull(DATA_READ_TIMEOUT_MS) {
                val activeAccountProvider = koin.get<ActiveAccountProvider>()
                val resolved = activeAccountProvider.state
                    .filterIsInstance<AccountState.Resolved>()
                    .first()
                val accountId = resolved.id?.value ?: return@withTimeoutOrNull DockSnapshot(null, emptyList(), "")

                val quickAccessStore = koin.get<AgentQuickAccessStore>()
                val favoritesRepository = koin.get<FavoritesRepository>()
                val serverDataStore = koin.get<ServerDataStore>()

                val favorites = favoritesRepository.favorites.first()
                val cached = quickAccessStore.cachedAgents.first()
                val recent = quickAccessStore.recentAgentIds.first()
                val serverUrl = serverDataStore.currentUrlFlow.first().orEmpty()

                val starred = AgentQuickAccess.resolveStarredAgents(
                    favorites = favorites,
                    liveAgents = emptyList(),
                    cachedAgents = cached,
                    recentAgentIds = recent,
                )
                val seenIds = starred.mapTo(HashSet()) { it.id }
                val mruRank = recent.withIndex().associate { (idx, id) -> id to idx }
                val backfill = cached
                    .filter { it.id !in seenIds && it.name.isNotBlank() }
                    .sortedBy { mruRank[it.id] ?: Int.MAX_VALUE }
                val combined = (starred + backfill).take(MAX_DOCK_AGENTS)
                DockSnapshot(accountId = accountId, agents = combined, serverUrl = serverUrl)
            } ?: DockSnapshot(null, emptyList(), "")
        }

        private data class DockSnapshot(
            val accountId: String?,
            val agents: List<CachedAgentSummary>,
            val serverUrl: String,
        )
    }
}
