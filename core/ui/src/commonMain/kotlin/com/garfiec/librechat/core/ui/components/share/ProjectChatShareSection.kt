package com.garfiec.librechat.core.ui.components.share

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.datetime.listLabel
import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.model.share.ProjectChatShareError
import com.garfiec.librechat.core.model.share.ProjectChatShareNotice
import com.garfiec.librechat.core.model.share.ProjectChatShareState
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveSwitch
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.datetime.LocalRelativeTimeReference
import com.garfiec.librechat.core.ui.datetime.resolve
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.error_banner_retry
import com.garfiec.librechat.core.ui.resources.project_chat_audience
import com.garfiec.librechat.core.ui.resources.project_chat_audience_owner
import com.garfiec.librechat.core.ui.resources.project_chat_copies
import com.garfiec.librechat.core.ui.resources.project_chat_detached
import com.garfiec.librechat.core.ui.resources.project_chat_error
import com.garfiec.librechat.core.ui.resources.project_chat_files
import com.garfiec.librechat.core.ui.resources.project_chat_load_error
import com.garfiec.librechat.core.ui.resources.project_chat_messages
import com.garfiec.librechat.core.ui.resources.project_chat_newer
import com.garfiec.librechat.core.ui.resources.project_chat_share
import com.garfiec.librechat.core.ui.resources.project_chat_shared
import com.garfiec.librechat.core.ui.resources.project_chat_since
import com.garfiec.librechat.core.ui.resources.project_chat_stop
import com.garfiec.librechat.core.ui.resources.project_chat_stop_error
import com.garfiec.librechat.core.ui.resources.project_chat_stopped
import com.garfiec.librechat.core.ui.resources.project_chat_temporary
import com.garfiec.librechat.core.ui.resources.project_chat_the_project
import com.garfiec.librechat.core.ui.resources.project_chat_tools
import com.garfiec.librechat.core.ui.resources.project_chat_update
import com.garfiec.librechat.core.ui.resources.project_chat_updated
import com.garfiec.librechat.core.ui.resources.share_sheet_error_no_messages
import com.garfiec.librechat.core.ui.resources.share_sheet_error_target_not_saved
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What the share sheet's "Share with project" part reports. */
@Immutable
class ProjectChatShareActions(
    val onShare: () -> Unit,
    val onStop: () -> Unit,
    val onIncludeFilesChange: (Boolean) -> Unit,
    val onRetry: () -> Unit,
) {
    companion object {
        val None = ProjectChatShareActions({}, {}, {}, {})
    }
}

/**
 * Shares the chat read-only with the project it is in (web `ShareChat`): who will read it, what goes
 * along, then Share or Update and Stop sharing. Followed by a divider, as the link part comes next.
 */
@Composable
fun ProjectChatShareSection(
    state: ProjectChatShareState,
    actions: ProjectChatShareActions,
    modifier: Modifier = Modifier,
) {
    if (state == ProjectChatShareState.Hidden) return
    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(Res.string.project_chat_share),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            when (state) {
                ProjectChatShareState.Hidden -> Unit
                ProjectChatShareState.Loading -> AdaptiveCircularProgressIndicator(modifier = Modifier.size(24.dp))
                ProjectChatShareState.Failed -> {
                    BodyText(stringResource(Res.string.project_chat_load_error), MaterialTheme.colorScheme.error)
                    AdaptiveOutlinedButton(onClick = actions.onRetry) { Text(stringResource(Res.string.error_banner_retry)) }
                }
                is ProjectChatShareState.Ready -> ReadyBody(state, actions)
            }
        }
        AdaptiveDivider(modifier = Modifier.padding(vertical = 8.dp))
    }
}

@Composable
private fun ReadyBody(state: ProjectChatShareState.Ready, actions: ProjectChatShareActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val name = state.projectName ?: stringResource(Res.string.project_chat_the_project)
        when {
            state.detached -> BodyText(stringResource(Res.string.project_chat_detached))
            state.shared -> {
                val format = LocalDateTimeFormat.current
                val reference = LocalRelativeTimeReference.current
                val label = remember(state.sharedAt, format, reference) {
                    state.sharedAt?.let(::parseIsoInstantOrNull)?.listLabel(format, reference)
                }
                BodyText(stringResource(Res.string.project_chat_since, name, label?.resolve().orEmpty()))
            }
            else -> {
                BodyText(
                    if (state.ownerOnly) {
                        stringResource(Res.string.project_chat_audience_owner)
                    } else {
                        stringResource(Res.string.project_chat_audience, name)
                    },
                )
                val contents = buildList {
                    add(pluralStringResource(Res.plurals.project_chat_messages, state.messages, state.messages))
                    if (state.tools.isNotEmpty()) add(stringResource(Res.string.project_chat_tools, state.tools.joinToString()))
                    add(stringResource(Res.string.project_chat_copies))
                }
                BodyText(contents.joinToString(" "), MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (state.shared && state.newer > 0) {
            BodyText(
                pluralStringResource(Res.plurals.project_chat_newer, state.newer, state.newer),
                MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.files > 0) FilesRow(state, actions.onIncludeFilesChange)
        state.error?.let { BodyText(it.message(), MaterialTheme.colorScheme.error) }
        state.notice?.let {
            Text(
                text = it.message(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            if (state.shared) {
                AdaptiveOutlinedButton(onClick = actions.onStop, enabled = !state.busy) {
                    Text(stringResource(Res.string.project_chat_stop))
                }
            }
            if (state.canSubmit) {
                AdaptiveButton(onClick = actions.onShare, enabled = !state.busy) {
                    Text(stringResource(if (state.shared) Res.string.project_chat_update else Res.string.project_chat_share))
                }
            }
        }
    }
}

@Composable
private fun FilesRow(state: ProjectChatShareState.Ready, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = state.includeFiles, enabled = !state.busy, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = pluralStringResource(Res.plurals.project_chat_files, state.files, state.files),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(16.dp))
        AdaptiveSwitch(checked = state.includeFiles, onCheckedChange = null, enabled = !state.busy)
    }
}

@Composable
private fun BodyText(text: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = color)
}

@Composable
private fun ProjectChatShareError.message(): String = stringResource(
    when (this) {
        ProjectChatShareError.FAILED -> Res.string.project_chat_error
        ProjectChatShareError.TEMPORARY -> Res.string.project_chat_temporary
        ProjectChatShareError.NOT_SAVED -> Res.string.share_sheet_error_target_not_saved
        ProjectChatShareError.NO_MESSAGES -> Res.string.share_sheet_error_no_messages
        ProjectChatShareError.STOP_FAILED -> Res.string.project_chat_stop_error
    },
)

@Composable
private fun ProjectChatShareNotice.message(): String = stringResource(
    when (this) {
        ProjectChatShareNotice.SHARED -> Res.string.project_chat_shared
        ProjectChatShareNotice.UPDATED -> Res.string.project_chat_updated
        ProjectChatShareNotice.STOPPED -> Res.string.project_chat_stopped
    },
)
