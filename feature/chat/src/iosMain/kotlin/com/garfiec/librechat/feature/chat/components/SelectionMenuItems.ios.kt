package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Foundation's selection menu components reach no iOS menu while `isNewContextMenuEnabled` is off there. */
internal actual val selectionMenuTakesItems: Boolean = false

@Suppress("UnusedParameter")
@Composable
internal actual fun Modifier.selectionMenuItems(actions: SelectionActions?): Modifier = this
