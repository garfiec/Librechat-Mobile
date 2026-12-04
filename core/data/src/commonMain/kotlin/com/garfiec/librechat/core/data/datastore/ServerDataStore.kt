package com.garfiec.librechat.core.data.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

class ServerDataStore(
    private val dataStore: DataStore<Preferences>,
    appScope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
) : ServerUrlProvider {

    private val _currentUrl = MutableStateFlow("")
    val currentUrlFlow: Flow<String> = _currentUrl

    // Set once an explicit setServerUrl has run, so the async warm-up below never clobbers a
    // caller's value with the stale persisted read if they raced. Guarded together with
    // [_currentUrl] by [urlMutex] so the warm-up's check-then-set is atomic against a concurrent
    // set (a plain @Volatile only guarantees visibility).
    @Volatile
    private var urlExplicitlySet = false
    private val urlMutex = Mutex()

    // Completes once the async warm-up has resolved (success, failure, or cancellation), so
    // [awaitBaseUrl] callers on the startup path never observe the empty pre-warm-up value.
    private val warmedUp = CompletableDeferred<Unit>()

    init {
        // Warm up the persisted URL asynchronously off the Main thread. Koin instantiates
        // this singleton on Main at startup, so the read must not block. getBaseUrl() reads
        // are lazy (per HTTP request / inside viewModelScope launches) and only happen after
        // the first frame, by which point this warm-up has resolved.
        appScope.launch(ioDispatcher) {
            try {
                val url = dataStore.data
                    .map { prefs -> prefs[KEY_SERVER_URL].orEmpty() }
                    .first()
                // Don't overwrite a URL a caller set while the warm-up was in flight.
                urlMutex.withLock {
                    if (!urlExplicitlySet) {
                        _currentUrl.value = url
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Leave the URL empty; onboarding will prompt for a server URL.
            } finally {
                warmedUp.complete(Unit)
            }
        }
    }

    override fun getBaseUrl(): String = _currentUrl.value

    override suspend fun awaitBaseUrl(): String {
        warmedUp.await()
        return _currentUrl.value
    }

    fun hasServerUrl(): Flow<Boolean> =
        dataStore.data.map { prefs ->
            !prefs[KEY_SERVER_URL].isNullOrBlank()
        }

    suspend fun setServerUrl(url: String) {
        val trimmed = url.trimEnd('/')
        urlMutex.withLock {
            urlExplicitlySet = true
            _currentUrl.value = trimmed
        }
        dataStore.edit { prefs ->
            prefs[KEY_SERVER_URL] = trimmed
        }
    }

    companion object {
        private val KEY_SERVER_URL = stringPreferencesKey("server_url")
    }
}
