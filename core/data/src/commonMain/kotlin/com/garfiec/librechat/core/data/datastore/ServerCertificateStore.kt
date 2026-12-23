package com.garfiec.librechat.core.data.datastore

import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ServerTrustStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Persists, for servers on the roster, [CertificateTrustRegistry]'s last good chain and the
 * authority [ServerTrustStore] remembers, and every certificate the user trusted in the app. Each is
 * seeded before anything is written back. Trust is kept from before sign-in, so it is dropped only
 * when a server leaves the roster (its last account removed).
 */
class ServerCertificateStore(
    preferences: PreferenceStore,
    registry: CertificateTrustRegistry,
    trustStore: ServerTrustStore,
    roster: AccountRoster,
    appScope: CoroutineScope,
) {
    init {
        appScope.launch {
            trustStore.seed(preferences.observe(AppPreferences.TrustedCertificates).first())
            launch {
                var saved: Set<String>? = null
                roster.entriesFlow()
                    .map { entries -> entries.mapNotNullTo(HashSet()) { CertificateTrustRegistry.httpsEndpointKey(it.serverUrl) } }
                    .distinctUntilChanged()
                    .collect { endpoints ->
                        saved?.minus(endpoints)?.forEach(trustStore::remove)
                        saved = endpoints
                    }
            }
            trustStore.trusted
                .map { all -> all.values.flatten().sortedWith(compareBy({ it.endpoint }, { it.addedAtMillis })) }
                .distinctUntilChanged()
                .collect { records ->
                    if (preferences.observe(AppPreferences.TrustedCertificates).first() != records) {
                        preferences.set(AppPreferences.TrustedCertificates, records)
                    }
                }
        }
        appScope.launch {
            preferences.observe(AppPreferences.CertificateChangeWarning).collect { trustStore.warnOnAuthorityChange = it }
        }
        appScope.launch {
            trustStore.seedWatched(preferences.observe(AppPreferences.WatchedServers).first())
            combine(trustStore.watched, roster.entriesFlow()) { watched, entries ->
                val saved = entries.mapNotNullTo(HashSet()) { CertificateTrustRegistry.httpsEndpointKey(it.serverUrl) }
                watched.filterKeys { it in saved }.values.sortedBy { it.endpoint }
            }
                .distinctUntilChanged()
                .collect { records ->
                    if (preferences.observe(AppPreferences.WatchedServers).first() != records) {
                        preferences.set(AppPreferences.WatchedServers, records)
                    }
                }
        }
        appScope.launch {
            registry.seed(preferences.observe(AppPreferences.ServerCertificates).first())
            combine(registry.endpoints, roster.entriesFlow()) { endpoints, entries ->
                val saved = entries.mapNotNullTo(HashSet()) { CertificateTrustRegistry.httpsEndpointKey(it.serverUrl) }
                endpoints.filterKeys { it in saved }.values.mapNotNull { it.lastGood }.sortedBy { it.endpoint }
            }
                .distinctUntilChanged()
                .collect { records ->
                    if (preferences.observe(AppPreferences.ServerCertificates).first() != records) {
                        preferences.set(AppPreferences.ServerCertificates, records)
                    }
                }
        }
    }
}
