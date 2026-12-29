package com.garfiec.librechat.core.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.garfiec.librechat.core.ui.glass.GlassConfirmationPopover
import com.garfiec.librechat.core.ui.glass.GlassPortal
import com.garfiec.librechat.core.ui.glass.LocalGlassSheetHost
import com.garfiec.librechat.core.ui.theme.isLiquidGlass

/**
 * Confirms a delete the user asked for from a row, a button or a menu, with [confirmLabel] in red.
 * Compose it as soon as they ask. [text] says what goes with it, and may hold an option.
 *
 * Material: an alert with [cancelLabel] beside it. Liquid Glass: a popover that opens from the touch
 * that asked, or that same alert when no touch did.
 *
 * For a choice that waits on the server before it closes, or one the user may not have meant to make
 * (discarding edits), use [AdaptiveAlertDialog].
 */
@Composable
fun AdaptiveConfirmation(
    title: String,
    confirmLabel: String,
    cancelLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    text: @Composable (() -> Unit)? = null,
) {
    val host = LocalGlassSheetHost.current.takeIf { isLiquidGlass && !LocalInSeparateWindow.current }
    val anchor = remember(host) { host?.recentTouch() }
    if (host != null && anchor != null) {
        GlassPortal(host) {
            GlassConfirmationPopover(anchor, title, confirmLabel, onConfirm, onDismiss, modifier, text)
        }
        return
    }
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = text,
        confirmButton = {
            AdaptiveTextButton(onClick = onConfirm) { Text(confirmLabel, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { AdaptiveTextButton(onClick = onDismiss) { Text(cancelLabel) } },
        modifier = modifier,
    )
}
