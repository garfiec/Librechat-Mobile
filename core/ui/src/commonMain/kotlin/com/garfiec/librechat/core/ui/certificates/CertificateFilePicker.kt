package com.garfiec.librechat.core.ui.certificates

import androidx.compose.runtime.Composable

/**
 * Opens the system file picker for a certificate file and hands over its bytes, or null when it
 * couldn't be read. Returns null where no picker exists (the browser demo). A cancelled pick reports
 * nothing.
 */
@Composable
expect fun rememberCertificateFilePicker(onPick: (ByteArray?) -> Unit): (() -> Unit)?
