package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.feature.chat.navigation.ShownChatSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Follows the reply of a chat whose screen stopped only because a library artifact opened over it: the
 * open artifact hears of its new versions, and answers the agent about them, through the chat's stream.
 * The stopped screen reports nothing more, so this calls [onAttach] and [onDetach] in its place.
 */
internal class CoveredChatDelegate(
    private val scope: CoroutineScope,
    private val shownChat: ShownChatSignal,
    private val foreground: ForegroundSignal,
    private val onAttach: () -> Unit,
    private val onDetach: () -> Unit,
) {
    private var following: Job? = null

    /** From the screen's stop under an artifact to its return, also while the app is in the background. */
    val isCovered: Boolean get() = following != null

    /** False when something else stopped the chat, which the caller then detaches itself. */
    fun onStop(): Boolean {
        onResume()
        val covered = shownChat.shown.value?.takeIf { it.isCovered } ?: return false
        following = scope.launch {
            combine(shownChat.shown, foreground.isForeground) { shown, isForeground ->
                isForeground && shown?.route == covered.route
            }.distinctUntilChanged().collect { isShown -> if (isShown) onAttach() else onDetach() }
        }
        return true
    }

    /** The chat's own screen is back and speaks for itself. */
    fun onResume() {
        following?.cancel()
        following = null
    }
}
