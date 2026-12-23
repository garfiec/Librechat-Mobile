package com.garfiec.librechat.core.ui.certificates

import androidx.compose.runtime.Composable

@Suppress("UNUSED_PARAMETER")
@Composable
actual fun rememberCertificateFilePicker(onPick: (ByteArray?) -> Unit): (() -> Unit)? = null
