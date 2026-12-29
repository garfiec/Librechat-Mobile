package com.garfiec.librechat.feature.conversations.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.datetime.listLabel
import com.garfiec.librechat.core.model.EModelEndpoint
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.EndpointIcon
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.datetime.LocalRelativeTimeReference
import com.garfiec.librechat.core.ui.datetime.resolve
import com.garfiec.librechat.feature.conversations.resources.*
import com.garfiec.librechat.feature.conversations.resources.Res
import org.jetbrains.compose.resources.stringResource

@Composable
fun ConversationItem(
    data: ConversationDisplayData,
    onClick: () -> Unit,
    onActionsClick: () -> Unit,
    // Required: a call site that leaves it out would show the ★ to a gated user.
    bookmarksEnabled: Boolean,
    modifier: Modifier = Modifier,
    /** The endpoint icon; the server can turn it off (`interface.conversationIcons`). */
    showIcon: Boolean = true,
) {
    // Keyed on the reference as well as the row: the reference is what advances with the wall clock,
    // so without it in the key this memo would outlive the label's correctness (see
    // LocalRelativeTimeReference).
    val format = LocalDateTimeFormat.current
    val reference = LocalRelativeTimeReference.current
    val relativeTime = remember(data.updatedAt, format, reference) {
        data.updatedAt?.listLabel(format, reference)
    }?.resolve() ?: ""

    // An event chat says where it came from in place of its endpoint.
    val endpointLabel = data.eventSource?.let { eventSourceLabel(it) } ?: endpointDisplayLabel(data.endpoint)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showIcon && data.eventSource != null) {
            Icon(
                imageVector = Icons.Default.SyncAlt,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.width(12.dp))
        } else if (showIcon) {
            EndpointIcon(
                endpointName = data.iconEndpoint,
                iconUrl = data.endpointIconUrl,
                provider = data.iconProvider,
                size = 24.dp,
                contentDescription = endpointLabel,
            )

            Spacer(modifier = Modifier.width(12.dp))
        }

        Column(
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = data.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The time is measured first and kept whole; endpoint and model take what it leaves,
                // in that order, each cut short on one line.
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = endpointLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    val modelName = data.model
                    if (modelName != null) {
                        Text(
                            text = " · ",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                            maxLines = 1,
                        )
                        Text(
                            text = modelName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                }

                if (relativeTime.isNotEmpty()) {
                    Text(
                        text = " · ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                    )
                    Text(
                        text = relativeTime,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (bookmarksEnabled && data.isFavorite) {
            Icon(
                imageVector = Icons.Default.Star,
                contentDescription = stringResource(Res.string.cd_favorited),
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }

        AdaptiveIconButton(onClick = onActionsClick) {
            Icon(
                imageVector = Icons.Default.MoreVert,
                contentDescription = stringResource(Res.string.cd_conversation_actions),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Provider brands stay as written; the generic endpoint kinds are translated. */
@Composable
internal fun endpointDisplayLabel(endpoint: String?): String {
    if (endpoint == null) return stringResource(Res.string.endpoint_label_chat)
    return when (EModelEndpoint.fromName(endpoint)) {
        EModelEndpoint.OPENAI -> "OpenAI"
        EModelEndpoint.AZURE_OPENAI -> "Azure"
        EModelEndpoint.GOOGLE -> "Google"
        EModelEndpoint.ANTHROPIC -> "Anthropic"
        EModelEndpoint.ASSISTANTS -> stringResource(Res.string.endpoint_label_assistants)
        EModelEndpoint.AZURE_ASSISTANTS -> stringResource(Res.string.endpoint_label_azure_assistants)
        EModelEndpoint.AGENTS -> stringResource(Res.string.endpoint_label_agents)
        EModelEndpoint.CUSTOM -> stringResource(Res.string.endpoint_label_custom)
        EModelEndpoint.BEDROCK -> "Bedrock"
        null -> endpoint
    }
}

/** Where a divider under a [ConversationItem] starts: under the title, beside the icon when it shows. */
fun conversationDividerInset(showIcon: Boolean): Dp = if (showIcon) 52.dp else 16.dp
