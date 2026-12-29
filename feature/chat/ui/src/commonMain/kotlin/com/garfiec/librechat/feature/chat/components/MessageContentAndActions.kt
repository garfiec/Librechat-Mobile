package com.garfiec.librechat.feature.chat.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.FeedbackRating
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.MinimalFeedback
import com.garfiec.librechat.core.model.media.IconSource
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.theme.isSurfaceDark
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.util.ContentGroup
import com.garfiec.librechat.feature.chat.util.IndexedContentPart
import com.garfiec.librechat.feature.chat.util.SegmentAuthor
import com.garfiec.librechat.feature.chat.util.activityLabelText
import com.garfiec.librechat.feature.chat.util.findLateBatchLabelsConsumedByPhase
import com.garfiec.librechat.feature.chat.util.groupContentParts
import com.garfiec.librechat.feature.chat.util.groupedToolCallIds
import com.garfiec.librechat.feature.chat.util.hasParallelGroupIds
import com.garfiec.librechat.feature.chat.util.steerText
import com.garfiec.librechat.feature.chat.util.withPreviews
import com.garfiec.librechat.feature.chat.util.withSubagentFilesAdopted
import org.jetbrains.compose.resources.stringResource

/** Material 3's disabled content alpha. */
private const val DISABLED_ALPHA = 0.38f

/**
 * False while a reply is streaming, provided by `MessageList`.
 *
 * `ChatViewModel.submitFeedback` refuses mid-stream because its Room write would un-truncate the
 * streaming anchor — but that guard is the last step of a flow that starts several taps earlier.
 * Left live, the thumbs open a sheet, take a reason and up to 1024 characters of comment, and then
 * drop all of it at the sink with nothing shown. The affordance has to know, so the flow is never
 * entered. Disabled rather than hidden: removing the buttons reflows the action row mid-stream.
 */
internal val LocalFeedbackEnabled = compositionLocalOf { true }

/**
 * Delete for the thread's messages (v0.9.0-rc1), provided by `MessageList` only where it is
 * offered; null in comparison panes, shared links and chats that can't delete. A local rather than
 * a bubble parameter because both platforms' bubbles reach the action row through
 * [MessageContentAndActions].
 */
internal val LocalMessageDelete = compositionLocalOf<MessageDeleteHost?> { null }

/** [onDelete] takes a message id; [undeletable] are ids the server would refuse (a saved summary covers them). */
@Immutable
class MessageDeleteHost(val onDelete: (messageId: String) -> Unit, val undeletable: Set<String>)

/**
 * The More menu's history entries, provided by `MessageList` like [LocalMessageDelete]: "Insert
 * below" (Playground) where [onInsertBelow] is set, except under [insertBlocked] (a saved summary
 * covers them), and "Turn usage" on the replies in [usageReplies].
 */
internal val LocalMessageHistory = compositionLocalOf<MessageHistoryHost?> { null }

@Immutable
class MessageHistoryHost(
    val onInsertBelow: ((messageId: String) -> Unit)?,
    val insertBlocked: Set<String> = emptySet(),
    val onTurnUsage: ((messageId: String) -> Unit)? = null,
    val usageReplies: Set<String> = emptySet(),
)

/**
 * Shared action buttons row for message bubbles (copy, edit, regenerate, feedback, read aloud, fork).
 * Used by both Android and iOS MessageBubble implementations.
 *
 * Takes the width it is given: the actions that don't fit move, from the end, into a "More" menu, so
 * a narrow thread keeps every action reachable instead of pushing the last ones off the row.
 */
@Composable
internal fun ActionButtons(
    isUser: Boolean,
    onFeedback: ((MinimalFeedback?) -> Unit)?,
    currentFeedback: FeedbackRating?,
    onPickFeedbackTag: (FeedbackRating) -> Unit,
    onCopy: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    onRegenerate: (() -> Unit)?,
    onReadAloud: (() -> Unit)?,
    isReading: Boolean,
    onFork: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onDelete: (() -> Unit)? = null,
    onInsertBelow: (() -> Unit)? = null,
    onTurnUsage: (() -> Unit)? = null,
) {
    val idleTint = MaterialTheme.colorScheme.onSurfaceVariant
    val actions = buildList {
        // Feedback buttons (AI messages only). Tapping the filled thumb clears; either unfilled
        // thumb opens the tag picker, because the route rejects a rating with no tag.
        if (!isUser && onFeedback != null) {
            val isUp = currentFeedback == FeedbackRating.THUMBS_UP
            val isDown = currentFeedback == FeedbackRating.THUMBS_DOWN
            val feedbackEnabled = LocalFeedbackEnabled.current
            // The tint is set explicitly, so IconButton's own disabled content colour never
            // applies — without this the button greys out its ripple but not its icon.
            val disabledTint = idleTint.copy(alpha = DISABLED_ALPHA)
            // "Thumbs up, disabled" says nothing about why; a disabled control with no reason is
            // the accessibility equivalent of a silent no-op.
            val unavailable = stringResource(Res.string.cd_feedback_unavailable)
            val thumbsUp = stringResource(Res.string.cd_thumbs_up)
            val thumbsDown = stringResource(Res.string.cd_thumbs_down)
            add(
                MessageAction(
                    icon = if (isUp) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                    label = if (feedbackEnabled) thumbsUp else "$thumbsUp, $unavailable",
                    tint = when {
                        !feedbackEnabled -> disabledTint
                        isUp -> MaterialTheme.colorScheme.primary
                        else -> idleTint
                    },
                    enabled = feedbackEnabled,
                    onClick = { if (isUp) onFeedback(null) else onPickFeedbackTag(FeedbackRating.THUMBS_UP) },
                    menuLabel = thumbsUp,
                ),
            )
            add(
                MessageAction(
                    icon = if (isDown) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                    label = if (feedbackEnabled) thumbsDown else "$thumbsDown, $unavailable",
                    tint = when {
                        !feedbackEnabled -> disabledTint
                        isDown -> MaterialTheme.colorScheme.error
                        else -> idleTint
                    },
                    enabled = feedbackEnabled,
                    onClick = { if (isDown) onFeedback(null) else onPickFeedbackTag(FeedbackRating.THUMBS_DOWN) },
                    menuLabel = thumbsDown,
                ),
            )
        }
        if (onCopy != null) {
            add(MessageAction(Icons.Default.ContentCopy, stringResource(Res.string.cd_copy_message), idleTint, onCopy))
        }
        if (onEdit != null) {
            add(MessageAction(Icons.Default.Edit, stringResource(Res.string.cd_edit_message), idleTint, onEdit))
        }
        if (!isUser && onRegenerate != null) {
            add(MessageAction(Icons.Default.Refresh, stringResource(Res.string.cd_regenerate_response), idleTint, onRegenerate))
        }
        if (onReadAloud != null) {
            add(
                MessageAction(
                    icon = if (isReading) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                    label = stringResource(if (isReading) Res.string.cd_stop_reading else Res.string.cd_read_aloud),
                    tint = if (isReading) MaterialTheme.colorScheme.primary else idleTint,
                    onClick = onReadAloud,
                ),
            )
        }
        if (onFork != null) {
            add(MessageAction(Icons.AutoMirrored.Filled.CallSplit, stringResource(Res.string.cd_fork_conversation), idleTint, onFork))
        }
    }
    // Destructive, so never a one-tap button in the row: always picked from the More menu.
    val menuOnly = buildList {
        if (onTurnUsage != null) {
            val label = stringResource(Res.string.action_turn_usage)
            add(MessageAction(Icons.Outlined.DataUsage, label, idleTint, onTurnUsage))
        }
        if (onInsertBelow != null) {
            val label = stringResource(Res.string.action_insert_below)
            add(MessageAction(Icons.AutoMirrored.Filled.PlaylistAdd, label, idleTint, onInsertBelow))
        }
        if (onDelete != null) {
            val label = stringResource(Res.string.cd_delete_message)
            add(MessageAction(Icons.Default.Delete, label, MaterialTheme.colorScheme.error, onDelete))
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val slots = if (constraints.hasBoundedWidth) (maxWidth / ACTION_BUTTON_SIZE).toInt() else actions.size
        val overflows = actions.size > slots || (menuOnly.isNotEmpty() && actions.size >= slots)
        // The More button takes a slot of its own.
        val shown = if (overflows) actions.take((slots - 1).coerceAtLeast(0)) else actions
        Row(verticalAlignment = Alignment.CenterVertically) {
            shown.forEach { action ->
                IconButton(
                    onClick = action.onClick,
                    enabled = action.enabled,
                    modifier = Modifier.size(ACTION_BUTTON_SIZE),
                ) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = action.label,
                        modifier = Modifier.size(18.dp),
                        tint = action.tint,
                    )
                }
            }
            if (overflows || menuOnly.isNotEmpty()) ActionOverflowMenu(actions.drop(shown.size) + menuOnly)
        }
    }
}

/**
 * One entry of a message's action row: an icon button, or an item of its "More" menu. [label] is
 * what TalkBack reads; [menuLabel] is the menu item's visible text, without any spoken-only reason.
 */
@Immutable
private class MessageAction(
    val icon: ImageVector,
    val label: String,
    val tint: Color,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    val menuLabel: String = label,
)

@Composable
private fun ActionOverflowMenu(actions: List<MessageAction>) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(ACTION_BUTTON_SIZE)) {
            Icon(
                imageVector = Icons.Default.MoreHoriz,
                contentDescription = stringResource(Res.string.cd_more_options),
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AdaptiveDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            actions.forEach { action ->
                DropdownMenuItem(
                    text = { Text(action.menuLabel) },
                    leadingIcon = { Icon(action.icon, contentDescription = null, tint = action.tint) },
                    enabled = action.enabled,
                    onClick = {
                        expanded = false
                        action.onClick()
                    },
                    // TalkBack still hears why a disabled item is unavailable.
                    modifier = Modifier.semantics { contentDescription = action.label },
                )
            }
        }
    }
}

private val ACTION_BUTTON_SIZE = 40.dp

/** [ThreadSelectionContainer] when [enabled]; the content alone otherwise. See the call site for why. */
@Composable
private fun SelectionScope(enabled: Boolean, content: @Composable () -> Unit) {
    if (enabled) ThreadSelectionContainer(content) else content()
}

/**
 * Shared message content rendering and action buttons, used by both layout styles on both platforms.
 * Renders: edit mode OR (files + content parts + markdown fallback) + action row with sibling nav.
 */
@Suppress("LongParameterList")
@Composable
internal fun MessageContentAndActions(
    message: Message,
    /** The reply's resolved avatar ([com.garfiec.librechat.feature.chat.util.MessageNode.avatar]), for its segment headers. */
    avatar: IconSource?,
    isUser: Boolean,
    /** Non-null only on the message being edited; see [MessageEditSession]. */
    editSession: MessageEditSession?,
    baseUrl: String,
    fontSizeMultiplier: Float,
    useKatex: Boolean,
    showImageDescriptions: Boolean,
    searchQuery: String?,
    isSearchMatch: Boolean,
    isCurrentSearchMatch: Boolean,
    searchFocusedOccurrence: Int,
    onFocusedOccurrencePosition: ((LayoutCoordinates, Rect) -> Unit)?,
    showActions: Boolean,
    siblingIndex: Int,
    siblingCount: Int,
    onSiblingNavigation: ((Int) -> Unit)?,
    onEdit: (() -> Unit)?,
    onRegenerate: (() -> Unit)?,
    onCopy: (() -> Unit)?,
    onFeedback: ((MinimalFeedback?) -> Unit)?,
    onReadAloud: (() -> Unit)?,
    onFork: (() -> Unit)?,
    isReading: Boolean,
    currentFeedback: FeedbackRating?,
    // Identity for a mid-run steer, which renders as the user's own turn inside the response.
    userName: String?,
    userAvatarUrl: String?,
    // Only the two-sided layout, where a user turn sits at the end. The thread layout lines every
    // turn up at the start, so pushing images to the end there would split them from their text.
    alignImagesEnd: Boolean,
    /** The reply leaves out its author row, and so the segment headers that restate it. */
    authorHidden: Boolean = false,
) {
    // The picker is hosted here — one site for both layouts on both platforms — rather than in
    // ActionButtons, whose action row auto-hides on a timer and would take an open sheet with it.
    // Saveable, like the tag and comment inside the sheet: a plain `remember` here destroys the
    // sheet on rotation, which takes the child's saved draft with it — the host has to survive
    // for the child's saved state to be reachable. Enum names, not entries: the default saver
    // only handles primitives.
    var pendingFeedbackRating by rememberSaveable(
        message.messageId,
        key = "feedback-rating:${message.messageId}",
    ) { mutableStateOf<String?>(null) }
    val ratingBeingTagged = pendingFeedbackRating?.let { name ->
        FeedbackRating.entries.firstOrNull { it.name == name }
    }
    if (ratingBeingTagged != null && onFeedback != null) {
        FeedbackTagSheet(
            rating = ratingBeingTagged,
            onSubmit = { tag, comment ->
                pendingFeedbackRating = null
                onFeedback(MinimalFeedback(rating = ratingBeingTagged, tag = tag, text = comment))
            },
            onDismiss = { pendingFeedbackRating = null },
        )
    }

    // A message edited part by part keeps its normal rendering and swaps a field in for each
    // editable part (see PartContent below), so its tool cards and images stay readable while the
    // user types. Only the flat-text shape replaces the whole body with one field.
    //
    // Read off the session rather than recomputed from the message: `editShapeOf(message)` here and
    // the delegate's own routing are two derivations of one fact, and a message that changed under
    // the open editor could make them disagree — the flat-text branch would then render an empty
    // field over live per-part drafts.
    val editingParts = editSession != null && editSession.partDrafts.isNotEmpty()
    if (editSession != null && !editingParts) {
        // Show the attached files above the edit field so it's clear they're
        // retained on a rerun (the resubmit carries message.files).
        val messageFiles = message.files
        if (!messageFiles.isNullOrEmpty()) {
            MessageFiles(
                files = messageFiles,
                baseUrl = baseUrl,
                alignImagesEnd = alignImagesEnd,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        InlineEditInput(session = editSession)
    } else {
        // Single Column root so this branch emits from one source (and the quote chips,
        // files, content, and office previews stack the same as before).
        //
        // Selection scope is per-message and content-only: every BasicText-backed descendant
        // (prose, code, table cells, think bodies) shares one registrar, while chrome opts out
        // via DisableSelection so "Select all" copies message text, not UI labels. The action
        // row below and the editing branch above stay outside — a text field must never sit
        // inside a SelectionContainer.
        // The persisted attachments with any preview the client has since resolved applied, so a
        // file that was still rendering when the reply was saved shows its result. Every read
        // below goes through this, never `message.attachments`.
        val previewOverrides = LocalPreviewOverrides.current
        val effectiveAttachments = remember(message.attachments, previewOverrides) {
            message.attachments?.withPreviews(previewOverrides)
        }
        // Workspace changes render once, in their own section, so every other reader takes the
        // inline rest. Markdown images still resolve against all of them, as on web.
        val workspace = remember(effectiveAttachments) { partitionWorkspaceChanges(effectiveAttachments) }
        // A subagent child's file whose call no transcript names yet goes under the subagent card.
        val inlineAttachments = remember(workspace.inline, message.content) {
            workspace.inline.withSubagentFilesAdopted(message.content)
        }
        ProvideMarkdownMedia(effectiveAttachments, baseUrl, message.messageId) {
            // Unwrapped while the parts editor is open: it puts a text field in place of each
            // editable part, and a text field must never sit inside a SelectionContainer (the
            // registrar fights its own selection handling). The read-only parts lose selection for
            // the duration, which is the lesser cost — the flat-text editor avoids the question by
            // replacing this whole branch.
            SelectionScope(enabled = !editingParts) {
                Column {
                    // Verbatim excerpts the user referenced on this turn (v0.8.7), above the user's
                    // text.
                    // Selectable: a quote is conversation text the user pulled forward, not chrome.
                    val quotes = message.quotes
                    if (isUser && !quotes.isNullOrEmpty()) {
                        MessageQuotes(
                            quotes = quotes,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }

                    // The skills primed into this turn (always-applied, then picked), beside its
                    // quotes as on web. Chrome, so "Select all" leaves the names out.
                    val alwaysAppliedSkills = message.alwaysAppliedSkills.orEmpty()
                    val manualSkills = message.manualSkills.orEmpty()
                    if (isUser && (alwaysAppliedSkills.isNotEmpty() || manualSkills.isNotEmpty())) {
                        DisableSelection {
                            SkillPills(
                                alwaysApplied = alwaysAppliedSkills,
                                manual = manualSkills,
                                modifier = Modifier.padding(bottom = 6.dp),
                            )
                        }
                    }

                    // Render attached files above message text (matches web app behavior)
                    val messageFiles = message.files
                    if (!messageFiles.isNullOrEmpty()) {
                        DisableSelection {
                            MessageFiles(
                                files = messageFiles,
                                baseUrl = baseUrl,
                                alignImagesEnd = alignImagesEnd,
                                // Aligned across the whole bubble, not just the files block, or a line of
                                // text wider than the image holds it at the start.
                                modifier = Modifier
                                    .padding(bottom = 4.dp)
                                    .then(if (alignImagesEnd) Modifier.align(Alignment.End) else Modifier),
                            )
                        }
                    }

                    // A saved reply's fences can run (web `MarkdownComponents` `code`), keyed by the part's
                    // raw content index. Not a user turn, not while edited, not a Compare lane (its
                    // parts are filtered, so the index would not be the stored message's).
                    val parallel = remember(message.content) { hasParallelGroupIds(message.content.orEmpty()) }
                    val runsCode = !isUser && editSession == null && LocalCodeRunHost.current != null && !parallel
                    // Web wraps the message text, not its files or quotes, so those stay in view.
                    CollapsibleUserText(
                        enabled = isUser && LocalCollapseLongUserMessages.current && editSession == null,
                        stateKey = message.messageId,
                        fontSizeMultiplier = fontSizeMultiplier,
                        forceExpanded = isCurrentSearchMatch,
                    ) {
                        val contentParts = message.content
                        if (!contentParts.isNullOrEmpty()) {
                            // Occurrence indices are message-wide (SearchMatchEnumeration): rebase them
                            // per part so each part resolves the focused occurrence within itself. The focused
                            // message contains the query by definition, so the fast-path bail never triggers —
                            // compute each part's starting offset once (not on every recomposition, which would
                            // re-parse every part's markdown each animateScrollBy frame).
                            val partOffsets = remember(contentParts, searchQuery, isCurrentSearchMatch) {
                                val offsets = IntArray(contentParts.size)
                                if (isCurrentSearchMatch && !searchQuery.isNullOrBlank()) {
                                    // Lockstep with countMessageOccurrences: a late batch label a
                                    // finalized phase consumed is not drawn, so it contributes no offset.
                                    val consumed = findLateBatchLabelsConsumedByPhase(contentParts)
                                    var acc = 0
                                    contentParts.forEachIndexed { i, part ->
                                        offsets[i] = acc
                                        acc += countPartOccurrences(
                                            part,
                                            searchQuery,
                                            consumedLateBatchLabel = i in consumed,
                                        )
                                    }
                                }
                                offsets
                            }
                            // Segment + group the parts ONCE, not while emitting them: a group's header has to
                            // be written before its members, which a Column cannot express without knowing the
                            // group's extent up front. Pure, so the boundaries are unit-testable.
                            val segments = remember(contentParts) {
                                groupContentParts(
                                    contentParts,
                                    groupActivity = !hasParallelGroupIds(contentParts),
                                )
                            }

                            // A collapsed group would swallow the match the user just navigated to, so the
                            // one holding it opens. Resolved once per focus rather than per group per frame.
                            val focusedGroupKey = remember(
                                segments, partOffsets, searchQuery, searchFocusedOccurrence, isCurrentSearchMatch,
                            ) {
                                if (!isCurrentSearchMatch || searchQuery.isNullOrBlank() || searchFocusedOccurrence < 0) {
                                    null
                                } else {
                                    segments.asSequence()
                                        .flatMap { it.groups.asSequence() }
                                        .filterIsInstance<ContentGroup.Activity>()
                                        .firstOrNull { group ->
                                            group.entries.any { entry ->
                                                val start = partOffsets[entry.index]
                                                val count = countPartOccurrences(entry.part, searchQuery)
                                                searchFocusedOccurrence in start until (start + count)
                                            }
                                        }?.key
                                }
                            }

                            @Composable
                            fun PartContent(entry: IndexedContentPart, hideAttachments: Boolean = false) {
                                val part = entry.part
                                // An editable part under an open editor becomes a field in place. The
                                // drafts are keyed by this same raw content index, which is what the
                                // server's indexed write addresses.
                                val session = if (editingParts) editSession else null
                                val draft = session?.partDrafts?.get(entry.index)
                                if (session != null && draft != null) {
                                    MessageEditField(
                                        value = draft,
                                        onValueChange = { session.onPartTextChange(entry.index, it) },
                                        enabled = !session.saving,
                                        label = if (part.type == ContentType.THINK) {
                                            Res.string.edit_part_thoughts
                                        } else {
                                            Res.string.edit_part_response
                                        },
                                        modifier = Modifier.padding(vertical = 4.dp),
                                    )
                                    return
                                }
                                val focusedInPart =
                                    if (isCurrentSearchMatch) searchFocusedOccurrence - partOffsets[entry.index] else -1
                                when (part.type) {
                                    // Handled here rather than in the shared dispatcher because both need the
                                    // viewer's identity, which a single-part renderer has no business knowing.
                                    ContentType.STEER -> part.steerText()?.let { steered ->
                                        SteerContentPart(
                                            text = steered,
                                            userName = userName,
                                            userAvatarUrl = userAvatarUrl,
                                            fontSizeMultiplier = fontSizeMultiplier,
                                            useKatex = useKatex,
                                        )
                                    }
                                    ContentType.ACTIVITY_LABEL -> OrphanActivityLabel(part.activityLabelText())
                                    ContentType.TEXT -> ProvideCodeRunPart(
                                        part = CodeRunPart(message.messageId, entry.index).takeIf { runsCode },
                                    ) {
                                        ContentPartRenderer(
                                            part = part,
                                            baseUrl = baseUrl,
                                            fontSizeMultiplier = fontSizeMultiplier,
                                            useKatex = useKatex,
                                            attachments = inlineAttachments,
                                            showImageDescriptions = showImageDescriptions,
                                            searchQuery = if (isSearchMatch) searchQuery else null,
                                            searchFocusedOccurrence = focusedInPart,
                                            onFocusedOccurrencePosition = if (isCurrentSearchMatch) onFocusedOccurrencePosition else null,
                                            stateKey = "${message.messageId}:${entry.index}",
                                            hideAttachments = hideAttachments,
                                            modifier = Modifier.padding(vertical = 2.dp),
                                        )
                                    }
                                    else -> ContentPartRenderer(
                                        part = part,
                                        baseUrl = baseUrl,
                                        fontSizeMultiplier = fontSizeMultiplier,
                                        useKatex = useKatex,
                                        attachments = inlineAttachments,
                                        showImageDescriptions = showImageDescriptions,
                                        searchQuery = if (isSearchMatch) searchQuery else null,
                                        searchFocusedOccurrence = focusedInPart,
                                        onFocusedOccurrencePosition = if (isCurrentSearchMatch) onFocusedOccurrencePosition else null,
                                        stateKey = "${message.messageId}:${entry.index}",
                                        hideAttachments = hideAttachments,
                                        modifier = Modifier.padding(vertical = 2.dp),
                                    )
                                }
                            }

                            // A multi-agent reply gathers its sources in one panel ahead of the lanes, as
                            // upstream's ParallelContent does; each Compare pane has its own lane's.
                            if (hasParallelGroupIds(contentParts)) {
                                DisableSelection {
                                    SourcesPanel(
                                        attachments = inlineAttachments,
                                        stateKey = message.messageId,
                                        modifier = Modifier.padding(bottom = 8.dp),
                                    )
                                }
                            }
                            segments.forEach { segment ->
                                key(segment.key) {
                                    // A traversal group so the attribution header is read immediately before
                                    // its own content instead of segments interleaving. It is not implicit:
                                    // a plain Column does not set one.
                                    Column(modifier = Modifier.semantics { isTraversalGroup = true }) {
                                        segment.author?.takeUnless { authorHidden && it == SegmentAuthor.Message }?.let { author ->
                                            SegmentAuthorHeader(
                                                author = author,
                                                messageSender = message.sender,
                                                messageAvatar = avatar,
                                            )
                                        }
                                        segment.groups.forEach { group ->
                                            // Keyed, so per-part state (an expanded thinking block) follows its
                                            // part when grouping shifts it under a wrapper instead of staying
                                            // with whatever now occupies that position.
                                            key(group.key) {
                                                when (group) {
                                                    is ContentGroup.Single -> PartContent(group.entry)
                                                    is ContentGroup.Activity -> {
                                                        val hoisted = remember(inlineAttachments, group) {
                                                            collectGroupAttachments(
                                                                inlineAttachments,
                                                                group.groupedToolCallIds(),
                                                            )
                                                        }
                                                        val groupOutcome = remember(inlineAttachments, group) {
                                                            activityGroupOutcome(group, inlineAttachments)
                                                        }
                                                        // A field the user cannot reach is worse than
                                                        // no field: a reply whose only editable part is
                                                        // its reasoning would otherwise open the editor
                                                        // on a collapsed group and show just a footer.
                                                        val holdsEditedPart = editingParts &&
                                                            group.entries.any { it.index in editSession.partDrafts }
                                                        val searchHeader = remember(group, inlineAttachments) {
                                                            searchGroupHeader(group, inlineAttachments)
                                                        }
                                                        // The searches' image, shopping and place results,
                                                        // which their cards leave out inside a group.
                                                        val groupVerticals = remember(group, inlineAttachments) {
                                                            val ids = group.groupedToolCallIds().toSet()
                                                            collectAttachmentSearchVerticals(
                                                                inlineAttachments.filter { it.toolCallId in ids },
                                                            )
                                                        }
                                                        val groupParts = remember(group) {
                                                            group.entries.map { it.part }
                                                        }
                                                        ActivityGroup(
                                                            group = group,
                                                            outcome = groupOutcome,
                                                            stateKey = "${message.messageId}:${group.key}",
                                                            autoExpand = group.key == focusedGroupKey || holdsEditedPart,
                                                            autoExpandKey = LocalSearchFocusNonce.current,
                                                            hoistedAttachments = {
                                                                // Required: the inline path gets this from
                                                                // the dispatcher, the hoisted one sits
                                                                // outside it and would otherwise leak
                                                                // filenames into "Select all".
                                                                DisableSelection {
                                                                    ToolAttachmentBuckets(
                                                                        buckets = hoisted,
                                                                        baseUrl = baseUrl,
                                                                        modifier = Modifier.padding(top = 4.dp),
                                                                    )
                                                                    SearchVerticalsSection(
                                                                        verticals = groupVerticals,
                                                                        stateKey = "${message.messageId}:${group.key}",
                                                                        modifier = Modifier.padding(top = 8.dp),
                                                                    )
                                                                    GroupedArtifactCards(
                                                                        parts = groupParts,
                                                                        modifier = Modifier.padding(top = 4.dp),
                                                                    )
                                                                    // Never inside the fold: an App row stays
                                                                    // reachable with the group collapsed.
                                                                    LocalChatContentRenderers.current.mcpAppRows?.invoke(
                                                                        inlineAttachments,
                                                                        group.groupedToolCallIds(),
                                                                        Modifier.padding(top = 8.dp),
                                                                    )
                                                                }
                                                            },
                                                            searchHeader = searchHeader,
                                                        ) {
                                                            group.entries.forEach { entry ->
                                                                key(entry.index) {
                                                                    PartContent(entry, hideAttachments = true)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            if (isPersistedTurnError(message)) {
                                StreamErrorPart(raw = message.text, endpoint = message.endpoint, model = message.model)
                            } else if (isUser && !message.privacyRevision.isNullOrEmpty()) {
                                // A turn the server redacted: its author sees what they typed, with why.
                                PrivateTextBody(
                                    message = message,
                                    fontSizeMultiplier = fontSizeMultiplier,
                                    useKatex = useKatex,
                                    searchQuery = if (isSearchMatch) searchQuery else null,
                                    searchFocusedOccurrence = if (isCurrentSearchMatch) searchFocusedOccurrence else -1,
                                    onFocusedOccurrencePosition = if (isCurrentSearchMatch) onFocusedOccurrencePosition else null,
                                )
                            } else if (message.text.isNotBlank()) {
                                val query = if (isSearchMatch) searchQuery else null
                                val focused = if (isCurrentSearchMatch) searchFocusedOccurrence else -1
                                val onFocused = if (isCurrentSearchMatch) onFocusedOccurrencePosition else null
                                // Reasoning saved inside the text (`:::thinking`) renders as a reasoning
                                // block ahead of the reply, as on web; its matches are numbered first.
                                val runs = remember(message.text) { message.legacyTextRuns() }
                                val reasoningMatches = remember(runs, query) {
                                    if (query.isNullOrBlank()) 0 else countMarkdownOccurrences(runs.reasoning.orEmpty(), query)
                                }
                                runs.reasoning?.let { reasoning ->
                                    ThinkingContentPart(
                                        thinkingText = reasoning,
                                        modifier = Modifier.padding(bottom = 8.dp),
                                        fontSizeMultiplier = fontSizeMultiplier,
                                        useKatex = useKatex,
                                        searchQuery = query,
                                        searchFocusedOccurrence = if (focused < reasoningMatches) focused else -1,
                                        onFocusedOccurrencePosition = onFocused,
                                        stateKey = "${message.messageId}:legacy",
                                    )
                                }
                                val answerFocused = if (focused >= reasoningMatches) focused - reasoningMatches else -1
                                if (runs.answer.isBlank()) {
                                    // Reasoning only: nothing else to draw.
                                } else {
                                    // A reply with no parts: web sends no partIndex for its blocks.
                                    ProvideCodeRunPart(part = CodeRunPart(message.messageId, null).takeIf { runsCode }) {
                                        if (message.textFallbackSplitsArtifacts()) {
                                            TextContentPart(
                                                text = runs.answer,
                                                fontSizeMultiplier = fontSizeMultiplier,
                                                useKatex = useKatex,
                                                searchQuery = query,
                                                searchFocusedOccurrence = answerFocused,
                                                onFocusedOccurrencePosition = onFocused,
                                            )
                                        } else {
                                            MarkdownContent(
                                                text = runs.answer,
                                                fontSizeMultiplier = fontSizeMultiplier,
                                                useKatex = useKatex,
                                                searchQuery = query,
                                                searchFocusedOccurrence = answerFocused,
                                                onFocusedOccurrencePosition = onFocused,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Under the failure, when the files the branch carries may be its cause.
                    if (!isUser) {
                        DisableSelection { AttachmentRecoveryFor(message.messageId) }
                    }

                    DisableSelection {
                        WorkspaceChangesSection(
                            changes = workspace.changes,
                            baseUrl = baseUrl,
                            stateKey = message.messageId,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }

                    // Deferred office-doc preview attachments (v0.8.6) on a persisted message
                    // render as their own artifact card. Non-office attachments are unaffected.
                    val renderedCallIds = remember(message.content) { renderedToolCallIds(message.content) }
                    DisableSelection {
                        OfficePreviewAttachments(
                            attachments = inlineAttachments,
                            renderedToolCallIds = renderedCallIds,
                            baseUrl = baseUrl,
                            isDarkTheme = isSurfaceDark(),
                        )
                    }

                    val orphanMemory = remember(inlineAttachments, renderedCallIds) {
                        collectUnrenderedMemoryArtifacts(inlineAttachments, renderedCallIds)
                    }
                    DisableSelection {
                        MemoryArtifactsSection(
                            artifacts = orphanMemory,
                            stateKey = remember(inlineAttachments, message.messageId) {
                                memoryArtifactsStateKey(inlineAttachments, message.messageId)
                            },
                            onManage = LocalOpenMemories.current,
                        )
                    }

                    // ONE footer for the whole message, not one per field: the actions apply to
                    // every changed part together (Save walks them in order, Rerun carries at most
                    // one), and a row under each field would say otherwise.
                    //
                    // LAST in the column, and outside the content-parts branch. Outside, because a
                    // message that loses its `content[]` under an open editor takes the flat-text
                    // render path and would otherwise have no Cancel. Last, because the workspace,
                    // office-preview and memory sections above are part of the message being
                    // edited — an action row before them reads as belonging to a different turn.
                    if (editingParts) {
                        MessageEditActions(session = editSession)
                    }
                }
            }
        }
    }

    // Action row: sibling nav + message actions (tap-to-reveal)
    val deleteHost = LocalMessageDelete.current
    val onDelete = deleteHost?.takeIf { message.messageId !in it.undeletable }?.let { host ->
        { host.onDelete(message.messageId) }
    }
    val historyHost = LocalMessageHistory.current
    val onInsertBelow = historyHost?.onInsertBelow
        ?.takeIf { message.messageId !in historyHost.insertBlocked }
        ?.let { insert -> { insert(message.messageId) } }
    val onTurnUsage = historyHost?.onTurnUsage
        ?.takeIf { message.messageId in historyHost.usageReplies }
        ?.let { open -> { open(message.messageId) } }
    val hasActions = siblingCount > 1 || onEdit != null || onRegenerate != null ||
        onCopy != null || onFeedback != null ||
        onReadAloud != null || onFork != null || onDelete != null || onInsertBelow != null || onTurnUsage != null
    if (hasActions) {
        AnimatedVisibility(
            visible = showActions,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Column {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("message_actions"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Sibling navigator (left side)
                    if (siblingCount > 1 && onSiblingNavigation != null) {
                        SiblingNavigator(
                            siblingIndex = siblingIndex,
                            siblingCount = siblingCount,
                            onNavigate = onSiblingNavigation,
                        )
                    } else {
                        Spacer(modifier = Modifier.width(0.dp))
                    }

                    // Action buttons (right side)
                    ActionButtons(
                        isUser = isUser,
                        onFeedback = onFeedback,
                        currentFeedback = currentFeedback,
                        onPickFeedbackTag = { pendingFeedbackRating = it.name },
                        onCopy = onCopy,
                        onEdit = onEdit,
                        onRegenerate = onRegenerate,
                        onReadAloud = onReadAloud,
                        isReading = isReading,
                        onFork = onFork,
                        modifier = Modifier.weight(1f, fill = false),
                        onDelete = onDelete,
                        onInsertBelow = onInsertBelow,
                        onTurnUsage = onTurnUsage,
                    )
                }
            }
        }
    }
}
