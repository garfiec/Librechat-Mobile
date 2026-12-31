package com.garfiec.librechat.shared.navigation

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.core.ui.navigation.SidebarRoute
import com.garfiec.librechat.feature.auth.navigation.AuthRoute
import com.garfiec.librechat.feature.auth.navigation.Login
import com.garfiec.librechat.feature.auth.navigation.ServerUrl
import com.garfiec.librechat.feature.auth.navigation.Terms
import com.garfiec.librechat.feature.auth.navigation.TwoFactorSetup
import com.garfiec.librechat.feature.auth.navigation.isAddAccountFlowRoute
import com.garfiec.librechat.feature.chat.navigation.ArtifactEditor
import com.garfiec.librechat.feature.chat.navigation.Chat
import com.garfiec.librechat.feature.chat.navigation.LibraryArtifactEditor
import com.garfiec.librechat.feature.chat.navigation.LibraryArtifactViewer
import com.garfiec.librechat.feature.chat.navigation.NewChat
import com.garfiec.librechat.feature.chat.navigation.PublicArtifact
import com.garfiec.librechat.feature.chat.navigation.SharedChat
import com.garfiec.librechat.feature.chat.navigation.isPlainLanding
import com.garfiec.librechat.feature.conversations.navigation.Search
import com.garfiec.librechat.feature.settings.navigation.ProviderKeys
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Encapsulates all back stack mutations for Nav 3 navigation.
 * Follows UDF: UI events → Navigator → back stack state → NavDisplay recomposition.
 *
 * [onScreenChange] runs, synchronously, after any call that leaves a different entry on top. The
 * host drops focus and the keyboard there: a field outside NavDisplay (the drawer's search, which
 * the closed drawer keeps composed) or on the outgoing screen would otherwise keep the keyboard up
 * over a screen with no field. It runs before the new screen composes, so a screen that focuses
 * its own field on entry still gets the keyboard.
 */
class Navigator(
    val backStack: NavBackStack<NavKey>,
    private val onScreenChange: () -> Unit = {},
) {

    private val _reopened =
        MutableSharedFlow<NavKey>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** A route a link asked for while it was already on top, which the screen there may read as "reload". */
    val reopened: SharedFlow<NavKey> = _reopened.asSharedFlow()

    fun reopen(route: NavKey) {
        _reopened.tryEmit(route)
    }

    val currentRoute: NavKey? get() = backStack.lastOrNull()

    // Terms is an AuthRoute but sits over a signed-in stack, not in the sign-in flow: counted here,
    // a hard expiry while it is open would leave the user on it over a dead session.
    val isInAuthFlow: Boolean get() = currentRoute.let { it is AuthRoute && it !is Terms }

    val offersSidebar: Boolean get() = currentRoute is SidebarRoute

    private inline fun changing(mutation: () -> Unit) {
        val top = backStack.lastOrNull()
        mutation()
        if (backStack.lastOrNull() != top) onScreenChange()
    }

    /**
     * Navigate forward to a route. A no-op when [route] is already on top: a second tap that lands
     * before the first push has animated in would stack a copy, and equal keys share one ViewModel,
     * so the copy is only an extra Back. A copy deeper in the stack is left alone, except an editor of
     * the same library artifact or message: two would each keep their own text as its one draft, so the
     * new one takes over from what the first has stored. Text that the device wouldn't store goes with the first.
     */
    fun navigate(route: NavKey) = changing {
        if (backStack.lastOrNull() != route) {
            when (route) {
                is LibraryArtifactEditor ->
                    backStack.removeAll { it is LibraryArtifactEditor && it.code.artifactId == route.code.artifactId }
                is ArtifactEditor -> backStack.removeAll { it is ArtifactEditor && it.messageId == route.messageId }
            }
            backStack.add(route)
        }
    }

    /** Pop the top entry. Safe on empty stacks. */
    fun goBack() = changing {
        backStack.removeLastOrNull()
    }

    /**
     * Removes every copy of [route] wherever it sits, for a screen that closes itself. Unlike [goBack]
     * it can't pop a different screen when [route] isn't on top, e.g. while predictive back draws it
     * underneath. Equal keys share one ViewModel, so a copy left behind would be just as closed.
     * Never empties the stack.
     */
    fun remove(route: NavKey) = changing {
        if (backStack.any { it != route }) backStack.removeAll { it == route }
    }

    /**
     * Swap [route] for [replacement] so back skips [route], but only while [route] is the top entry:
     * a screen that hands itself over once a request finishes can't drop a different screen when the
     * user has already left it and the result lands during its exit animation.
     */
    fun replace(route: NavKey, replacement: NavKey) = changing {
        if (backStack.lastOrNull() == route) {
            backStack.removeLastOrNull()
            backStack.add(replacement)
        }
    }

    /** Pop while [predicate] holds for the top entry. Never pops the last one. */
    fun popWhile(predicate: (NavKey) -> Boolean) = changing {
        while (backStack.size > 1 && predicate(backStack.last())) {
            backStack.removeLastOrNull()
        }
    }

    /**
     * Goes from [route] back to the chat it was opened from, right beneath it. False, with nothing
     * changed, when [route] is no longer on top, as after a second tap.
     */
    fun returnToChat(route: NavKey): Boolean {
        val beneath = backStack.getOrNull(backStack.lastIndex - 1)
        if (currentRoute != route || !beneath.isChat) return false
        goBack()
        return true
    }

    /** Opens a library artifact, which can go back to the chat when one is on top. */
    fun navigateToLibraryArtifact(artifactId: String, version: Int?) =
        navigate(LibraryArtifactViewer(artifactId, version, fromChat = currentRoute.isChat))

    private val NavKey?.isChat: Boolean get() = this is Chat || this is NewChat

    /**
     * Handles the Search shortcut (Ctrl+Shift+F, or ⌘+Shift+F on a Mac keyboard). Returns whether the
     * event was consumed. Not offered while signing in: there is no account to search.
     */
    fun openSearchOnShortcut(event: KeyEvent): Boolean {
        val shortcut = event.type == KeyEventType.KeyDown && event.key == Key.F && event.isShiftPressed &&
            (event.isCtrlPressed || event.isMetaPressed)
        return shortcut && openSearchFromShortcut()
    }

    /** The Search shortcut, from a platform host that matched the key itself (see [AppShortcuts]). */
    fun openSearchFromShortcut(): Boolean {
        if (isInAuthFlow) return false
        // Already on Search: keep what's typed there rather than replacing it with an empty screen.
        if (backStack.lastOrNull() !is Search) navigateToSearch("")
        return true
    }

    /** Open the Search screen with [query]; an open Search screen is replaced rather than stacked. */
    fun navigateToSearch(query: String) = changing {
        if (backStack.lastOrNull() is Search) backStack.removeLastOrNull()
        backStack.add(Search(query))
    }

    /** Navigate to a chat, replacing any current chat on the stack. [isTemporary] marks a
     *  temporary chat so a restored Chat(id) entry stays temp-aware and never persists
     *  the server-hidden conversation to Room — see [Chat.isTemporary]. A project-scoped landing
     *  is replaced too, so Back from the chat it started returns to the project. */
    fun navigateToChat(conversationId: String, isTemporary: Boolean = false) = changing {
        val top = backStack.lastOrNull()
        if (top is Chat || (top is NewChat && !top.isPlainLanding)) {
            backStack.removeLastOrNull()
        }
        backStack.add(Chat(conversationId, isTemporary))
    }

    /**
     * The chat a landing on top just started. That landing has been reset for the next new chat, so
     * one carrying an agent or model is swapped for a bare landing: its key must stop naming them.
     */
    fun navigateToStartedChat(conversationId: String, isTemporary: Boolean = false) = changing {
        val top = backStack.lastOrNull()
        if (top is NewChat && top.isPlainLanding) {
            val bare = top.copy(agentId = null, endpoint = null, model = null, spec = null)
            if (bare != top) backStack[backStack.lastIndex] = bare
        } else if (top is Chat || top is NewChat) {
            backStack.removeLastOrNull()
        }
        backStack.add(Chat(conversationId, isTemporary))
    }

    /**
     * A new chat filed into [projectId], pushed over the current screen so Back returns there (the
     * project page, say). A chat or another project's landing on top is replaced, as [navigateToChat]
     * replaces one, so chats never stack; the same project's landing is kept.
     */
    fun navigateToNewChatInProject(projectId: String, projectName: String) = changing {
        val top = backStack.lastOrNull()
        if (top is NewChat && top.chatProjectId == projectId) return@changing
        if (top is Chat || (top is NewChat && !top.isPlainLanding)) backStack.removeLastOrNull()
        // The same project's landing further down would share this one's key, and with it its
        // ViewModel: move it up rather than holding two.
        backStack.removeAll { it is NewChat && it.chatProjectId == projectId }
        backStack.add(NewChat(chatProjectId = projectId, chatProjectName = projectName))
    }

    /**
     * Opens [conversationId] at [messageId] with [query] highlighted (a search hit), at a match in the
     * reasoning when [inReasoning]. Replaces a chat on top like [navigateToChat]; a Search screen
     * beneath stays, so back returns to the results.
     */
    fun navigateToMessage(conversationId: String, messageId: String, query: String, inReasoning: Boolean = false) {
        changing {
            // Replaces what navigateToChat replaces, so both ways of opening a chat leave one back stack.
            val top = backStack.lastOrNull()
            if (top is Chat || (top is NewChat && !top.isPlainLanding)) {
                backStack.removeLastOrNull()
            }
            backStack.add(
                Chat(
                    conversationId,
                    targetMessageId = messageId,
                    highlightQuery = query.ifBlank { null },
                    targetInReasoning = inReasoning,
                ),
            )
        }
    }

    /**
     * Opens the shared-chat viewer on [shareId], over the current screen. A second tap on the same
     * link adds nothing.
     */
    fun navigateToSharedChat(shareId: String) = changing {
        val route = SharedChat(shareId)
        if (backStack.lastOrNull() != route) backStack.add(route)
    }

    /** Opens what a shared link on the active server leads to: a chat, or an artifact by its public link. */
    fun navigateToSharedLink(link: SharedLinkRoute.Open) {
        if (!link.isArtifact) return navigateToSharedChat(link.shareId)
        changing {
            val route = PublicArtifact(link.shareId)
            if (backStack.lastOrNull() != route) backStack.add(route)
        }
    }

    /**
     * Navigate to Provider API Keys with optional auto-open dialog. Dedupes when the
     * top of the stack is already [ProviderKeys]: no-op when the route is identical,
     * otherwise replace so the dialog refreshes for a different endpoint.
     *
     * [returnAfterSave] is set by chat's "set a key" paths, so a successful save or revoke pops
     * back to the chat instead of leaving the user on the list.
     */
    fun navigateToProviderKeys(endpointName: String?, returnAfterSave: Boolean = false) = changing {
        val route = ProviderKeys(pendingDialogEndpoint = endpointName, returnAfterSave = returnAfterSave)
        val top = backStack.lastOrNull()
        if (top is ProviderKeys) {
            if (top == route) return@changing
            backStack.removeLastOrNull()
        }
        backStack.add(route)
    }

    /**
     * New chat (the sidebar's, the chat rail's): the plain landing, unless it is already on top. A
     * project's landing is not the plain one, so New chat still leaves it.
     */
    fun navigateToNewChat() {
        if ((currentRoute as? NewChat)?.isPlainLanding != true) navigateToTopLevel(NewChat())
    }

    /** Navigate to a top-level destination, popping to root first. Dedupes by VALUE
     *  (not class) so a payload-carrying route replaces a same-class root that differs:
     *  e.g. NewChat("agent_X") must replace the bare landing NewChat() so the agent id
     *  actually reaches the chat — a class-only check silently dropped it. Re-selecting
     *  an identical route (data-object tabs, or NewChat()→NewChat()) still no-ops. */
    fun navigateToTopLevel(route: NavKey) = changing {
        while (backStack.size > 1) {
            backStack.removeLastOrNull()
        }
        if (!backStack.lastOrNull().isSameTopLevel(route)) {
            backStack.removeLastOrNull()
            backStack.add(route)
        }
    }

    /**
     * Value equality, except that an UNSCOPED [NewChat] matches the landing on top whatever account
     * it is scoped to. Every New chat caller passes a bare NewChat(), while the landing an account
     * flip leaves is scoped ([NewChat.accountScope]); read as different routes, a New chat tap right
     * after a flip replaced the landing — a new ViewModel, and the model just picked was lost. The
     * scope only exists to make the FLIP a different entry ([navigateToChat]); within one account
     * the landing is the landing. A payload (agent, endpoint, model) still differs and replaces it.
     */
    private fun NavKey?.isSameTopLevel(route: NavKey): Boolean {
        if (this == route) return true
        return this is NewChat && route is NewChat && route.accountScope == null &&
            copy(accountScope = null) == route
    }

    /**
     * Clear back stack and navigate to auth (session expiry / logout).
     *
     * No-ops when already in the auth flow, matching the dedupe its siblings above do. A dead session
     * is reported by more than one caller (a cold start fans out several requests and each 401 settles
     * independently), and a straggler landing after the user has moved on to Login/Register/2FA would
     * otherwise reset them to [ServerUrl] and discard what they had typed.
     */
    fun navigateToAuth() {
        // An add-account flow is not "already at the destination": it belongs to the session that
        // just ended, and the nav host cancels the pending add by watching those routes leave the
        // stack — so skipping the reset there would strand the flow with a dead parent session.
        if (isInAuthFlow && backStack.none { it.isAddAccountFlowRoute }) return
        changing {
            backStack.clear()
            backStack.add(ServerUrl)
        }
    }

    /**
     * Sign-in for the account still bound (expired, or signed out for 2FA setup): [Login] over
     * [ServerUrl], as backing out of setup leaves it. Reported more than once (the startup route, then
     * each 401 of a cold start), so it leaves the auth flow alone once the user is past the bare server
     * screen, and, like [navigateToAuth], resets an add-account flow that belongs to the ended session.
     */
    fun navigateToSignIn() {
        val pastServerScreen = backStack.size > 1 || currentRoute != ServerUrl
        if (isInAuthFlow && pastServerScreen && backStack.none { it.isAddAccountFlowRoute }) return
        changing {
            backStack.clear()
            backStack.add(ServerUrl)
            backStack.add(Login)
        }
    }

    /**
     * Required 2FA setup (v0.8.9-rc1) for an account whose session the server just ended for it.
     * Sign-in sits underneath, so backing out — or a setup credential that expires — lands where the
     * user can start over. Replaces the whole stack, like [navigateToAuth]: the signed-in routes
     * belong to a session that no longer exists.
     */
    fun navigateToTwoFactorSetup(tempToken: String) = changing {
        backStack.clear()
        backStack.add(ServerUrl)
        backStack.add(Login)
        backStack.add(TwoFactorSetup(tempToken))
    }

    /**
     * The terms screen over whatever the user is on, when the server requires acceptance. Not over
     * the sign-in flow (there is no session to accept for yet; the shell calls again once the flow is
     * left), and not twice, even when something has been pushed over an open one.
     */
    fun showTerms() {
        if (isInAuthFlow || backStack.any { it is Terms }) return
        navigate(Terms)
    }

    /**
     * Clear back stack and navigate to chat (auth complete, account flip). [accountScope] is the now
     * active account: it makes the landing a different entry from the one the stack held before, so
     * a flip discards the outgoing account's retained landing ViewModel instead of reusing it. See
     * [NewChat.accountScope].
     */
    fun navigateToChat(accountScope: String? = null) = changing {
        backStack.clear()
        backStack.add(NewChat(accountScope = accountScope))
    }
}
