package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.usage.formatTokens
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.contextusage.UsageTotalsBlock
import com.garfiec.librechat.core.ui.datetime.rememberAbsoluteTimestamp
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_copy_conversation_id
import com.garfiec.librechat.feature.chat.resources.conversation_info_agent
import com.garfiec.librechat.feature.chat.resources.conversation_info_configuration
import com.garfiec.librechat.feature.chat.resources.conversation_info_context_limit
import com.garfiec.librechat.feature.chat.resources.conversation_info_copied
import com.garfiec.librechat.feature.chat.resources.conversation_info_created
import com.garfiec.librechat.feature.chat.resources.conversation_info_endpoint
import com.garfiec.librechat.feature.chat.resources.conversation_info_id
import com.garfiec.librechat.feature.chat.resources.conversation_info_id_hint
import com.garfiec.librechat.feature.chat.resources.conversation_info_max_output
import com.garfiec.librechat.feature.chat.resources.conversation_info_messages
import com.garfiec.librechat.feature.chat.resources.conversation_info_model
import com.garfiec.librechat.feature.chat.resources.conversation_info_responses
import com.garfiec.librechat.feature.chat.resources.conversation_info_spec
import com.garfiec.librechat.feature.chat.resources.conversation_info_temperature
import com.garfiec.librechat.feature.chat.resources.conversation_info_title
import com.garfiec.librechat.feature.chat.resources.conversation_info_top_p
import com.garfiec.librechat.feature.chat.resources.conversation_info_updated
import com.garfiec.librechat.feature.chat.resources.conversation_info_usage
import com.garfiec.librechat.feature.chat.resources.conversation_info_usage_none
import com.garfiec.librechat.feature.chat.resources.turn_usage_title
import com.garfiec.librechat.feature.chat.resources.turn_usage_unavailable
import com.garfiec.librechat.feature.chat.util.recorded
import com.garfiec.librechat.feature.chat.viewmodel.ConversationInfo
import com.garfiec.librechat.feature.chat.viewmodel.TurnUsageView
import org.jetbrains.compose.resources.stringResource

/**
 * "Conversation info" (web's `Chat/Info.tsx`): the id (a long press copies it), dates, counts across
 * every branch, the model and its settings, and usage across branches. Everything is read from
 * [info], computed when the sheet opened.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationInfoSheet(info: ConversationInfo, onDismiss: () -> Unit) {
    AdaptiveModalBottomSheet(onDismissRequest = onDismiss, dragHandle = { LowProfileDragHandle() }) {
        ConversationInfoContent(
            info = info,
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
        )
    }
}

@Composable
internal fun ConversationInfoContent(info: ConversationInfo, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(Res.string.conversation_info_title), style = MaterialTheme.typography.titleMedium)
            info.title?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        ConversationIdRow(info.conversationId)
        DetailRows {
            info.createdAt?.let { Detail(stringResource(Res.string.conversation_info_created), rememberAbsoluteTimestamp(it)) }
            info.updatedAt?.let { Detail(stringResource(Res.string.conversation_info_updated), rememberAbsoluteTimestamp(it)) }
            Detail(stringResource(Res.string.conversation_info_messages), info.messages.toString())
            Detail(stringResource(Res.string.conversation_info_responses), info.responses.toString())
        }
        AdaptiveDivider()
        Text(
            stringResource(Res.string.conversation_info_configuration),
            style = MaterialTheme.typography.titleSmall,
        )
        DetailRows {
            info.endpoint?.let { Detail(stringResource(Res.string.conversation_info_endpoint), it) }
            info.model?.let { Detail(stringResource(Res.string.conversation_info_model), it) }
            info.agentId?.let { Detail(stringResource(Res.string.conversation_info_agent), it) }
            info.spec?.let { Detail(stringResource(Res.string.conversation_info_spec), it) }
            info.contextLimit?.let { Detail(stringResource(Res.string.conversation_info_context_limit), formatTokens(it)) }
            info.maxOutputTokens?.let { Detail(stringResource(Res.string.conversation_info_max_output), formatTokens(it)) }
            info.temperature?.let { Detail(stringResource(Res.string.conversation_info_temperature), it.toString()) }
            info.topP?.let { Detail(stringResource(Res.string.conversation_info_top_p), it.toString()) }
        }
        info.usage?.let { usage ->
            AdaptiveDivider()
            UsageTotalsBlock(
                title = stringResource(Res.string.conversation_info_usage),
                usage = usage.takeIf { it.recorded },
                unavailable = stringResource(Res.string.conversation_info_usage_none),
                cost = info.cost,
                currency = info.currency,
                subagentTokens = info.subagentTokens,
            )
        }
    }
}

/** The id in full; a long press copies it with a haptic tick, as a hint under it says. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationIdRow(conversationId: String) {
    val clipboard = rememberClipboardWriter()
    val haptics = LocalHapticFeedback.current
    var copied by remember(conversationId) { mutableStateOf(false) }
    val copyLabel = stringResource(Res.string.cd_copy_conversation_id)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {},
                onLongClickLabel = copyLabel,
                onLongClick = {
                    clipboard.copy(conversationId, "Conversation ID")
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    copied = true
                },
            ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(Res.string.conversation_info_id),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(conversationId, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
        Text(
            stringResource(if (copied) Res.string.conversation_info_copied else Res.string.conversation_info_id_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DetailRows(content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/** A label and its value on one row; a long value wraps under its own column. */
@Composable
private fun Detail(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(end = 16.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
    }
}

/** "Turn usage" from a reply's More menu (web's `TokenUsage/Turn.tsx`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TurnUsageSheet(view: TurnUsageView, onDismiss: () -> Unit) {
    AdaptiveModalBottomSheet(onDismissRequest = onDismiss, dragHandle = { LowProfileDragHandle() }) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            UsageTotalsBlock(
                title = stringResource(Res.string.turn_usage_title),
                usage = view.usage,
                unavailable = stringResource(Res.string.turn_usage_unavailable),
                cost = view.cost,
                currency = view.currency,
            )
        }
    }
}
