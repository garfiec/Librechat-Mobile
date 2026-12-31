package com.garfiec.librechat.core.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * A route whose screen offers the chats sidebar: the tablet shows it beside the screen, and a swipe opens
 * the phone's drawer. Any other route goes without it.
 */
interface SidebarRoute

/** [SidebarRoute] screens that need the window's whole width for a while. */
@Stable
class SidebarAsideRequests {
    private var count by mutableIntStateOf(0)

    /** Whether any screen asks for the sidebar to step aside now. */
    val requested: Boolean get() = count > 0

    internal fun add() {
        count++
    }

    internal fun remove() {
        count--
    }
}

/** Provided by the tablet layout; null where there is no sidebar to move. */
val LocalSidebarAsideRequests = staticCompositionLocalOf<SidebarAsideRequests?> { null }

/** Asks the tablet sidebar to step aside while [active] and this call is composed. */
@Composable
fun RequestSidebarAside(active: Boolean) {
    val requests = LocalSidebarAsideRequests.current ?: return
    DisposableEffect(requests, active) {
        if (active) requests.add()
        onDispose { if (active) requests.remove() }
    }
}
