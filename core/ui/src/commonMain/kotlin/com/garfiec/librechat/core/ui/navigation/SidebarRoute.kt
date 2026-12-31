package com.garfiec.librechat.core.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
    private var required by mutableIntStateOf(0)
    private var recallable by mutableIntStateOf(0)
    private var recalled by mutableStateOf(false)

    /** Whether the sidebar steps aside now. */
    val requested: Boolean get() = required > 0 || (recallable > 0 && !recalled)

    /** Whether the sidebar is aside but has room to come back. */
    val canRecall: Boolean get() = requested && required == 0

    /** Brings the sidebar back until the screen stops asking; false when it isn't aside or has no room. */
    fun recall(): Boolean {
        if (!canRecall) return false
        recalled = true
        return true
    }

    internal fun add(canRecall: Boolean) {
        if (canRecall) recallable++ else required++
    }

    internal fun remove(canRecall: Boolean) {
        if (canRecall) recallable-- else required--
        if (recallable == 0) recalled = false
    }
}

/** Provided by the tablet layout; null where there is no sidebar to move. */
val LocalSidebarAsideRequests = staticCompositionLocalOf<SidebarAsideRequests?> { null }

/**
 * Asks the tablet sidebar to step aside while [active] and this call is composed. With [canRecall] the
 * menu button still brings it back.
 */
@Composable
fun RequestSidebarAside(active: Boolean, canRecall: Boolean = false) {
    val requests = LocalSidebarAsideRequests.current ?: return
    DisposableEffect(requests, active, canRecall) {
        if (active) requests.add(canRecall)
        onDispose { if (active) requests.remove(canRecall) }
    }
}
