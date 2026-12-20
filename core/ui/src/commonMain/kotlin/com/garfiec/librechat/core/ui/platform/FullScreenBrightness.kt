package com.garfiec.librechat.core.ui.platform

import androidx.compose.runtime.Composable

/** Raises the screen to full brightness while in composition, and gives the user's level back after. */
@Composable
expect fun FullScreenBrightness()
