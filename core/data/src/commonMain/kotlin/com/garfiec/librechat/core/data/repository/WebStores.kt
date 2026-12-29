package com.garfiec.librechat.core.data.repository

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.result.suspendRunCatching
import com.garfiec.librechat.core.data.db.dao.ArtifactShortcutDao
import com.garfiec.librechat.core.data.db.dao.WebStoreDao
import com.garfiec.librechat.core.data.db.entity.WebStoreEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * What an in-chat artifact's origin ends in on Android, which tells it from a web page's. Never resolves.
 */
const val ARTIFACT_HOST_SUFFIX = ".invalid"

/**
 * A row of `web_stores` that is no store: pages from before the table existed may have saved something
 * under names that aren't in it. The migration adds it; erasing everything at once takes it away.
 */
internal const val UNNOTED_STORES = "unnoted"

/**
 * The places web pages in the app save data, by name: an origin (`https://host`) on Android, the UUID of
 * a data store on iOS. They are noted as pages open, because WebView doesn't list an origin that only
 * has localStorage.
 *
 * A pinned artifact's store is its pin's (`ArtifactShortcut.storageOrigin`) and outlives accounts.
 */
interface WebStores {
    /** Notes that a page may save under [name], so leaving the account erases it. */
    fun opened(name: String)

    /**
     * Erases every noted store no pin uses, web pages' first; with no pin at all, everything, noted or
     * not. Waits a few seconds at most, as an account switch holds requests meanwhile; the rest goes on
     * in the background, and what fails is tried at the next one.
     */
    suspend fun eraseAll()

    /**
     * Waits until no web page's store is left to erase. A sign-in page loads only after this: it would
     * start on what the last user's left, and lose its own to the erase.
     */
    suspend fun awaitPagesErased()

    /**
     * The web pages' names noted, while a page under any other may find what was saved before names were
     * noted; null once that is gone, or on an install that never had any.
     */
    suspend fun notedAmongUnnoted(): Set<String>?

    /** Notes that a pin using [name] was asked for: it is only saved once the launcher confirms it. */
    fun pinRequested(name: String)

    /** Erases [name], which a removed pin used, unless another pin or a chat still uses it. */
    fun pinRemoved(name: String)
}

fun interface WebStoreEraser {
    /** Whether nothing is left under [name]. */
    suspend fun erase(name: String): Boolean

    /** Erases what every page saved, pins' too, noted or not; false where that can't be done. */
    suspend fun eraseEverything(): Boolean = false

    /** How many stores may be kept, or null for any number: past it, those opened longest ago are erased. */
    val limit: Int? get() = null
}

class WebStoresImpl(
    private val dao: WebStoreDao,
    private val pins: ArtifactShortcutDao,
    private val eraser: WebStoreEraser,
    private val appScope: CoroutineScope,
) : WebStores {

    /** Held while web pages' stores are erased. */
    private val pages = Mutex()
    private val requestedPins = MutableStateFlow(emptySet<String>())

    override fun opened(name: String) {
        launchCatching {
            dao.upsert(WebStoreEntity(name, Clock.System.now().toEpochMilliseconds()))
            eraser.limit?.let { limit -> dao.past(limit).forEach { eraseUnlessInUse(it) } }
        }
    }

    override suspend fun eraseAll() {
        val erasing = launchCatching {
            val artifacts = pages.withLock { erasePages() }
            artifacts.forEach { eraseUnlessInUse(it) }
        }
        if (withTimeoutOrNull(MAX_WAIT) { erasing.join() } == null) Logger.w { "Still erasing web stores; continuing" }
    }

    override suspend fun awaitPagesErased() = pages.withLock { }

    override suspend fun notedAmongUnnoted(): Set<String>? {
        if (!dao.contains(UNNOTED_STORES)) return null
        return dao.all().map { it.name }.filterNot { it.endsWith(ARTIFACT_HOST_SUFFIX) }.toSet()
    }

    override fun pinRequested(name: String) = requestedPins.update { it + name }

    override fun pinRemoved(name: String) {
        requestedPins.update { it - name }
        launchCatching { if (!dao.contains(name) && !pins.usesStorage(name)) eraser.erase(name) }
    }

    /** Returns what is left to erase: artifacts' stores, which can be many. */
    private suspend fun erasePages(): List<WebStoreEntity> {
        val stores = dao.all()
        if (requestedPins.value.isEmpty() && !pins.any() && eraser.eraseEverything()) {
            stores.forEach { dao.delete(it.name, it.lastOpenedAt) }
            dao.deleteUnnotedMark()
            return emptyList()
        }
        val (artifacts, webPages) = stores.partition { it.name.endsWith(ARTIFACT_HOST_SUFFIX) }
        webPages.forEach { eraseUnlessInUse(it) }
        return artifacts
    }

    /** [store] is as it was read: opened again since, it holds what its page is saving now. */
    private suspend fun eraseUnlessInUse(store: WebStoreEntity) = suspendRunCatching {
        val erased = when {
            dao.lastOpenedAt(store.name) != store.lastOpenedAt -> false
            pins.usesStorage(store.name) -> true
            store.name in requestedPins.value -> false
            else -> eraser.erase(store.name)
        }
        if (erased) dao.delete(store.name, store.lastOpenedAt)
    }.logFailure()

    private fun launchCatching(block: suspend () -> Unit) = appScope.launch { suspendRunCatching { block() }.logFailure() }

    private fun Result<Unit>.logFailure() {
        onFailure { Logger.w(it) { "Web store bookkeeping failed" } }
    }

    private companion object {
        val MAX_WAIT = 3.seconds
    }
}
