package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.Composable

@Composable
internal actual fun VerbatimKeyboard(content: @Composable () -> Unit) = content()
