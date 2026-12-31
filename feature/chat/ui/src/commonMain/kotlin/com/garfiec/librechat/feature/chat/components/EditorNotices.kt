package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import kotlinx.coroutines.delay

/** Something to know about the text in an editor. [more] is what it lists and offers below. */
internal class EditorNotice(val text: String, val isError: Boolean, val more: @Composable () -> Unit = {})

/** An [editor] below its [notices] and [header], which make room for the text when the keyboard leaves little. */
@Composable
internal fun EditorLayout(
    notices: List<EditorNotice>,
    isKeyboardUp: Boolean,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
    editor: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize().imePadding()) {
        // With the keyboard up on a small screen, a long notice leaves the text its half.
        val noticeHeight = maxHeight / 2
        // Where that would leave under three lines of text, only what must be seen stays: over the text
        // when a line and a half fit below, otherwise at its side.
        val line = with(LocalDensity.current) { codeTextStyle().lineHeight.toDp() }
        val isTight = isKeyboardUp && maxHeight < 96.dp + line * 6
        val isBeside = isTight && maxHeight < 8.dp + line * 2.5f && notices.isNotEmpty()
        val isStacked = maxWidth < 600.dp && maxHeight >= line * 5
        val half = maxWidth / 2
        Column(Modifier.fillMaxSize()) {
            if (isTight) {
                if (!isBeside) NoticeLines(notices, isStacked)
            } else {
                Column(Modifier.heightIn(max = noticeHeight).verticalScroll(rememberScrollState())) {
                    notices.forEach { Notice(it) }
                }
                header()
            }
            AdaptiveDivider()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.padding(end = if (isBeside) half else 0.dp)) { editor() }
                if (isBeside) Box(Modifier.align(Alignment.TopEnd).width(half)) { NoticeLines(notices, isStacked = false) }
            }
        }
    }
}

/** A line of each notice, which closes the keyboard when tapped, to make room for all it says and offers. */
@Composable
private fun NoticeLines(notices: List<EditorNotice>, isStacked: Boolean) {
    if (isStacked) {
        Column { notices.forEach { NoticeLine(it, Modifier.fillMaxWidth()) } }
    } else {
        Row { notices.forEach { NoticeLine(it, Modifier.weight(1f)) } }
    }
}

@Composable
private fun NoticeLine(notice: EditorNotice, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    Text(
        text = notice.text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (notice.isError) colors.onErrorContainer else colors.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.background(if (notice.isError) colors.errorContainer else colors.surfaceContainerHigh)
            .clickable(role = Role.Button) { focus.clearFocus() }
            .announced(notice.text)
            .padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun Notice(notice: EditorNotice) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .background(if (notice.isError) colors.errorContainer else colors.surfaceContainerHigh)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Text(
            text = notice.text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (notice.isError) colors.onErrorContainer else colors.onSurface,
            modifier = Modifier.announced(notice.text).padding(bottom = 8.dp),
        )
        notice.more()
    }
}

/**
 * Has [text], which this element shows, read out a moment after it appears. A save that ends brings its button
 * back too, and a screen reader that goes there cuts off anything it was told before.
 */
@Composable
private fun Modifier.announced(text: String): Modifier {
    var isLive by remember(text) { mutableStateOf(false) }
    LaunchedEffect(text) {
        delay(ANNOUNCED_AFTER_MS)
        isLive = true
    }
    if (!isLive) return this
    // The description is what changes for the reader, as the text is on screen already.
    return semantics {
        liveRegion = LiveRegionMode.Polite
        contentDescription = text
    }
}

private const val ANNOUNCED_AFTER_MS = 1000L

/** The buttons below a notice, on as many rows as they need. */
@Composable
internal fun EditorNoticeButtons(content: @Composable () -> Unit) =
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { content() }

@Composable
internal fun EditorNoticeButton(label: String, enabled: Boolean, onClick: () -> Unit) =
    AdaptiveTextButton(onClick = onClick, enabled = enabled) { Text(label) }
