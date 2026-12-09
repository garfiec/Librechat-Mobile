package com.garfiec.librechat.core.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent

actual fun Modifier.blockCharacterPaletteShortcut(): Modifier =
    onPreviewKeyEvent { it.key == Key.Spacebar && it.isCtrlPressed && it.isMetaPressed }
