package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.garfiec.librechat.core.data.repository.ArtifactDataStores
import com.garfiec.librechat.core.data.repository.WebStores
import org.koin.compose.koinInject
import platform.WebKit.WKWebsiteDataStore

/**
 * The data store [artifact]'s page has to itself, noted for erasing with the account; null as
 * [rememberArtifactStoreKey] is. The types that don't run their author's script share one that keeps
 * nothing: a lasting one each would push out those that have something saved.
 */
@Composable
internal fun rememberArtifactDataStore(artifact: Artifact): WKWebsiteDataStore? {
    val key = rememberArtifactStoreKey(artifact) ?: return null
    val stores = koinInject<ArtifactDataStores>()
    if (!ArtifactWebContent.bringsOwnLook(artifact.type)) return stores.unsaved
    val webStores = koinInject<WebStores>()
    val name = remember(key) { asUuid(key) }
    LaunchedEffect(name) { webStores.opened(name) }
    return remember(name) { stores.open(name) }
}

/** 8-4-4-4-12, from a key's 32 hex digits. */
private fun asUuid(key: String): String =
    listOf(key.substring(0, 8), key.substring(8, 12), key.substring(12, 16), key.substring(16, 20), key.substring(20)).joinToString("-")
