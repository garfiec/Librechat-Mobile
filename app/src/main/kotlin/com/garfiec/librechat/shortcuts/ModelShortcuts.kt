package com.garfiec.librechat.shortcuts

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.Person
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import co.touchlab.kermit.Logger
import com.garfiec.librechat.MainActivity
import com.garfiec.librechat.R
import com.garfiec.librechat.core.model.AgentShortcutRecord
import com.garfiec.librechat.core.model.CachedAgentSummary
import com.garfiec.librechat.core.model.ModelRef
import com.garfiec.librechat.core.model.media.resolveAvatarUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Publishes the user's top models and agents as dynamic launcher app shortcuts (long-press the app
 * icon) and long-lived Android Direct Share targets (Share Sheet).
 *
 * Bare agents deep-link to `librechat://agent/<id>?account=<accountId>` with rendered avatar or
 * monogram adaptive icons; models and specs deep-link to `librechat://model?endpoint=...&model=...`.
 * When [accountId] is null (signed out), all dynamic shortcuts and cached agent Direct Share
 * targets are cleared so no outgoing account data lingers in the OS launcher or share sheet.
 */
object ModelShortcuts {

    const val SHARE_TO_AGENT_CATEGORY = "com.garfiec.librechat.category.SHARE_TO_AGENT"

    /** Launchers surface at most ~4 static+dynamic shortcuts; keep within the platform max. */
    val maxCount: Int
        get() = MAX_SHORTCUTS

    suspend fun publish(
        context: Context,
        accountId: String?,
        models: List<ModelRef>,
        shareAgents: List<CachedAgentSummary> = emptyList(),
        serverUrl: String = "",
    ) = withContext(Dispatchers.Default) {
        val appContext = context.applicationContext
        runCatching {
            if (accountId.isNullOrBlank() || (models.isEmpty() && shareAgents.isEmpty())) {
                ShortcutManagerCompat.setDynamicShortcuts(appContext, emptyList())
                purgeStaleCachedAgentShortcuts(appContext, keepIds = emptySet())
                return@runCatching
            }

            val maxAllowed = ShortcutManagerCompat.getMaxShortcutCountPerActivity(appContext)
                .coerceAtMost(MAX_SHORTCUTS)
            val capped = models.take(maxAllowed)

            val dynamicShortcuts = capped.mapIndexed { index, ref ->
                if (ref.isBareAgent) {
                    val label = ref.label?.takeIf { it.isNotBlank() } ?: ref.model
                    val resolvedAvatar = resolveAvatarUrl(ref.avatarUrl, serverUrl)
                    buildAgentShortcut(
                        context = appContext,
                        accountId = accountId,
                        agentId = ref.model,
                        label = label,
                        avatarUrl = resolvedAvatar,
                        rank = index,
                    )
                } else {
                    buildModelShortcut(
                        context = appContext,
                        accountId = accountId,
                        ref = ref,
                        rank = index,
                    )
                }
            }

            val dynamicIds = dynamicShortcuts.mapTo(HashSet()) { it.id }
            val extraShareShortcuts = shareAgents
                .filter { it.name.isNotBlank() && AgentShortcutRecord.idFor(accountId, it.id) !in dynamicIds }
                .take(MAX_SHARE_TARGETS)
                .mapIndexed { idx, agent ->
                    buildAgentShortcut(
                        context = appContext,
                        accountId = accountId,
                        agentId = agent.id,
                        label = agent.name,
                        avatarUrl = resolveAvatarUrl(agent.avatarUrl, serverUrl),
                        rank = MAX_SHORTCUTS + idx,
                    )
                }

            val maxTotal = ShortcutManagerCompat.getMaxShortcutCountPerActivity(appContext)
                .coerceAtLeast(MAX_SHORTCUTS)
            val allShortcuts = (dynamicShortcuts + extraShareShortcuts).take(maxTotal)
            ShortcutManagerCompat.setDynamicShortcuts(appContext, allShortcuts)

            // On Android 11+ (API 30), seed uncached agent Direct Share shortcuts into
            // FLAG_MATCH_CACHED in reverse order so rank 0 stays highest, without repeatedly
            // pushing already-cached shortcuts and inverting MRU order on every publish.
            val agentShortcutsToPush = (
                dynamicShortcuts.filter { it.id.startsWith(AgentShortcutRecord.PREFIX) } +
                    extraShareShortcuts
                ).take(MAX_SHARE_TARGETS)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val cachedIds = ShortcutManagerCompat.getShortcuts(
                    appContext,
                    ShortcutManagerCompat.FLAG_MATCH_CACHED,
                ).mapTo(HashSet()) { it.id }
                agentShortcutsToPush
                    .filter { it.id !in cachedIds }
                    .asReversed()
                    .forEach { shortcut ->
                        ShortcutManagerCompat.pushDynamicShortcut(appContext, shortcut)
                    }
            }

            val keepIds = (allShortcuts.map { it.id } + agentShortcutsToPush.map { it.id }).toHashSet()
            purgeStaleCachedAgentShortcuts(appContext, keepIds = keepIds)
        }.onFailure { Logger.w(it) { "Failed to publish app shortcuts" } }
    }

    private suspend fun buildAgentShortcut(
        context: Context,
        accountId: String,
        agentId: String,
        label: String,
        avatarUrl: String?,
        rank: Int,
    ): ShortcutInfoCompat {
        val bitmap = AgentShortcutIcons.renderShortcutBitmap(
            context = context,
            agentId = agentId,
            label = label,
            avatarUrl = avatarUrl,
        )
        val icon = IconCompat.createWithAdaptiveBitmap(bitmap)
        val person = Person.Builder()
            .setName(label)
            .setIcon(icon)
            .setKey(AgentShortcutRecord.idFor(accountId, agentId))
            .setImportant(true)
            .build()
        val shortLabel = label.trim().take(MAX_SHORT_LABEL_LEN).ifBlank { label }
        return ShortcutInfoCompat.Builder(context, AgentShortcutRecord.idFor(accountId, agentId))
            .setShortLabel(shortLabel)
            .setLongLabel(label)
            .setRank(rank)
            .setIcon(icon)
            .setLongLived(true)
            .setCategories(setOf(SHARE_TO_AGENT_CATEGORY))
            .setPerson(person)
            .setIntent(agentShortcutIntent(context, agentId, accountId))
            .build()
    }

    private fun buildModelShortcut(
        context: Context,
        accountId: String,
        ref: ModelRef,
        rank: Int,
    ): ShortcutInfoCompat {
        val specParam = ref.spec?.let { "&spec=${Uri.encode(it)}" }.orEmpty()
        val accountParam = "&account=${Uri.encode(accountId)}"
        val uri = Uri.parse(
            "librechat://model?endpoint=${Uri.encode(ref.endpoint)}&model=${Uri.encode(ref.model)}$specParam$accountParam",
        )
        val intent = Intent(Intent.ACTION_VIEW, uri, context, MainActivity::class.java)
        val label = ref.label ?: ref.spec ?: ref.model
        return ShortcutInfoCompat.Builder(context, shortcutId(ref))
            .setShortLabel(label)
            .setLongLabel(label)
            .setRank(rank)
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
    }

    private fun purgeStaleCachedAgentShortcuts(context: Context, keepIds: Set<String>) {
        val pinnedIds = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
            .mapTo(HashSet()) { it.id }
        val staleIds = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_CACHED)
            .map { it.id }
            .filter { id -> id.startsWith(AgentShortcutRecord.PREFIX) && id !in keepIds && id !in pinnedIds }
        if (staleIds.isNotEmpty()) {
            ShortcutManagerCompat.removeLongLivedShortcuts(context, staleIds)
        }
    }

    // Stable per-model id so the same model keeps its shortcut identity across republishes.
    private fun shortcutId(ref: ModelRef) = "model:${ref.endpoint}:${ref.model}" + ref.spec?.let { ":spec:$it" }.orEmpty()

    private const val MAX_SHORTCUTS = 4
    private const val MAX_SHARE_TARGETS = 4
    private const val MAX_SHORT_LABEL_LEN = 10
}
