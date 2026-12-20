package com.garfiec.librechat.core.ui.platform

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LifecycleStartEffect
import platform.UIKit.UIScreen

/** iOS keeps a set brightness after the app leaves, so the user's level is put back whenever the app stops. */
@Composable
actual fun FullScreenBrightness() {
    LifecycleStartEffect(Unit) {
        val screen = UIScreen.mainScreen
        val previous = screen.brightness
        screen.brightness = 1.0
        onStopOrDispose { screen.brightness = previous }
    }
}
