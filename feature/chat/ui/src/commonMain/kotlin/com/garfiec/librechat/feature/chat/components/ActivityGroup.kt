package com.garfiec.librechat.feature.chat.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.background.BackgroundTaskOutcome
import com.garfiec.librechat.core.model.background.BackgroundTaskOutput
import com.garfiec.librechat.core.model.background.CHECK_BACKGROUND_TASK_TOOL
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.content.displayed
import com.garfiec.librechat.core.model.exhibits.ArtifactToolResults
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.files_searched
import com.garfiec.librechat.feature.chat.resources.searched_web_and_files
import com.garfiec.librechat.feature.chat.resources.web_searched
import com.garfiec.librechat.feature.chat.util.ContentGroup
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A reasoning + tool-call block under one collapsible header.
 *
 * The header is the model's own one-line summary of the batch when the server generated one, and
 * otherwise what the calls did ([activityHeadline]).
 *
 * Its steps are [ActivityRow]s on a rail under the header, plus the cards that wait on the user
 * or hold a conversation of their own.
 */
@Composable
internal fun ActivityGroup(
    group: ContentGroup.Activity,
    /** How the calls ended: [activityGroupOutcome], joined with attachments at the render site. */
    outcome: ActivityOutcome,
    stateKey: String,
    modifier: Modifier = Modifier,
    // Pops the block open when the in-conversation search focuses a match inside it; without this
    // a collapsed group swallows a match the user just navigated to.
    autoExpand: Boolean = false,
    autoExpandKey: Any? = null,
    /**
     * The files this block's tool calls produced, including those of the calls they ran nested
     * inside a subagent.
     *
     * **Load-bearing: rendered as a SIBLING AFTER the collapsible, never inside it.** The block
     * folds away the *process*; a generated image is the *result*, and moving this inside folds
     * the result away with it. Upstream pins the same structure in `ToolCallGroup.tsx`
     * (`__tests__/ToolCallGroup.test.tsx`).
     *
     * Unindented on purpose: the body carries the group's indent, the hoisted output reads at the
     * message's own level. The slot supplies its own top padding so an empty one costs nothing.
     */
    hoistedAttachments: @Composable () -> Unit = {},
    /** A group of searches only reads as one, with the sites it read, unless the server labelled it. */
    searchHeader: SearchGroupHeader? = null,
    /** The group of the reply still being written: its open state is handed to the saved one. */
    live: Boolean = false,
    /** What a [live] reply is doing right now, with a spinner; null once nothing is running. */
    liveLabel: String? = null,
    initiallyExpanded: Boolean = false,
    body: @Composable () -> Unit,
) {
    val holdsOpenThought =
        LocalThinkingOpenByDefault.current && group.entries.any { it.part.type == ContentType.THINK }
    var isExpanded by rememberCarriedExpansion(
        kind = "activity",
        id = stateKey,
        live = live,
        initial = initiallyExpanded || holdsOpenThought || LocalActionsOpenByDefault.current,
        carryId = LIVE_REPLY,
    )
    LaunchedEffect(autoExpand, autoExpandKey) {
        if (autoExpand) isExpanded = true
    }

    val headerLabel = liveLabel ?: group.labelText.ifEmpty { activityHeadline(group, outcome, searchHeader) }
    // A state description, not a content description: `clickable` makes this Row a merging
    // semantics node, so a contentDescription on top of the merged label announces the label and
    // then the label again.
    val expansionState =
        stringResource(if (isExpanded) Res.string.state_expanded else Res.string.state_collapsed)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .heightIn(min = 48.dp)
                .clickable { isExpanded = !isExpanded }
                .padding(vertical = 4.dp)
                .semantics {
                    role = Role.Button
                    stateDescription = expansionState
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val hosts = searchHeader?.hosts.orEmpty().takeIf { LocalSiteIcons.current.state.showIcons }.orEmpty()
            if (liveLabel != null) {
                AdaptiveCircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else if (outcome.showsPartialMarker) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.tertiary,
                )
            } else if (hosts.isNotEmpty()) {
                SourceFaviconStack(hosts)
            } else {
                Icon(
                    when (searchHeader?.kind) {
                        SearchGroupKind.WEB -> Icons.Default.Language
                        SearchGroupKind.FILES -> Icons.Default.Description
                        SearchGroupKind.WEB_AND_FILES -> Icons.Default.Search
                        null -> Icons.Default.Build
                    },
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            val labelColor = if (outcome.headerFailed && liveLabel == null) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            if (group.labelText.isEmpty()) {
                // The app's own headline is chrome, kept out of "Select all". The Box
                // carries the weight that the DisableSelection lambda cannot (it is not RowScope).
                Box(modifier = Modifier.weight(1f)) {
                    DisableSelection { ActivityHeaderLabel(headerLabel, labelColor) }
                }
            } else {
                // The server's own label is message text — SearchMatchEnumeration counts it, so a
                // phrase found by search has to be copyable too.
                ActivityHeaderLabel(headerLabel, labelColor, Modifier.weight(1f))
            }
            activityOutcomeDetail(outcome)?.let { detail ->
                Spacer(modifier = Modifier.width(8.dp))
                DisableSelection {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (outcome.failed > 0) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
            }
            Icon(
                if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // AnimatedVisibility, not animateContentSize: the latter animates on every token while a
        // child grows and re-runs from zero height each time the item re-enters the viewport.
        AnimatedVisibility(visible = isExpanded, enter = expandVertically(), exit = shrinkVertically()) {
            val rail = MaterialTheme.colorScheme.outlineVariant
            Column(
                modifier = Modifier
                    // Under the header icon's centre, so the steps read as hanging from it.
                    .padding(start = 8.dp, bottom = 8.dp)
                    .drawBehind { drawRect(rail, size = Size(1.dp.toPx(), size.height)) }
                    .padding(start = 12.dp),
            ) {
                body()
            }
        }

        // Outside the AnimatedVisibility — see the parameter's KDoc.
        hoistedAttachments()
    }
}

/**
 * What a group's calls made: files, image and shopping results, artifacts to open and MCP Apps.
 * Drawn beside the fold and never inside it, and outside the text selection, so file names don't
 * land in "Select all".
 */
@Composable
internal fun ActivityGroupOutput(
    parts: List<MessageContentPart>,
    toolCallIds: List<String>,
    attachments: List<Attachment>,
    baseUrl: String,
    stateKey: String,
    live: Boolean = false,
) {
    val buckets = remember(attachments, toolCallIds) { collectGroupAttachments(attachments, toolCallIds) }
    // The searches' image, shopping and place results, which their rows leave out inside a group.
    val verticals = remember(attachments, toolCallIds) {
        val ids = toolCallIds.toSet()
        collectAttachmentSearchVerticals(attachments.filter { it.toolCallId in ids })
    }
    DisableSelection {
        Column {
            ToolAttachmentBuckets(buckets = buckets, baseUrl = baseUrl, modifier = Modifier.padding(top = 4.dp), live = live)
            SearchVerticalsSection(verticals = verticals, stateKey = stateKey, modifier = Modifier.padding(top = 8.dp))
            GroupedArtifactCards(parts = parts, modifier = Modifier.padding(top = 4.dp))
            LocalChatContentRenderers.current.mcpAppRows?.invoke(attachments, toolCallIds, Modifier.padding(top = 8.dp))
        }
    }
}

/**
 * What a group's header says about how its calls ended (upstream `outcome.ts` `summarizeSpan` +
 * `ToolCallGroup.tsx`, #16949).
 *
 * The header reads as failed only when every call failed ([isSpanFailed]) or the batch label
 * reported `failed`. Mixed outcomes keep the ordinary header and show the count instead
 * ("1/3 failed"); a `partial` label is mixed by definition. [showsPartialMarker] is upstream's
 * `partialMarkerFallback`: a partial label the per-call verdicts cannot corroborate (none failed,
 * or all did) still shows a warning glyph.
 */
internal data class ActivityOutcome(
    val failed: Int,
    val cancelled: Int,
    val total: Int,
    val labelFailed: Boolean,
    val labelPartial: Boolean,
    /** Remote (A2A) steps that ended without a result. Neither failed nor known to have worked. */
    val unreported: Int = 0,
) {
    val headerFailed: Boolean get() = labelFailed || isSpanFailed(failed, total)
    val showsPartialMarker: Boolean
        get() = labelPartial && !labelFailed && (failed == 0 || failed >= total)
}

/** True when every call a summary stands for failed. Upstream `isSpanFailed`. */
internal fun isSpanFailed(failed: Int, total: Int): Boolean = failed > 0 && failed >= total

/**
 * A group's [ActivityOutcome], judging each call with [toolCallOutcome].
 *
 * Takes the attachments here, at the render site, rather than in [ContentGroup] (see
 * `groupedToolCallIds`).
 */
internal fun activityGroupOutcome(group: ContentGroup.Activity, attachments: List<Attachment>): ActivityOutcome {
    var failed = 0
    var cancelled = 0
    var unreported = 0
    var total = 0
    group.entries.forEach { entry ->
        val call = entry.part.toolCall ?: return@forEach
        total += 1
        if (isUnreportedStep(call.name, call.output, call.effectiveRunStepStatus)) unreported += 1
        when (toolCallOutcome(call, attachments)) {
            ToolCallVerdict.FAILED -> failed += 1
            ToolCallVerdict.CANCELLED -> cancelled += 1
            else -> Unit
        }
    }
    return ActivityOutcome(
        failed = failed,
        cancelled = cancelled,
        total = total,
        labelFailed = group.labelFailed,
        labelPartial = group.labelPartial,
        unreported = unreported,
    )
}

/**
 * One call's verdict as a summary must read it, so a header never disagrees with the card under
 * it (upstream `outcome.ts` `getToolMeta`): the run step's terminal status, a refused memory write
 * judged by the memory card's own rule, error-shaped output on any other tool, an attached-workspace
 * `bash_tool` whose trailer reports a non-zero exit, and a background-task poll whose task failed or
 * was stopped. With a terminal status, cancellation outranks a failure-shaped result; without one,
 * only output can say it failed (upstream `resolveOutcome`).
 *
 * Not counted, unlike web: a backgrounded call whose `background_task_status` attachment reports
 * an error (that attachment is not parsed here).
 */
internal fun toolCallOutcome(call: AgentToolCall, attachments: List<Attachment>): ToolCallVerdict {
    val name = call.name ?: call.function?.name
    val output = call.output ?: call.function?.output
    val failedOutput = if (isMemoryToolCall(name)) {
        // The dispatcher's own name and output reads, so the header and the card judge one call.
        isFailedMemoryToolCall(toolName = name, output = output, attachments = attachments, toolCallId = call.id)
    } else {
        isToolErrorOutput(output) ||
            ArtifactToolResults.isRefusal(name, output) ||
            (
                name == ToolConstants.BASH_TOOL &&
                    call.executor == AgentToolCall.EXECUTOR_ATTACHED_WORKSPACE &&
                    attachedCommandFailed(output) == true
                )
    }
    val polled = if (name == CHECK_BACKGROUND_TASK_TOOL) {
        BackgroundTaskOutput.outcome(BackgroundTaskOutput.parse(output))
    } else {
        null
    }
    // Cancelled by the user's own interrupt: counted as cancelled, never failed.
    if (isInterruptedToolOutput(output)) return ToolCallVerdict.CANCELLED
    val hasError = failedOutput || polled == BackgroundTaskOutcome.FAILED
    val status = if (polled == BackgroundTaskOutcome.CANCELLED) RunStepStatus.CANCELLED else call.effectiveRunStepStatus
    return when (status) {
        null -> if (hasError) ToolCallVerdict.FAILED else ToolCallVerdict.COMPLETED
        RunStepStatus.CANCELLED -> ToolCallVerdict.CANCELLED
        RunStepStatus.FAILED -> ToolCallVerdict.FAILED
        RunStepStatus.COMPLETED -> if (hasError) ToolCallVerdict.FAILED else ToolCallVerdict.COMPLETED
    }
}

/**
 * The header's count line: "1/3 failed" and "2 cancelled" (upstream `com_ui_n_of_n_actions_failed`,
 * `com_ui_n_actions_cancelled`), or null when every call finished cleanly. A fully failed group still
 * shows its count beside the red header, as upstream's failure pill does. "2 without a result" shows
 * only beside other calls: a lone step's own card says it.
 */
@Composable
private fun activityOutcomeDetail(outcome: ActivityOutcome): String? {
    val parts = buildList {
        if (outcome.failed > 0) {
            add(stringResource(Res.string.activity_n_of_n_failed, outcome.failed, outcome.total))
        }
        if (outcome.cancelled > 0) {
            add(pluralStringResource(Res.plurals.activity_n_cancelled, outcome.cancelled, outcome.cancelled))
        }
        if (outcome.unreported > 0 && outcome.total > 1) {
            add(pluralStringResource(Res.plurals.activity_n_unreported, outcome.unreported, outcome.unreported))
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/** A distinct thing a group's calls did, and how many of them did it. */
internal data class ActivityDeed(
    /** The translated label, or null for a tool the app has no name for. */
    val label: StringResource?,
    /** The tool's own name, shown when [label] is null. */
    val toolName: String,
    val count: Int = 1,
)

/** What [group]'s calls did, in the order each first happened. */
internal fun activityDeeds(group: ContentGroup.Activity): List<ActivityDeed> =
    group.entries.mapNotNull { it.part.toolCall?.displayed() }
        .map { call -> activityDeed((call.name ?: call.function?.name).orEmpty()) }
        .groupBy { it }
        .map { (deed, same) -> deed.copy(count = same.size) }

private fun activityDeed(name: String): ActivityDeed {
    val lower = name.lowercase()
    val parsed = parseToolName(name)
    val label = when {
        isMemoryToolCall(name) -> Res.string.memory_updated_items
        lower == ToolConstants.SUBAGENT -> Res.string.background_tasks_subagent
        parsed.source != null -> null
        isCodeExecutionToolCall(lower) -> Res.string.activity_ran_code
        isWebSearchToolCall(lower) -> Res.string.web_searched
        isFileSearchToolCall(lower) -> Res.string.files_searched
        isImageGenToolCall(lower) -> Res.string.image_generated
        else -> parsed.friendlyName
    }
    return ActivityDeed(label, if (label == null) parsed.toolName else "")
}

/**
 * The header of a group the server wrote no summary for: a lone call's own intent, else what the
 * calls did ("Searched the web · Ran code ×2"). Past [MAX_HEADLINE_DEEDS] kinds, when a remote
 * step never said how it ended (so nothing may claim it ran), or when a call has no name, only the
 * number of actions.
 */
@Composable
private fun activityHeadline(
    group: ContentGroup.Activity,
    outcome: ActivityOutcome,
    searchHeader: SearchGroupHeader?,
): String {
    when (searchHeader?.kind) {
        SearchGroupKind.WEB -> return stringResource(Res.string.web_searched)
        SearchGroupKind.FILES -> return stringResource(Res.string.files_searched)
        SearchGroupKind.WEB_AND_FILES -> return stringResource(Res.string.searched_web_and_files)
        null -> Unit
    }
    val intent = remember(group) { group.loneCallIntent() }
    if (intent != null) return intent
    val deeds = remember(group) { activityDeeds(group) }
    if (outcome.unreported > 0 || deeds.size > MAX_HEADLINE_DEEDS || deeds.any { it.label == null && it.toolName.isBlank() }) {
        return pluralStringResource(Res.plurals.activity_n_actions, group.toolCount, group.toolCount)
    }
    return deeds.map { deed ->
        val label = deed.label?.let { stringResource(it) } ?: deed.toolName
        if (deed.count > 1) "$label ×${deed.count}" else label
    }.joinToString(" · ")
}

private fun ContentGroup.Activity.loneCallIntent(): String? {
    val call = entries.mapNotNull { it.part.toolCall }.singleOrNull()?.displayed() ?: return null
    return parseToolIntent(call.args) ?: parseToolIntent(call.function?.arguments)
}

private const val MAX_HEADLINE_DEEDS = 3

@Composable
private fun ActivityHeaderLabel(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = modifier,
    )
}

/**
 * A label whose own block was filtered out of the render. Upstream keeps it as a bare line rather
 * than dropping it — it is still the only description of what happened at that point.
 *
 * Selectable: this is the server's text, and search already treats it as message content.
 */
@Composable
fun OrphanActivityLabel(text: String, modifier: Modifier = Modifier) {
    if (text.isBlank()) return
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(vertical = 4.dp),
    )
}
