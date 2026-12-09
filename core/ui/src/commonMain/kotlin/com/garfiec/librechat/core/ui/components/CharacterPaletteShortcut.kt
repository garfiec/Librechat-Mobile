package com.garfiec.librechat.core.ui.components

import androidx.compose.ui.Modifier

/**
 * Swallows Ctrl+⌘+Space before a text field sees it, on iOS only: Compose maps it to the character
 * palette there, whose iOS implementation throws (CMP-11234; drop this once a CMP release fixes it).
 * Keys reach only the focused window's composition, so the app root and each dialog and M3 sheet
 * window apply it.
 */
expect fun Modifier.blockCharacterPaletteShortcut(): Modifier
