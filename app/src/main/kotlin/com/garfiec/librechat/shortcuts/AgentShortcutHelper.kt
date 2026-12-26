package com.garfiec.librechat.shortcuts

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import co.touchlab.kermit.Logger
import com.garfiec.librechat.MainActivity
import com.garfiec.librechat.core.model.AgentShortcutRecord
import com.garfiec.librechat.core.model.CachedAgentSummary
import com.garfiec.librechat.core.model.media.resolveAvatarUrl
import com.garfiec.librechat.core.ui.components.AgentPinTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private const val ACTION_AGENT_PIN_CONFIRMED = "com.garfiec.librechat.agent.PIN_CONFIRMED"
private const val EXTRA_AGENT_SHORTCUT_ID = "agent_shortcut_id"
private const val PIN_CONFIRM_TIMEOUT_MS = 5 * 60 * 1000L

private class PendingAgentPin(
    val record: AgentShortcutRecord,
    val save: suspend (AgentShortcutRecord) -> Unit,
)

private val pendingAgentPins = ConcurrentHashMap<String, PendingAgentPin>()
private val agentPinScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private val agentPinReceiverRegistered = AtomicBoolean(false)
private val agentPinRequestCode = AtomicInteger(0)

private fun ensureAgentPinReceiver(appContext: Context) {
    if (!agentPinReceiverRegistered.compareAndSet(false, true)) return
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getStringExtra(EXTRA_AGENT_SHORTCUT_ID) ?: return
            val pending = pendingAgentPins.remove(id) ?: return
            agentPinScope.launch { pending.save(pending.record) }
        }
    }
    ContextCompat.registerReceiver(
        appContext,
        receiver,
        IntentFilter(ACTION_AGENT_PIN_CONFIRMED),
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
}

/** Builds the deep-link intent that launches a new chat with [agentId] scoped to [accountId]. */
fun agentShortcutIntent(context: Context, agentId: String, accountId: String?): Intent {
    val accountQuery = accountId?.takeIf { it.isNotBlank() }?.let { "?account=${Uri.encode(it)}" }.orEmpty()
    val uri = Uri.parse("librechat://agent/${Uri.encode(agentId)}$accountQuery")
    return Intent(Intent.ACTION_VIEW, uri, context, MainActivity::class.java)
}

/**
 * Requests Android's system pin-shortcut prompt for an agent. Persists [AgentShortcutRecord] via
 * [save] only when the launcher confirms placement, preventing orphan records if the user cancels.
 */
suspend fun requestPinAgentShortcut(
    context: Context,
    accountId: String,
    target: AgentPinTarget,
    label: String,
    emoji: String?,
    save: suspend (AgentShortcutRecord) -> Unit,
): Boolean {
    if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
    val appContext = context.applicationContext
    ensureAgentPinReceiver(appContext)

    val cleanedLabel = label.trim().ifBlank { target.name }
    val customLabel = cleanedLabel.takeUnless { it == target.name }
    val shortcutId = AgentShortcutRecord.pinnedIdFor(accountId, target.agentId, java.util.UUID.randomUUID().toString())
    val record = AgentShortcutRecord(
        shortcutId = shortcutId,
        accountId = accountId,
        agentId = target.agentId,
        label = target.name,
        customLabel = customLabel,
        emoji = emoji,
        avatarUrl = target.avatarUrl,
    )

    val bitmap = AgentShortcutIcons.renderShortcutBitmap(
        context = appContext,
        agentId = target.agentId,
        label = cleanedLabel,
        avatarUrl = target.avatarUrl,
        emoji = emoji,
    )
    val info = ShortcutInfoCompat.Builder(appContext, shortcutId)
        .setShortLabel(cleanedLabel)
        .setLongLabel(cleanedLabel)
        .setIcon(IconCompat.createWithAdaptiveBitmap(bitmap))
        .setIntent(agentShortcutIntent(appContext, target.agentId, accountId))
        .build()

    val pending = PendingAgentPin(record, save)
    pendingAgentPins[shortcutId] = pending
    val callback = PendingIntent.getBroadcast(
        appContext,
        agentPinRequestCode.getAndIncrement(),
        Intent(ACTION_AGENT_PIN_CONFIRMED)
            .setPackage(appContext.packageName)
            .putExtra(EXTRA_AGENT_SHORTCUT_ID, shortcutId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val dispatched = runCatching {
        ShortcutManagerCompat.requestPinShortcut(context, info, callback.intentSender)
    }.onFailure { Logger.w(it) { "Failed to request pinned agent shortcut" } }
        .getOrDefault(false)
    if (dispatched) {
        agentPinScope.launch {
            delay(PIN_CONFIRM_TIMEOUT_MS)
            pendingAgentPins.remove(shortcutId, pending)
        }
    } else {
        pendingAgentPins.remove(shortcutId, pending)
    }
    return dispatched
}

/**
 * Refreshes labels and icons on already-pinned agent shortcuts when the agent metadata updates
 * server-side. Custom user labels and custom emojis are preserved.
 */
suspend fun syncPinnedAgentShortcuts(
    context: Context,
    accountId: String,
    cachedAgents: List<CachedAgentSummary>,
    pinnedRecords: List<AgentShortcutRecord>,
    serverUrl: String,
    onRecordUpdated: suspend (AgentShortcutRecord) -> Unit,
) {
    if (pinnedRecords.isEmpty() || cachedAgents.isEmpty() || serverUrl.isBlank()) return
    val appContext = context.applicationContext
    val agentsById = cachedAgents.associateBy { it.id }

    withContext(Dispatchers.Default) {
        runCatching {
            val launcherPinnedIds = ShortcutManagerCompat.getShortcuts(
                appContext,
                ShortcutManagerCompat.FLAG_MATCH_PINNED,
            ).mapTo(HashSet()) { it.id }

            val updates = mutableListOf<ShortcutInfoCompat>()
            val updatedRecords = mutableListOf<AgentShortcutRecord>()

            val staleRecords = pinnedRecords
                .filter { it.accountId == accountId && it.shortcutId in launcherPinnedIds }
                .mapNotNull { record ->
                    val fresh = agentsById[record.agentId] ?: return@mapNotNull null
                    val resolvedAvatar = resolveAvatarUrl(fresh.avatarUrl, serverUrl)
                    val changed = fresh.name != record.label || resolvedAvatar != record.avatarUrl
                    if (changed) record.copy(label = fresh.name, avatarUrl = resolvedAvatar) else null
                }

            for (nextRecord in staleRecords) {
                updatedRecords.add(nextRecord)
                val nextLabel = nextRecord.displayLabel
                val bitmap = AgentShortcutIcons.renderShortcutBitmap(
                    context = appContext,
                    agentId = nextRecord.agentId,
                    label = nextLabel,
                    avatarUrl = nextRecord.avatarUrl,
                    emoji = nextRecord.emoji,
                )
                updates.add(
                    ShortcutInfoCompat.Builder(appContext, nextRecord.shortcutId)
                        .setShortLabel(nextLabel)
                        .setLongLabel(nextLabel)
                        .setIcon(IconCompat.createWithAdaptiveBitmap(bitmap))
                        .setIntent(agentShortcutIntent(appContext, nextRecord.agentId, accountId))
                        .build(),
                )
            }

            if (updates.isNotEmpty()) {
                ShortcutManagerCompat.updateShortcuts(appContext, updates)
                updatedRecords.forEach { onRecordUpdated(it) }
            }
        }.onFailure { Logger.w(it) { "Failed to sync pinned agent shortcuts" } }
    }
}
