package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Whether [selectionMenuItems] does anything here; false leaves the actions to [SelectionActionBar]. */
internal expect val selectionMenuTakesItems: Boolean

/** Adds [actions] to the system selection menu of every text below this modifier; null adds nothing. */
@Composable
internal expect fun Modifier.selectionMenuItems(actions: SelectionActions?): Modifier
