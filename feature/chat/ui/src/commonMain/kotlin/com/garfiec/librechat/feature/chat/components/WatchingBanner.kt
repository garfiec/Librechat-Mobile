package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveChipDefaults
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_watch_stop
import com.garfiec.librechat.feature.chat.resources.events_watch_paused_off
import com.garfiec.librechat.feature.chat.resources.events_watch_paused_unbound
import com.garfiec.librechat.feature.chat.resources.events_watch_paused_watching
import com.garfiec.librechat.feature.chat.resources.events_watch_stop_error
import com.garfiec.librechat.feature.chat.resources.events_watches
import com.garfiec.librechat.feature.chat.resources.events_watches_error
import com.garfiec.librechat.feature.chat.resources.events_watching
import com.garfiec.librechat.feature.chat.resources.retry
import com.garfiec.librechat.feature.chat.viewmodel.EventWatchView
import com.garfiec.librechat.feature.chat.viewmodel.EventWatchesUiState
import com.garfiec.librechat.feature.chat.viewmodel.WatchPause
import org.jetbrains.compose.resources.stringResource

/**
 * Under the chat's top bar: the pull requests the conversation follows, one chip each with its
 * Stop (web's `Chat/Watching.tsx`). Nothing while it follows none; a line with Retry when the list
 * could not be read, so a chat that follows some never looks like one that follows none.
 */
@Composable
internal fun WatchingBanner(
    state: EventWatchesUiState,
    onStop: (watchId: String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.loadFailed && state.watches.isEmpty()) {
        Row(
            modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(Res.string.events_watches_error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
            AdaptiveTextButton(onClick = onRetry) { Text(stringResource(Res.string.retry)) }
        }
        return
    }
    if (state.watches.isEmpty()) return
    val listLabel = stringResource(Res.string.events_watches)
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .semantics { contentDescription = listLabel },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.watches.forEach { watch ->
                WatchChip(watch = watch, stopping = watch.id in state.stopping, onStop = { onStop(watch.id) })
            }
        }
        if (state.stopFailed) {
            Text(
                stringResource(Res.string.events_watch_stop_error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun WatchChip(watch: EventWatchView, stopping: Boolean, onStop: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    // A paused watch is named, not claimed: nothing about it arrives until it resumes.
    val text = if (watch.pause == null) stringResource(Res.string.events_watching, watch.label) else watch.label
    val pause = watch.pause?.let { stringResource(it.label) }
    Row(
        modifier = Modifier
            .background(AdaptiveChipDefaults.overlayContainerColor(), CircleShape)
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (watch.pause == null) Icons.Outlined.Visibility else Icons.Outlined.Pause,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        Column(
            modifier = Modifier
                .widthIn(max = ChipTextMax)
                .padding(start = 8.dp)
                .then(if (watch.url != null) Modifier.clickable { uriHandler.openUri(watch.url) } else Modifier),
        ) {
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (pause != null) {
                Text(
                    pause,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        AdaptiveIconButton(onClick = onStop, enabled = !stopping) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(Res.string.cd_watch_stop, watch.label),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private val ChipTextMax = 220.dp

private val WatchPause.label
    get() = when (this) {
        WatchPause.SUBSCRIPTION_OFF -> Res.string.events_watch_paused_off
        WatchPause.WATCHING_OFF -> Res.string.events_watch_paused_watching
        WatchPause.UNBOUND -> Res.string.events_watch_paused_unbound
    }
