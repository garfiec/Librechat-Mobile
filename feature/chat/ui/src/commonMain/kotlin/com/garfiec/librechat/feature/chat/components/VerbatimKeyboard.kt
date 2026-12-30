package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.Composable

/**
 * Asks the keyboard of the text field in [content] for no suggestions, beyond what its `KeyboardOptions`
 * can say: with autocorrect only left out, Android keyboards still correct what is typed.
 */
@Composable
internal expect fun VerbatimKeyboard(content: @Composable () -> Unit)
