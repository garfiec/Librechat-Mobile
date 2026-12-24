package com.garfiec.librechat.core.ui.certificates

import androidx.compose.runtime.Composable

@Composable
actual fun rememberSystemClientCertPicker(
    host: String?,
    port: Int,
    onPick: (alias: String?) -> Unit,
): (() -> Unit)? = null
