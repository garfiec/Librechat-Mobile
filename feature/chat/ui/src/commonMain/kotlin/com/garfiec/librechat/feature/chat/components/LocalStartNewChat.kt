package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.compositionLocalOf

/**
 * Starts a new chat, as the drawer's New chat does, for errors that leave the open chat with nowhere
 * to go. Provided by `ChatScreenContent`; null (no button) in the shared-chat viewer.
 */
val LocalStartNewChat = compositionLocalOf<(() -> Unit)?> { null }
