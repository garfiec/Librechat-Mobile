package com.garfiec.librechat.feature.chat.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.feature.chat.components.LocalFileNotice
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactViewerHandoff
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.artifact_edit_not_finished
import com.garfiec.librechat.feature.chat.resources.artifact_edit_not_finished_lost
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.koin.compose.koinInject

/**
 * Provides [LocalFileNotice] to an artifact viewer, which sits outside the chat screen's `ChatRoot`.
 * The message shows at the window's bottom, over [content], so a half-open sheet doesn't hide it.
 * It also tells of an artifact in the chat [conversationId] whose save failed after its editor closed.
 */
@Composable
internal fun ProvideFileNotice(conversationId: String? = null, content: @Composable () -> Unit) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val show: (String) -> Unit = remember(snackbarHostState, scope) {
        { message ->
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message)
            }
        }
    }
    Box(propagateMinConstraints = true) {
        CompositionLocalProvider(LocalFileNotice provides show, content = content)
        if (conversationId != null) UnsavedEditNotice(conversationId, show)
        Box(contentAlignment = Alignment.BottomCenter) {
            AdaptiveSnackbarHost(snackbarHostState, Modifier.windowInsetsPadding(WindowInsets.safeDrawing))
        }
    }
}

@Composable
private fun UnsavedEditNotice(conversationId: String, show: (String) -> Unit) {
    val handoff = koinInject<ArtifactViewerHandoff>()
    val currentShow by rememberUpdatedState(show)
    val unsaved = handoff.unsavedIn(conversationId) ?: return
    LaunchedEffect(unsaved) {
        val message = getString(
            if (unsaved.isKept) Res.string.artifact_edit_not_finished else Res.string.artifact_edit_not_finished_lost,
        )
        handoff.unsaved = null
        currentShow(message)
    }
}
