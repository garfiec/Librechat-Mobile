package com.garfiec.librechat.core.ui.platform

import androidx.compose.runtime.Composable

interface ClipboardWriter {
    /** [sensitive] keeps [text] out of Android's clipboard preview; pass it for anything holding a secret. */
    fun copy(text: String, label: String, sensitive: Boolean = false)
}

/** The platform [ClipboardWriter], bound to the composition's context rather than a global one. */
@Composable
expect fun rememberClipboardWriter(): ClipboardWriter
