package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.reply_output_blocked
import com.garfiec.librechat.feature.chat.resources.reply_output_withheld
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** `Constants.ASSISTANT_OUTPUT_BLOCKED_FINISH_REASON`: reply protection kept only the approved text. */
private const val ASSISTANT_OUTPUT_BLOCKED_FINISH_REASON = "assistant_output_blocked"

/** `Constants.ASSISTANT_OUTPUT_FAILED_FINISH_REASON`: reply protection could not check the reply and withheld it. */
private const val ASSISTANT_OUTPUT_FAILED_FINISH_REASON = "assistant_output_failed"

/** Whether reply protection ended this reply. Such a reply was not cut short, and Continue is refused. */
internal fun Message.endedByOutputProtection(): Boolean = outputProtectionText() != null

private fun Message.outputProtectionText(): StringResource? = when {
    isCreatedByUser -> null
    finishReason == ASSISTANT_OUTPUT_BLOCKED_FINISH_REASON -> Res.string.reply_output_blocked
    finishReason == ASSISTANT_OUTPUT_FAILED_FINISH_REASON -> Res.string.reply_output_withheld
    else -> null
}

/** The line under a reply that reply protection blocked or withheld; nothing for any other reply. */
@Composable
fun ReplyOutputNotice(message: Message, modifier: Modifier = Modifier) {
    val text = message.outputProtectionText() ?: return
    Row(
        modifier = modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Shield,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(text),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
