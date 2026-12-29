package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.content.displayed
import com.garfiec.librechat.core.model.exhibits.ArtifactCallOutcome
import com.garfiec.librechat.core.model.exhibits.ArtifactToolResults
import com.garfiec.librechat.core.model.exhibits.ArtifactTools
import com.garfiec.librechat.core.model.exhibits.liveToolLabel
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_tool_cancelled
import com.garfiec.librechat.feature.chat.resources.cd_tool_failed
import com.garfiec.librechat.feature.chat.resources.exhibit_created
import com.garfiec.librechat.feature.chat.resources.exhibit_creating
import com.garfiec.librechat.feature.chat.resources.exhibit_locked
import com.garfiec.librechat.feature.chat.resources.exhibit_open
import com.garfiec.librechat.feature.chat.resources.exhibit_problems
import com.garfiec.librechat.feature.chat.resources.exhibit_read
import com.garfiec.librechat.feature.chat.resources.exhibit_reads
import com.garfiec.librechat.feature.chat.resources.exhibit_refused
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_build
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_builder
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_conflict
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_edits
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_embeds
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_embeds_off
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_forbidden
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_gone
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_live
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_live_off
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_size
import com.garfiec.librechat.feature.chat.resources.exhibit_refused_syntax
import com.garfiec.librechat.feature.chat.resources.exhibit_tap_to_open
import com.garfiec.librechat.feature.chat.resources.exhibit_untitled
import com.garfiec.librechat.feature.chat.resources.exhibit_updated
import com.garfiec.librechat.feature.chat.resources.exhibit_updating
import com.garfiec.librechat.feature.chat.resources.exhibit_version
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Opens a library artifact at a version; null where the host has no artifact viewer. In someone's
 * shared chat it opens the read-only viewer, which reads through the share.
 */
val LocalOpenLibraryArtifact = staticCompositionLocalOf<((artifactId: String, version: Int) -> Unit)?> { null }

/** The artifact's title in a writer's arguments, readable while its files still arrive. */
internal fun parseArtifactTitle(raw: JsonElement?): String? = when (raw) {
    is JsonObject -> raw.stringField(ARTIFACT_TITLE_KEY)?.trim()?.takeIf { it.isNotEmpty() }
    is JsonPrimitive -> if (raw.isString) parseArtifactTitle(raw.content) else null
    else -> null
}

internal fun parseArtifactTitle(raw: String?): String? =
    parseJsonField(raw, ARTIFACT_TITLE_KEY).trim().takeIf { it.isNotEmpty() }

private const val ARTIFACT_TITLE_KEY = "title"

/** Upstream `REFUSALS` in `ArtifactCall.tsx`, plus the live and embeds codes it leaves generic: why a writer saved nothing. */
private val REFUSALS: Map<String, StringResource> = mapOf(
    "not_found" to Res.string.exhibit_refused_gone,
    "content_too_large" to Res.string.exhibit_refused_size,
    "edits_failed" to Res.string.exhibit_refused_edits,
    "syntax_error" to Res.string.exhibit_refused_syntax,
    "build_failed" to Res.string.exhibit_refused_build,
    "build_unavailable" to Res.string.exhibit_refused_builder,
    "version_conflict" to Res.string.exhibit_refused_conflict,
    "forbidden" to Res.string.exhibit_refused_forbidden,
    "invalid_live" to Res.string.exhibit_refused_live,
    "live_disabled" to Res.string.exhibit_refused_live_off,
    "invalid_embeds" to Res.string.exhibit_refused_embeds,
    "embeds_disabled" to Res.string.exhibit_refused_embeds_off,
)

/**
 * How a create, update or read stands, for its row and for the header of the group it is in. A result
 * outranks every status. In a shared chat the step's own [closedStatus] outranks the word in [outcome],
 * which the server derives from the output alone. [settled] is false only while the call may still
 * answer: without a [closedStatus], a settled call that left no output was stopped.
 */
internal fun artifactCallVerdict(
    outcome: ArtifactCallOutcome?,
    output: String?,
    closedStatus: RunStepStatus?,
    settled: Boolean,
): ToolCallVerdict = when (outcome) {
    is ArtifactCallOutcome.Done -> ToolCallVerdict.COMPLETED
    is ArtifactCallOutcome.Refused, ArtifactCallOutcome.Unknown -> ToolCallVerdict.FAILED
    is ArtifactCallOutcome.Locked -> when {
        outcome.result != null -> ToolCallVerdict.COMPLETED
        closedStatus == RunStepStatus.CANCELLED -> ToolCallVerdict.CANCELLED
        closedStatus == RunStepStatus.FAILED -> ToolCallVerdict.FAILED
        outcome.ended == null -> ToolCallVerdict.COMPLETED
        outcome.ended == "stopped" -> ToolCallVerdict.CANCELLED
        else -> ToolCallVerdict.FAILED
    }
    null -> when {
        isInterruptedToolOutput(output) -> ToolCallVerdict.CANCELLED
        closedStatus != RunStepStatus.CANCELLED && (isToolErrorOutput(output) || ArtifactToolResults.isError(output)) ->
            ToolCallVerdict.FAILED
        closedStatus == null && settled && output.isNullOrEmpty() -> ToolCallVerdict.CANCELLED
        else -> toolCallVerdict(closedStatus, isComplete = settled)
    }
}

/** What an activity group's calls left of one artifact, by the call that shows its newest version. */
internal data class GroupedArtifact(val toolName: String, val outcome: ArtifactCallOutcome)

/**
 * The artifacts that the calls of an activity group published, read, or name without the right to
 * open them, each once (upstream `openableArtifacts` / `lockedArtifacts`). A version written in the
 * reply is not taken over by a later read of it. Locked ones have no id, so title and kind stand for it.
 */
internal fun groupedArtifacts(parts: List<MessageContentPart>): List<GroupedArtifact> {
    val found = LinkedHashMap<String, Pair<Int, GroupedArtifact>>()
    parts.forEach { part ->
        val call = part.toolCall?.displayed() ?: return@forEach
        val name = (call.name ?: call.function?.name)?.takeIf { it in ArtifactTools.rows } ?: return@forEach
        val outcome = ArtifactToolResults.outcome(name, call.output ?: call.function?.output) ?: return@forEach
        val result = when (outcome) {
            is ArtifactCallOutcome.Done -> outcome.result
            is ArtifactCallOutcome.Locked -> outcome.result
            else -> null
        } ?: return@forEach
        val key = result.artifactId ?: "${result.kind} ${result.title}"
        val before = found[key]?.first
        val isRead = name == ArtifactTools.READ && result.artifactId != null
        if (before == null || result.version > before || (!isRead && result.version == before)) {
            found[key] = result.version to GroupedArtifact(name, outcome)
        }
    }
    return found.values.map { it.second }
}

/** The cards of [groupedArtifacts], drawn beside the group so that folding it leaves them in view. */
@Composable
internal fun GroupedArtifactCards(parts: List<MessageContentPart>, modifier: Modifier = Modifier) {
    val artifacts = remember(parts) { groupedArtifacts(parts) }
    if (artifacts.isEmpty()) return
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        artifacts.forEach { LibraryArtifactCallCard(toolName = it.toolName, outcome = it.outcome, title = null) }
    }
}

/**
 * A create, update or read of a library artifact (upstream `ArtifactCall` / `ArtifactLink` /
 * `LockedArtifact`): what was done to which artifact, its version, and Open while [outcome]
 * names one this chat may open. A refusal reads "not saved" with its reason. A page that reads live
 * data names its tools. In a shared chat the card is the artifact itself, by its title: it opens
 * read-only, or reads "Not shared with this chat".
 *
 * [verdict] is [artifactCallVerdict]'s: "Creating" is for a running call, and one that ended without
 * a result or a reason reads "Stopped" or "Failed" under the artifact's name.
 *
 * [title] is the artifact's title from the call's arguments, for a call that has not answered.
 * [opens] is false for a direct call of an activity group, which has the card that opens beside it:
 * the call is then one more [ActivityRow].
 */
@Composable
fun LibraryArtifactCallCard(
    toolName: String,
    outcome: ArtifactCallOutcome?,
    title: String?,
    modifier: Modifier = Modifier,
    verdict: ToolCallVerdict = ToolCallVerdict.COMPLETED,
    opens: Boolean = true,
) {
    val done = (outcome as? ArtifactCallOutcome.Done)?.result
    val locked = outcome as? ArtifactCallOutcome.Locked
    val running = verdict == ToolCallVerdict.RUNNING
    val failed = verdict == ToolCallVerdict.FAILED
    val ended = failed || verdict == ToolCallVerdict.CANCELLED
    val knownName = done?.title?.ifEmpty { null } ?: locked?.result?.title ?: title
    val name = knownName ?: stringResource(Res.string.exhibit_untitled)
    val shared = (outcome as? ArtifactCallOutcome.Done)?.shared == true
    val headline = when {
        shared || locked?.result != null -> name
        done != null && toolName == ArtifactTools.CREATE -> stringResource(Res.string.exhibit_created, name)
        done != null && toolName == ArtifactTools.UPDATE -> stringResource(Res.string.exhibit_updated, name)
        running && toolName == ArtifactTools.CREATE -> stringResource(Res.string.exhibit_creating, name)
        running && toolName == ArtifactTools.UPDATE -> stringResource(Res.string.exhibit_updating, name)
        toolName == ArtifactTools.READ && !ended -> stringResource(Res.string.exhibit_read, name)
        else -> knownName ?: toolDisplayName(toolName)
    }
    val open = LocalOpenLibraryArtifact.current
    val artifactId = done?.artifactId
    val onOpen = if (opens && open != null && artifactId != null) ({ open(artifactId, done.version) }) else null
    val version = done?.version ?: locked?.result?.version
    val detail = when {
        outcome is ArtifactCallOutcome.Refused -> stringResource(REFUSALS[outcome.code] ?: Res.string.exhibit_refused)
        outcome == ArtifactCallOutcome.Unknown -> stringResource(Res.string.exhibit_refused)
        failed -> stringResource(Res.string.cd_tool_failed)
        ended -> stringResource(Res.string.cd_tool_cancelled)
        locked != null -> stringResource(Res.string.exhibit_locked)
        else -> listOfNotNull(
            version?.let { stringResource(Res.string.exhibit_version, it) },
            done?.problems?.takeIf { it > 0 }?.let { pluralStringResource(Res.plurals.exhibit_problems, it, it) },
            if (shared && onOpen != null) stringResource(Res.string.exhibit_tap_to_open) else null,
        ).joinToString(" · ").ifEmpty { null }
    }
    val reads = remember(done?.live) {
        done?.live?.takeIf { it.isNotEmpty() }?.joinToString { liveToolLabel(server = it.server, tool = it.tool) }
    }

    if (!opens) {
        ActivityRow(
            icon = if (locked != null && !ended) Icons.Default.Lock else Icons.Outlined.Widgets,
            label = headline,
            modifier = modifier,
            verdict = verdict,
            detail = listOfNotNull(detail, reads?.let { stringResource(Res.string.exhibit_reads, it) })
                .joinToString(" · "),
            describesVerdict = false,
        )
        return
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClick = onOpen) else Modifier)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = when {
                    failed -> Icons.Default.ErrorOutline
                    locked != null && !ended -> Icons.Default.Lock
                    else -> Icons.Outlined.Widgets
                },
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                detail?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (reads != null) {
                    Text(
                        text = stringResource(Res.string.exhibit_reads, reads),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (onOpen != null) {
                val openLabel = stringResource(Res.string.exhibit_open)
                Box(
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .size(40.dp)
                        .semantics { contentDescription = openLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (shared) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
