package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.action_undo
import com.garfiec.librechat.feature.chat.resources.message_deleted
import org.jetbrains.compose.resources.stringResource

/**
 * Where a message waiting to be deleted was: under the row of [afterMessageId], or at the top of the
 * thread when null (the deleted message had no parent on the path). [onUndo] takes the deletion's id.
 */
@Immutable
data class DeletedMessagePlaceholder(
    val id: Long,
    val afterMessageId: String?,
    val onUndo: (id: Long) -> Unit,
)

/** "Message deleted" with Undo, drawn in the thread while the deletion's snackbar is up. */
@Composable
fun DeletedMessagePlaceholderRow(placeholder: DeletedMessagePlaceholder, modifier: Modifier = Modifier) {
    Row(modifier = modifier.height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .width(2.dp)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.outlineVariant),
        )
        Text(
            text = stringResource(Res.string.message_deleted),
            style = MaterialTheme.typography.bodySmall,
            fontStyle = FontStyle.Italic,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp).weight(1f, fill = false),
        )
        AdaptiveTextButton(onClick = { placeholder.onUndo(placeholder.id) }) {
            Text(stringResource(Res.string.action_undo))
        }
    }
}
