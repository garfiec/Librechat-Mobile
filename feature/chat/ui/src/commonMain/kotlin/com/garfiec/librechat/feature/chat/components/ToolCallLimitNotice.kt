package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.tool_call_limit_answer
import com.garfiec.librechat.feature.chat.resources.tool_call_limit_body
import com.garfiec.librechat.feature.chat.resources.tool_call_limit_continue
import com.garfiec.librechat.feature.chat.resources.tool_call_limit_title
import org.jetbrains.compose.resources.stringResource

/** The notice under a reply that hit the agent's tool-call limit ([messageId]), and what its buttons send. */
@Immutable
data class ToolCallLimitNoticeAction(
    val messageId: String,
    val onKeepGoing: () -> Unit,
    val onAnswerNow: () -> Unit,
)

/**
 * Explains that the agent ran out of steps for the turn and offers two ways on, each sent as a new
 * user turn: keep going, or answer now with what it has.
 */
@Composable
fun ToolCallLimitNotice(action: ToolCallLimitNoticeAction, modifier: Modifier = Modifier) {
    AdaptiveCard(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Speed,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(Res.string.tool_call_limit_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { heading() },
            )
        }
        Text(
            text = stringResource(Res.string.tool_call_limit_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 12.dp, top = 4.dp, end = 12.dp),
        )
        FlowRow(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            AdaptiveButton(onClick = action.onKeepGoing) {
                Icon(imageVector = Icons.Filled.FastForward, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(text = stringResource(Res.string.tool_call_limit_continue), modifier = Modifier.padding(start = 8.dp))
            }
            AdaptiveOutlinedButton(onClick = action.onAnswerNow) {
                Text(text = stringResource(Res.string.tool_call_limit_answer))
            }
        }
    }
}
