package com.garfiec.librechat.feature.chat.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The chat at [route], on top or [isCovered] by nothing but library artifacts opened over it. */
data class ShownChat(val route: NavKey, val isCovered: Boolean)

/**
 * The chat of the screen on top, null on a screen without one. A covered chat's own screen is stopped
 * and no longer composed, so its ViewModel can't tell from there whether its artifact is still up.
 */
class ShownChatSignal {

    private val _shown = MutableStateFlow<ShownChat?>(null)

    val shown: StateFlow<ShownChat?> = _shown.asStateFlow()

    fun set(backStack: List<NavKey>) {
        val top = backStack.indexOfLast { !it.isLibraryArtifact }
        _shown.value = backStack.getOrNull(top)
            ?.takeIf { it is Chat || it is NewChat }
            ?.let { ShownChat(it, isCovered = top < backStack.lastIndex) }
    }

    private val NavKey.isLibraryArtifact: Boolean
        get() = this is LibraryArtifactViewer || this is LibraryArtifactCode || this is LibraryArtifactEditor
}
