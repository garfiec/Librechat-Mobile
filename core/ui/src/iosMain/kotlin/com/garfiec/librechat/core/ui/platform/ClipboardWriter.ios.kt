package com.garfiec.librechat.core.ui.platform

import androidx.compose.runtime.Composable
import platform.UIKit.UIPasteboard

private object IosClipboardWriter : ClipboardWriter {
    override fun copy(text: String, label: String, sensitive: Boolean) {
        UIPasteboard.generalPasteboard.string = text
    }
}

@Composable
actual fun rememberClipboardWriter(): ClipboardWriter = IosClipboardWriter
