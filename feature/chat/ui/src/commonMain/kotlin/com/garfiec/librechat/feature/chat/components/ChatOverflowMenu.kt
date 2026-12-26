package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.ForkRight
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.pullrequest.ConversationPullRequest
import com.garfiec.librechat.core.model.pullrequest.presentPullRequest
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.MenuDragSelection
import com.garfiec.librechat.core.ui.components.dragSelectRowIcon
import com.garfiec.librechat.core.ui.components.menuDragTarget
import com.garfiec.librechat.core.ui.components.pullrequest.PullRequestStateIcon
import com.garfiec.librechat.core.ui.components.pullrequest.pullRequestLabel
import com.garfiec.librechat.core.ui.components.pullrequest.pullRequestMenuSubtitle
import com.garfiec.librechat.core.ui.components.pullrequest.pullRequestSummary
import com.garfiec.librechat.core.ui.resources.agent_add_to_home_screen
import com.garfiec.librechat.core.ui.resources.bookmarks
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.action_archive
import com.garfiec.librechat.feature.chat.resources.action_conversation_info
import com.garfiec.librechat.feature.chat.resources.action_duplicate
import com.garfiec.librechat.feature.chat.resources.action_rename
import com.garfiec.librechat.feature.chat.resources.action_search
import com.garfiec.librechat.feature.chat.resources.action_share
import com.garfiec.librechat.feature.chat.resources.action_share_link_active
import com.garfiec.librechat.feature.chat.resources.action_show_all_media
import com.garfiec.librechat.feature.chat.resources.cd_comparison_enabled
import com.garfiec.librechat.feature.chat.resources.compact_nudge_menu
import com.garfiec.librechat.feature.chat.resources.compare_models
import com.garfiec.librechat.feature.chat.resources.delete
import com.garfiec.librechat.feature.chat.resources.handoff_action
import com.garfiec.librechat.feature.chat.resources.load_preset
import com.garfiec.librechat.feature.chat.resources.mcp_app_open_apps
import com.garfiec.librechat.feature.chat.resources.prompts_library
import com.garfiec.librechat.feature.chat.resources.save_as_preset
import com.garfiec.librechat.feature.chat.resources.schedule_in_chat
import com.garfiec.librechat.feature.chat.resources.side_chat_title
import com.garfiec.librechat.feature.chat.resources.trace_open
import com.garfiec.librechat.feature.chat.viewmodel.ContextGaugeDetails
import org.jetbrains.compose.resources.stringResource
import com.garfiec.librechat.core.ui.resources.Res as CoreRes

/**
 * The chat top bar's overflow menu in Material style, shared by the Android and iOS floating top
 * bars. What it shows comes from [sections] ([chatOverflowSections]) — the same list the native iOS
 * menu is built from — so this composable only decides how each item looks. Each action dismisses the
 * menu before running.
 */
@Suppress("ModifierMissing")
@Composable
fun ChatOverflowMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    sections: List<List<ChatOverflowItem>>,
    isComparisonEnabled: Boolean,
    contextGauge: ContextGaugeDetails?,
    onItem: (ChatOverflowItem) -> Unit,
    /** The open chat has a live share link: Share reads "Share · Link active". */
    shareLinkActive: Boolean = false,
    /** The open chat carries a bookmark: Bookmarks shows the filled glyph. */
    hasBookmark: Boolean = false,
    dragSelection: MenuDragSelection? = null,
    /** False greys out Compare Models (a comparison can't be turned off mid-reply). */
    canToggleComparison: Boolean = true,
    /** The chat's pull request, for its item's label, glyph and state line. */
    pullRequest: ConversationPullRequest? = null,
    /** How many MCP Apps run minimized, for "Open apps (n)". */
    openApps: Int = 0,
) {
    AdaptiveDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = DpOffset(x = 0.dp, y = 8.dp),
        dragSelection = dragSelection,
    ) {
        // No conversation-title header here: a long title's full (untruncated) width is what a
        // single-line Text reports as its max intrinsic width, and DropdownMenu measures at
        // IntrinsicSize.Max — so the title would stretch the whole menu to full screen width.
        sections.forEachIndexed { index, section ->
            if (index > 0) AdaptiveDivider(modifier = Modifier.padding(vertical = 4.dp))
            section.forEach { item ->
                val select = {
                    onDismiss()
                    onItem(item)
                }
                val dragTarget = Modifier.menuDragTarget(dragSelection, select)
                when (item) {
                    ChatOverflowItem.OPEN_APPS ->
                        OverflowItem(stringResource(Res.string.mcp_app_open_apps, openApps), Icons.Outlined.Apps, select, dragTarget)
                    ChatOverflowItem.SEARCH ->
                        OverflowItem(stringResource(Res.string.action_search), Icons.Default.Search, select, dragTarget)
                    ChatOverflowItem.SIDE_CHAT ->
                        OverflowItem(stringResource(Res.string.side_chat_title), Icons.Outlined.Forum, select, dragTarget)
                    ChatOverflowItem.SHOW_ALL_MEDIA ->
                        OverflowItem(stringResource(Res.string.action_show_all_media), Icons.Outlined.PhotoLibrary, select, dragTarget)
                    ChatOverflowItem.LOAD_PRESET ->
                        OverflowItem(stringResource(Res.string.load_preset), Icons.Outlined.FileOpen, select, dragTarget)
                    ChatOverflowItem.SAVE_PRESET ->
                        OverflowItem(stringResource(Res.string.save_as_preset), Icons.Outlined.SaveAs, select, dragTarget)
                    ChatOverflowItem.PROMPTS_LIBRARY ->
                        OverflowItem(stringResource(Res.string.prompts_library), Icons.Outlined.AutoAwesome, select, dragTarget)
                    // Disabled, it takes no drag-release either (as AdaptiveTopBar skips disabled rows).
                    ChatOverflowItem.COMPARE -> CompareItem(
                        isComparisonEnabled,
                        canToggleComparison,
                        select,
                        if (canToggleComparison) dragTarget else Modifier,
                    )
                    // The conversation trace (v0.8.8-rc3). Upstream puts it here on mobile too — the
                    // desktop header has a dedicated button, and HeaderMenu carries the same action
                    // behind the overflow control.
                    ChatOverflowItem.TRACE ->
                        OverflowItem(stringResource(Res.string.trace_open), Icons.Outlined.Timeline, select, dragTarget)
                    // Opening the breakdown sheet is the host's job: that modal can't be opened from
                    // inside this popup without nesting modal surfaces.
                    ChatOverflowItem.CONTEXT_USAGE ->
                        contextGauge?.let {
                            ContextUsageMenuItem(details = it, onClick = select, modifier = dragTarget)
                        }
                    // Opens the confirmation in the host, like the breakdown sheet.
                    ChatOverflowItem.COMPACT ->
                        OverflowItem(stringResource(Res.string.compact_nudge_menu), Icons.Outlined.Compress, select, dragTarget)
                    ChatOverflowItem.PULL_REQUEST ->
                        pullRequest?.let { PullRequestMenuItem(it, onClick = select, modifier = dragTarget) }
                    ChatOverflowItem.CONVERSATION_INFO ->
                        OverflowItem(stringResource(Res.string.action_conversation_info), Icons.Outlined.Info, select, dragTarget)
                    ChatOverflowItem.SHARE ->
                        OverflowItem(shareItemLabel(shareLinkActive), Icons.Outlined.Share, select, dragTarget)
                    ChatOverflowItem.BOOKMARKS ->
                        OverflowItem(
                            stringResource(CoreRes.string.bookmarks),
                            if (hasBookmark) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                            select,
                            dragTarget,
                        )
                    ChatOverflowItem.RENAME ->
                        OverflowItem(stringResource(Res.string.action_rename), Icons.Outlined.Edit, select, dragTarget)
                    ChatOverflowItem.DUPLICATE ->
                        OverflowItem(stringResource(Res.string.action_duplicate), Icons.Outlined.ContentCopy, select, dragTarget)
                    ChatOverflowItem.HANDOFF ->
                        OverflowItem(stringResource(Res.string.handoff_action), Icons.Outlined.ForkRight, select, dragTarget)
                    ChatOverflowItem.SCHEDULE_IN_CHAT ->
                        OverflowItem(stringResource(Res.string.schedule_in_chat), Icons.Outlined.Schedule, select, dragTarget)
                    ChatOverflowItem.ADD_AGENT_TO_HOME_SCREEN ->
                        OverflowItem(
                            stringResource(CoreRes.string.agent_add_to_home_screen),
                            Icons.Outlined.AddToHomeScreen,
                            select,
                            dragTarget,
                        )
                    ChatOverflowItem.ARCHIVE ->
                        OverflowItem(stringResource(Res.string.action_archive), Icons.Outlined.Archive, select, dragTarget)
                    ChatOverflowItem.DELETE -> DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(Res.string.delete),
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = select,
                        modifier = dragTarget,
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.dragSelectRowIcon(),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun OverflowItem(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    DropdownMenuItem(
        modifier = modifier,
        text = { Text(label) },
        onClick = onClick,
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.dragSelectRowIcon()) },
    )
}

@Composable
private fun CompareItem(isComparisonEnabled: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    DropdownMenuItem(
        modifier = modifier,
        enabled = enabled,
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(Res.string.compare_models),
                    modifier = Modifier.weight(1f),
                )
                if (isComparisonEnabled) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = stringResource(Res.string.cd_comparison_enabled),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
        onClick = onClick,
        leadingIcon = { Icon(Icons.Outlined.Compare, contentDescription = null, modifier = Modifier.dragSelectRowIcon()) },
    )
}

/**
 * "PR #482" over "Open · Checks running", led by the state glyph with its CI dot. The item carries
 * the whole summary for screen readers, so the colours are never the only signal.
 */
@Composable
private fun PullRequestMenuItem(pr: ConversationPullRequest, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val presentation = remember(pr) { presentPullRequest(pr) }
    val summary = pullRequestSummary(pr, presentation)
    DropdownMenuItem(
        modifier = modifier.semantics { contentDescription = summary },
        text = {
            Column {
                Text(pullRequestLabel(pr, presentation))
                Text(
                    pullRequestMenuSubtitle(presentation),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        onClick = onClick,
        leadingIcon = { PullRequestStateIcon(presentation, modifier = Modifier.dragSelectRowIcon()) },
    )
}

@Composable
fun shareItemLabel(linkActive: Boolean): String =
    stringResource(if (linkActive) Res.string.action_share_link_active else Res.string.action_share)
