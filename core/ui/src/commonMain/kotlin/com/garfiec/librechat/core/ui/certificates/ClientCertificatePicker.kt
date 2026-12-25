package com.garfiec.librechat.core.ui.certificates

import androidx.compose.runtime.Composable

/**
 * Returns a launcher that opens the OS client-certificate picker (Android's `KeyChain`) pre-filled
 * with [host] and [port], invoking [onPick] with the chosen alias (or null if cancelled). Returns
 * null on platforms without a system client-certificate picker (iOS, browser).
 */
@Composable
expect fun rememberSystemClientCertPicker(
    host: String?,
    port: Int,
    onPick: (alias: String?) -> Unit,
): (() -> Unit)?
