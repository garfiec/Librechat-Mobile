package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.compositionLocalOf

/**
 * Whether activity groups start collapsed into one row (Settings → Chat → "Collapse actions by
 * default"). Read by [ActivityGroup] until the user toggles a group by hand.
 */
val LocalCollapseActionsByDefault = compositionLocalOf { true }
