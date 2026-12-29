package com.garfiec.librechat.shared.navigation

import androidx.compose.runtime.Composable

/** Gives `:core:ui`'s web views the app's TLS settings (`LocalWebViewTls`). */
@Composable
internal expect fun ProvideWebViewTls(content: @Composable () -> Unit)
