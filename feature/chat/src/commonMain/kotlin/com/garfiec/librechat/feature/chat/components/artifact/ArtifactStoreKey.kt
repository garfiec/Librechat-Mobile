package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.opaqueKey
import org.koin.compose.koinInject

/** The chat or shared chat whose artifacts are shown ([artifactHome]), or null before a chat has an id. */
internal val LocalArtifactHome = staticCompositionLocalOf<String?> { null }

internal fun artifactHome(conversationId: String?, shareId: String?): String? =
    shareId?.let { "share:$it" } ?: conversationId?.let { "chat:$it" }

/**
 * Names the storage an artifact's page has to itself: the same for every version of the artifact and
 * wherever its chat shows it, another for anything else. Without an identifier of its own (the
 * detector's stand-in is the same in many messages), or a chat to be in, the artifact is its text.
 */
internal fun artifactStoreKey(account: AccountId?, home: String?, artifact: Artifact): String {
    val accountId = account?.value.orEmpty()
    return if (artifact.hasIdentifier && home != null) {
        opaqueKey(accountId, home, "id", artifact.identifier)
    } else {
        opaqueKey(accountId, home.orEmpty(), "text", artifact.content)
    }
}

/** [artifactStoreKey] here, or null until the app knows which account is signed in: show no page before. */
@Composable
internal fun rememberArtifactStoreKey(artifact: Artifact): String? {
    val state by koinInject<ActiveAccountProvider>().state.collectAsStateWithLifecycle()
    val home = LocalArtifactHome.current
    return remember(state, home, artifact) {
        (state as? AccountState.Resolved)?.let { artifactStoreKey(it.id, home, artifact) }
    }
}
