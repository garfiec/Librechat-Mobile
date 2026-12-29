package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.error.StreamErrorType
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.reply_content_filtered
import com.garfiec.librechat.feature.chat.resources.reply_context_reloaded
import com.garfiec.librechat.feature.chat.resources.reply_output_blocked
import com.garfiec.librechat.feature.chat.resources.reply_output_withheld
import kotlinx.serialization.json.JsonArray
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** `Constants.ASSISTANT_OUTPUT_BLOCKED_FINISH_REASON`: reply protection kept only the approved text. */
private const val ASSISTANT_OUTPUT_BLOCKED_FINISH_REASON = "assistant_output_blocked"

/** `Constants.ASSISTANT_OUTPUT_FAILED_FINISH_REASON`: reply protection could not check the reply and withheld it. */
private const val ASSISTANT_OUTPUT_FAILED_FINISH_REASON = "assistant_output_failed"

/** Provider finish reasons that mean a content filter stopped the reply (upstream `CONTENT_FILTER_FINISH_REASONS`). */
private val CONTENT_FILTER_FINISH_REASONS = setOf(
    "content_filter",
    "content_filtered",
    "refusal",
    "safety",
    "recitation",
    "blocklist",
    "prohibited_content",
    "spii",
    "image_safety",
    "image_prohibited_content",
    "image_recitation",
)

/**
 * Whether reply protection or a provider's content filter ended this reply. Such a reply was not
 * cut short, and Continue would only be filtered again.
 */
internal fun Message.endedByOutputProtection(): Boolean = outputProtectionText() != null || stoppedByContentFilter()

private fun Message.stoppedByContentFilter(): Boolean =
    !isCreatedByUser && finishReason?.trim()?.lowercase() in CONTENT_FILTER_FINISH_REASONS

/** The refusal is already drawn as its error part, so it gets no second line (upstream `isContentFilteredMessage`). */
private fun Message.hasRefusalErrorPart(): Boolean = content?.any { part ->
    part.type == ContentType.ERROR && part.error?.let(StreamErrorType::parse) == StreamErrorType.REFUSAL
} == true

private fun Message.outputProtectionText(): StringResource? = when {
    isCreatedByUser -> null
    finishReason == ASSISTANT_OUTPUT_BLOCKED_FINISH_REASON -> Res.string.reply_output_blocked
    finishReason == ASSISTANT_OUTPUT_FAILED_FINISH_REASON -> Res.string.reply_output_withheld
    else -> null
}

private fun Message.noticeText(): StringResource? = outputProtectionText()
    ?: Res.string.reply_content_filtered.takeIf { !error && stoppedByContentFilter() && !hasRefusalErrorPart() }

/**
 * The server reloaded earlier context for this reply (`metadata.promptCacheReset`, upstream
 * `hasPromptCacheReset`): it records that only for a provider with a prompt cache.
 */
internal fun Message.hadPromptCacheReset(): Boolean =
    !isCreatedByUser && (metadata?.get("promptCacheReset") as? JsonArray)?.isNotEmpty() == true

/**
 * The lines under a reply: that its earlier context was reloaded, and that reply protection or a
 * content filter stopped it; nothing for any other reply.
 */
@Composable
fun ReplyOutputNotice(message: Message, modifier: Modifier = Modifier) {
    if (message.hadPromptCacheReset()) NoticeLine(Icons.Outlined.Refresh, Res.string.reply_context_reloaded, modifier)
    message.noticeText()?.let { NoticeLine(Icons.Outlined.Shield, it, modifier) }
}

/** A quiet line about a reply: an icon and a sentence in secondary text. */
@Composable
internal fun NoticeLine(icon: ImageVector, text: StringResource, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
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
