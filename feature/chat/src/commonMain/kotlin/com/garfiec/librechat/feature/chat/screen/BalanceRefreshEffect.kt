package com.garfiec.librechat.feature.chat.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.garfiec.librechat.core.model.error.StreamErrorType
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState

/**
 * Tells the balance a turn settled: a reply stopped streaming, or the server refused a send for the
 * balance. Web reads the balance again after every turn, so the chip and the reset date follow it.
 */
@Composable
internal fun BalanceRefreshEffect(uiState: ChatUiState, onTurnSettled: () -> Unit) {
    val settled = rememberUpdatedState(onTurnSettled)
    val wasStreaming = remember { booleanArrayOf(false) }
    val streaming = uiState.isStreaming
    LaunchedEffect(streaming) {
        if (wasStreaming[0] && !streaming) settled.value()
        wasStreaming[0] = streaming
    }
    val refused = uiState.error?.startsWith(StreamErrorType.TOKEN_BALANCE.marker) == true
    LaunchedEffect(refused) { if (refused) settled.value() }
}
