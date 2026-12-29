package com.garfiec.librechat.feature.chat.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.garfiec.librechat.core.ui.theme.chatColors
import com.garfiec.librechat.feature.chat.util.ComposerStyle

/** How the composer draws each [ComposerStyle], in the colors a sent message uses. */
@Composable
internal fun composerStyles(): Map<ComposerStyle, SpanStyle> {
    val link = chatColors().linkProse
    val code = MaterialTheme.colorScheme.surfaceContainerHighest
    return remember(link, code) {
        ComposerStyle.entries.associateWith { style ->
            when (style) {
                ComposerStyle.BOLD, ComposerStyle.HEADING -> SpanStyle(fontWeight = FontWeight.Bold)
                ComposerStyle.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
                ComposerStyle.BOLD_ITALIC -> SpanStyle(fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
                ComposerStyle.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                ComposerStyle.CODE -> SpanStyle(fontFamily = FontFamily.Monospace, background = code)
                ComposerStyle.LINK -> SpanStyle(color = link, textDecoration = TextDecoration.Underline)
            }
        }
    }
}
