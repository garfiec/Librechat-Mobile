package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Opens an event automation's page (owned by schedules) by its id, from the card of an event it
 * started a turn for. Null when the user can't use event automations or no host is in scope; the card
 * then draws no link.
 */
val LocalOpenEventAutomation = staticCompositionLocalOf<((automationId: String) -> Unit)?> { null }
