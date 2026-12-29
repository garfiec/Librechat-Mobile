package com.garfiec.librechat.core.data.repository

import co.touchlab.kermit.Logger
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSDate
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSUUID
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.WebKit.WKWebsiteDataStore

/**
 * The WebKit data store each in-chat artifact has to itself, by UUID. It lasts from iOS 17; iOS 16 has
 * no named stores, so there the last few artifacts opened keep theirs until the app quits. Main thread only.
 */
class ArtifactDataStores : WebStoreEraser {

    override val limit: Int = MAX_STORES

    @OptIn(ExperimentalForeignApi::class)
    private val lasting = NSProcessInfo.processInfo.operatingSystemVersion.useContents { majorVersion >= NAMED_STORES_SINCE }

    /** iOS 16 only, the last opened last. */
    private val session = LinkedHashMap<String, WKWebsiteDataStore>()

    /** For every page that saves nothing. */
    val unsaved: WKWebsiteDataStore by lazy { WKWebsiteDataStore.nonPersistentDataStore() }

    fun open(name: String): WKWebsiteDataStore {
        if (lasting) return WKWebsiteDataStore.dataStoreForIdentifier(NSUUID(uUIDString = name))
        val store = session.remove(name) ?: WKWebsiteDataStore.nonPersistentDataStore()
        session[name] = store
        if (session.size > MAX_SESSION_STORES) session.remove(session.keys.first())
        return store
    }

    override suspend fun erase(name: String): Boolean = withContext(Dispatchers.Main) {
        if (!lasting) {
            session.remove(name)
            return@withContext true
        }
        val removed = CompletableDeferred<Boolean>()
        WKWebsiteDataStore.removeDataStoreForIdentifier(NSUUID(uUIDString = name)) { error ->
            if (error != null) Logger.w { "Artifact data store kept: ${error.localizedDescription}" }
            removed.complete(error == null)
        }
        // WebKit refuses to remove a store a page still has open: empty it now, remove it next time.
        removed.await().also { if (!it) empty(open(name)) }
    }

    private suspend fun empty(store: WKWebsiteDataStore) {
        val emptied = CompletableDeferred<Unit>()
        store.removeDataOfTypes(
            dataTypes = WKWebsiteDataStore.allWebsiteDataTypes(),
            modifiedSince = NSDate.dateWithTimeIntervalSince1970(0.0),
        ) { emptied.complete(Unit) }
        emptied.await()
    }

    private companion object {
        const val NAMED_STORES_SINCE = 17
        const val MAX_STORES = 100
        const val MAX_SESSION_STORES = 10
    }
}
