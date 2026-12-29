package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.exhibit_untitled
import com.garfiec.librechat.feature.chat.resources.live_access
import com.garfiec.librechat.feature.chat.resources.live_check_again
import com.garfiec.librechat.feature.chat.resources.live_connect
import com.garfiec.librechat.feature.chat.resources.live_line_busy
import com.garfiec.librechat.feature.chat.resources.live_line_checking
import com.garfiec.librechat.feature.chat.resources.live_line_company
import com.garfiec.librechat.feature.chat.resources.live_line_connect
import com.garfiec.librechat.feature.chat.resources.live_line_declined
import com.garfiec.librechat.feature.chat.resources.live_line_failed
import com.garfiec.librechat.feature.chat.resources.live_line_foreign
import com.garfiec.librechat.feature.chat.resources.live_line_idle
import com.garfiec.librechat.feature.chat.resources.live_line_missing
import com.garfiec.librechat.feature.chat.resources.live_line_off
import com.garfiec.librechat.feature.chat.resources.live_line_read
import com.garfiec.librechat.feature.chat.resources.live_line_recent
import com.garfiec.librechat.feature.chat.resources.live_line_unproven
import com.garfiec.librechat.feature.chat.resources.live_line_waiting
import com.garfiec.librechat.feature.chat.resources.live_refresh
import com.garfiec.librechat.feature.chat.resources.live_sign_in
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** What the user can do about a page's live data. Each takes the [LiveReaderRow.key] it is for. */
class LiveDataActions(
    val onRefresh: () -> Unit = {},
    val onRemedy: (LiveRemedy) -> Unit = {},
    val onReview: (reader: String) -> Unit = {},
    val onAllow: (reader: String, names: List<String>) -> Unit = { _, _ -> },
    val onWithdraw: (reader: String) -> Unit = {},
    val onDismiss: (reader: String) -> Unit = {},
)

/** Below a page that reads live data: how that goes, and the ways to refresh it and to see and take back what may be read. */
@Composable
fun LiveDataBar(state: LiveDataUi, actions: LiveDataActions, modifier: Modifier = Modifier) {
    val remedy = state.remedy
    Column(modifier.fillMaxWidth()) {
        AdaptiveDivider()
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToneIcon(state.tone)
            Text(
                text = state.text(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f).padding(8.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (remedy == null) AccessAndRefresh(state, actions)
        }
        // On a line of their own: beside three buttons nothing is left for the text at a large font.
        if (remedy != null) {
            Row(
                Modifier.fillMaxWidth().padding(end = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AdaptiveTextButton(onClick = { actions.onRemedy(remedy) }) { Text(stringResource(remedy.label())) }
                AccessAndRefresh(state, actions)
            }
        }
    }
}

@Composable
private fun RowScope.AccessAndRefresh(state: LiveDataUi, actions: LiveDataActions) {
    AccessButton(state.readers, actions.onReview)
    if (state.canRefresh) {
        AdaptiveIconButton(onClick = actions.onRefresh) {
            Icon(Icons.Default.Refresh, contentDescription = stringResource(Res.string.live_refresh))
        }
    }
}

@Composable
private fun ToneIcon(tone: LiveTone) {
    if (tone == LiveTone.BUSY) {
        AdaptiveCircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        return
    }
    Icon(
        imageVector = if (tone == LiveTone.WARNING) Icons.Outlined.WarningAmber else Icons.Outlined.Bolt,
        contentDescription = null,
        tint = if (tone == LiveTone.WARNING) statusColors().warning else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(16.dp),
    )
}

/** Of the only artifact at once, else from a list. */
@Composable
private fun AccessButton(readers: List<LiveReaderRow>, onReview: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AdaptiveTextButton(onClick = { readers.singleOrNull()?.let { onReview(it.key) } ?: run { open = true } }) {
            Text(stringResource(Res.string.live_access))
        }
        AdaptiveDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            readers.forEach { reader ->
                AdaptiveDropdownMenuItem(
                    text = { Text(reader.title ?: stringResource(Res.string.exhibit_untitled)) },
                    onClick = {
                        open = false
                        onReview(reader.key)
                    },
                )
            }
        }
    }
}

@Composable
private fun LiveDataUi.text(): String = when (line) {
    LiveLine.OFF -> stringResource(Res.string.live_line_off)
    LiveLine.FOREIGN -> stringResource(Res.string.live_line_foreign)
    LiveLine.CHECKING -> stringResource(Res.string.live_line_checking)
    LiveLine.UNPROVEN -> stringResource(Res.string.live_line_unproven)
    LiveLine.WAITING -> stringResource(Res.string.live_line_waiting)
    LiveLine.COMPANY -> stringResource(Res.string.live_line_company)
    LiveLine.CONNECT -> stringResource(Res.string.live_line_connect, subject.orEmpty())
    LiveLine.MISSING -> stringResource(Res.string.live_line_missing)
    LiveLine.DECLINED -> stringResource(Res.string.live_line_declined)
    LiveLine.BUSY -> stringResource(Res.string.live_line_busy)
    LiveLine.FAILED -> stringResource(Res.string.live_line_failed, subject.orEmpty())
    LiveLine.IDLE -> stringResource(Res.string.live_line_idle)
    LiveLine.READ -> {
        val format = LocalDateTimeFormat.current
        val time = remember(readAt, format) {
            format.format(Instant.fromEpochMilliseconds(readAt ?: 0), format.patterns.time)
        }
        stringResource(Res.string.live_line_read, time)
    }
    LiveLine.RECENT -> stringResource(Res.string.live_line_recent)
}

private fun LiveRemedy.label() = when (this) {
    LiveRemedy.CHECK_AGAIN -> Res.string.live_check_again
    LiveRemedy.SIGN_IN -> Res.string.live_sign_in
    LiveRemedy.CONNECT -> Res.string.live_connect
}
