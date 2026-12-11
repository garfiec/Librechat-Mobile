package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.staticCompositionLocalOf
import com.garfiec.librechat.feature.chat.viewmodel.FollowedSubagentThread

/**
 * Opens a child thread whole in the screen's panel: a sheet over the chat, or a pane beside it on a
 * wide window. Null where the screen has no panel, which keeps the bounded thread view.
 */
val LocalOpenSubagentThreadPanel = staticCompositionLocalOf<((FollowedSubagentThread) -> Unit)?> { null }
