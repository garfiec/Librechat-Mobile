package com.garfiec.librechat.feature.chat.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.feature.chat.components.LocalFileNotice
import kotlinx.coroutines.launch

/**
 * Provides [LocalFileNotice] to an artifact viewer, which sits outside the chat screen's `ChatRoot`.
 * The message shows at the window's bottom, over [content], so a half-open sheet doesn't hide it.
 */
@Composable
internal fun ProvideFileNotice(content: @Composable () -> Unit) {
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
        Box(contentAlignment = Alignment.BottomCenter) {
            AdaptiveSnackbarHost(snackbarHostState, Modifier.windowInsetsPadding(WindowInsets.safeDrawing))
        }
    }
}
