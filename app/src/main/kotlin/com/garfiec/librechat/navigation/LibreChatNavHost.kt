package com.garfiec.librechat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.feature.chat.ShareIntentConsumer
import com.garfiec.librechat.feature.chat.SharedContent
import com.garfiec.librechat.feature.chat.navigation.Chat
import com.garfiec.librechat.feature.chat.navigation.NewChat
import com.garfiec.librechat.feature.chat.navigation.isPlainLanding
import com.garfiec.librechat.shared.navigation.NavHostViewModel
import com.garfiec.librechat.shared.navigation.Navigator
import com.garfiec.librechat.shared.navigation.SharedLinkRoute
import com.garfiec.librechat.shared.navigation.WindowLayout
import com.garfiec.librechat.shared.navigation.LibreChatNavHost as SharedLibreChatNavHost

/**
 * Android-specific entry point that wraps the shared [SharedLibreChatNavHost]
 * with share intent support; the layout is [WindowLayout], as on iOS. Deep links are placed by the shared host.
 */
@Composable
fun LibreChatNavHost(
    modifier: Modifier = Modifier,
    /** Shared-in text that is exactly one `/share/` link; see [routeSharedInLink]. */
    sharedLinkText: String? = null,
    onSharedLinkConsume: () -> Unit = {},
    appLocaleTag: String? = null,
) {
    SharedLibreChatNavHost(
        modifier = modifier,
        appLocaleTag = appLocaleTag,
    ) { navigator, navHostViewModel, mod ->
        val currentOnSharedLinkConsume by rememberUpdatedState(onSharedLinkConsume)
        LaunchedEffect(sharedLinkText) {
            val text = sharedLinkText ?: return@LaunchedEffect
            routeSharedInLink(text, navigator, navHostViewModel)
            currentOnSharedLinkConsume()
        }

        // Handle share intent. This is the only place that knows both that a share is waiting and
        // which chat is on screen, so it owns addressing it: the share is delivered to exactly that
        // chat's composer instead of being offered to every live ChatViewModel, where the landing
        // one sitting in the back stack would often claim it first. Driven off the consumer's own
        // state rather than an activity-held trigger so a recreation mid-warm-up can't strand it.
        val accountState by navHostViewModel.accountState.collectAsStateWithLifecycle()
        val deepLinkSwitchCancelled by navHostViewModel.deepLinkSwitchCancelled.collectAsStateWithLifecycle()
        val pendingShare by ShareIntentConsumer.undelivered.collectAsStateWithLifecycle()
        var awaitingDirectShareSwitch by remember { mutableStateOf(false) }
        var seenSwitchCancel by remember { mutableStateOf(deepLinkSwitchCancelled) }
        LaunchedEffect(deepLinkSwitchCancelled) {
            if (deepLinkSwitchCancelled != seenSwitchCancel) {
                seenSwitchCancel = deepLinkSwitchCancelled
                if (awaitingDirectShareSwitch) {
                    awaitingDirectShareSwitch = false
                    ShareIntentConsumer.clearPending()
                }
            }
        }
        LaunchedEffect(pendingShare, accountState) {
            val share = pendingShare ?: return@LaunchedEffect
            val resolved = accountState as? AccountState.Resolved ?: return@LaunchedEffect
            val activeAccountId = resolved.id?.value ?: return@LaunchedEffect
            val targetAgentId = share.targetAgentId
            if (targetAgentId != null) {
                val targetAccountId = share.targetAccountId
                if (targetAccountId != null && targetAccountId != activeAccountId) {
                    val offered = navHostViewModel.tryOfferDeepLinkSwitch(
                        accountId = targetAccountId,
                        target = NewChat(agentId = targetAgentId),
                    )
                    if (offered) {
                        awaitingDirectShareSwitch = true
                        return@LaunchedEffect
                    }
                    // Target account no longer signed in: fall through to plain new chat.
                    val fallback = NewChat()
                    val wasReplaced = navigator.currentRoute !is NewChat ||
                        !(navigator.currentRoute as NewChat).isPlainLanding
                    navigator.navigateToTopLevel(fallback)
                    if (wasReplaced) ShareIntentConsumer.dispatchToNext(null) else ShareIntentConsumer.dispatchTo(null)
                    return@LaunchedEffect
                }
                val fromSwitch = awaitingDirectShareSwitch
                awaitingDirectShareSwitch = false
                val targetRoute = NewChat(agentId = targetAgentId, accountScope = activeAccountId)
                val shouldReplace = !fromSwitch && navigator.currentRoute != targetRoute
                if (shouldReplace) {
                    navigator.navigateToTopLevel(targetRoute)
                    ShareIntentConsumer.dispatchToNext(null)
                } else {
                    ShareIntentConsumer.dispatchTo(null)
                }
                return@LaunchedEffect
            }
            val currentRoute = navigator.currentRoute
            val replaced = when (currentRoute) {
                is Chat -> {
                    ShareIntentConsumer.dispatchTo(currentRoute.conversationId)
                    return@LaunchedEffect
                }
                // A share never lands in a project's landing: it would be filed there unasked.
                is NewChat -> {
                    if (!currentRoute.isPlainLanding) {
                        navigator.navigateToTopLevel(NewChat())
                        true
                    } else {
                        false
                    }
                }
                // Not on a chat at all — open the landing and address the share to it. It has not
                // composed yet; the consumer holds the share for its first collector.
                else -> {
                    navigator.navigateToTopLevel(NewChat())
                    true
                }
            }
            if (replaced) {
                ShareIntentConsumer.dispatchToNext(null)
            } else {
                ShareIntentConsumer.dispatchTo(null)
            }
        }

        WindowLayout(navigator = navigator, modifier = mod)
    }
}

/**
 * Routes [text], a shared-in `/share/` link: the in-app viewer on the active account, an offer to
 * switch for another signed-in account's link, and the composer (as any other shared text) for a
 * link no signed-in account can open.
 */
private suspend fun routeSharedInLink(text: String, navigator: Navigator, navHostViewModel: NavHostViewModel) {
    when (val route = navHostViewModel.routeSharedLink(text.trim())) {
        is SharedLinkRoute.Open -> navigator.navigateToSharedChat(route.shareId)
        is SharedLinkRoute.OfferSwitch -> navHostViewModel.offerSharedLinkSwitch(route)
        SharedLinkRoute.NotOurs -> ShareIntentConsumer.setPendingShare(SharedContent(text = text))
    }
}
