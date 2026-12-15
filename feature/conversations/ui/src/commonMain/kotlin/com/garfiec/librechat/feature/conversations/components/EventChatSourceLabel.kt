package com.garfiec.librechat.feature.conversations.components

import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.EventChatSource
import com.garfiec.librechat.feature.conversations.resources.Res
import com.garfiec.librechat.feature.conversations.resources.event_chat_source_github
import com.garfiec.librechat.feature.conversations.resources.event_chat_source_linear
import com.garfiec.librechat.feature.conversations.resources.event_chat_source_other
import com.garfiec.librechat.feature.conversations.resources.event_chat_source_webhook
import org.jetbrains.compose.resources.stringResource

/** "GitHub event", for an event chat's row in place of its model. */
@Composable
internal fun eventSourceLabel(source: EventChatSource): String = stringResource(
    when (source) {
        EventChatSource.GITHUB -> Res.string.event_chat_source_github
        EventChatSource.LINEAR -> Res.string.event_chat_source_linear
        EventChatSource.WEBHOOK -> Res.string.event_chat_source_webhook
        EventChatSource.OTHER -> Res.string.event_chat_source_other
    },
)
