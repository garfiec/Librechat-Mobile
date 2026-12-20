package com.garfiec.librechat.feature.chat.screen

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.message_deleted
import com.garfiec.librechat.feature.chat.viewmodel.PendingMessageDeletion
import org.jetbrains.compose.resources.getString

/**
 * "Message deleted" with Undo while [pending] waits. The DELETE goes out when the snackbar closes
 * without Undo, and also when the screen leaves composition with it up ([onCommit] in `finally`).
 */
@Composable
fun MessageDeletionSnackbarEffect(
    pending: PendingMessageDeletion?,
    snackbarHostState: SnackbarHostState,
    onUndo: (id: Long) -> Unit,
    onCommit: (id: Long) -> Unit,
) {
    val currentUndo by rememberUpdatedState(onUndo)
    val currentCommit by rememberUpdatedState(onCommit)
    // Keyed off once the DELETE is out, so a commit started elsewhere (a send) takes the snackbar down.
    LaunchedEffect(pending?.takeUnless { it.committing }?.id) {
        val waiting = pending?.takeUnless { it.committing } ?: return@LaunchedEffect
        var undone = false
        try {
            if (snackbarHostState.showUndo(getString(Res.string.message_deleted))) {
                undone = true
                currentUndo(waiting.id)
            }
        } finally {
            if (!undone) currentCommit(waiting.id)
        }
    }
}
