package com.garfiec.librechat.core.data.datastore

import com.garfiec.librechat.core.common.identity.cleanServerUrl
import com.garfiec.librechat.core.common.identity.deriveServerId
import com.garfiec.librechat.core.data.prefetch.AttachmentWarmer
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.config.deploymentImageUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * Keeps each roster entry's [AccountEntry.serverIconUrl] in step with its server's
 * `interface.logo.iconUrl` (0.8.10-rc1), and pulls the icon into the image cache so a notification
 * can draw it without waiting on the network.
 *
 * Only a config tagged with the active server writes, as in [DeploymentThemeSync]: during a switch
 * the URL flips before the config is reseeded. A config without an icon clears it; no config leaves
 * the stored one. The roster is watched too, so an entry a sign-in rewrites gets the icon back.
 */
class DeploymentIconSync(
    configRepository: ConfigRepository,
    serverDataStore: ServerDataStore,
    private val accountRoster: AccountRoster,
    private val attachmentWarmer: AttachmentWarmer,
    private val appScope: CoroutineScope,
) {
    private var warmed: String? = null

    init {
        appScope.launch {
            combine(
                configRepository.startupConfigForServer,
                serverDataStore.currentUrlFlow,
                accountRoster.entriesFlow(),
            ) { tagged, url, entries ->
                if (url.isBlank() || tagged == null || tagged.serverId != deriveServerId(url).value) return@combine null
                val icon = deploymentImageUrl(tagged.config.interfaceConfig?.logo?.iconUrl, cleanServerUrl(url))
                val stale = entries.any { it.serverUrl == url && it.serverIconUrl != icon }
                Triple(url, icon, stale)
            }
                .filterNotNull()
                .collect { (url, icon, stale) ->
                    if (stale) accountRoster.updateServerIcon(url, icon)
                    if (icon != null && icon != warmed) {
                        warmed = icon
                        attachmentWarmer.warm(icon)
                    }
                }
        }
    }

    /**
     * Pulls every roster account's icon back into the image cache. Call it after anything empties
     * that cache: the notifier reads the icon from the cache alone.
     */
    fun rewarm() {
        appScope.launch {
            accountRoster.snapshot().entries.mapNotNull { it.serverIconUrl }.distinct()
                .forEach { attachmentWarmer.warm(it) }
        }
    }
}
