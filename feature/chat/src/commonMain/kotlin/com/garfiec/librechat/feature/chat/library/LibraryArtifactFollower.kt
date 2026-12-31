package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactAddress
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/** What the viewer does for its [LibraryArtifactFollower]. */
internal class LibraryFollowerHost(
    val isVisible: () -> Boolean,
    /** Loads a page beneath the one on screen. */
    val onNext: suspend (LibraryArtifactAddress) -> Unit,
    /** Puts a page on screen: the one [onNext] was given last, or a new one. */
    val onSwap: suspend (LibraryArtifactAddress) -> Unit,
    /** The artifact has changed, but not the page on screen. */
    val onChange: (LibraryArtifact) -> Unit,
    /** There is a newer version, whose page could not be found or loaded. */
    val onMissed: (version: Int) -> Unit,
    /** Loads the newest version in place of a page that has failed. */
    val onReload: () -> Unit,
)

/**
 * Moves a viewer on to each newer version of its artifact, except from an older one that the user chose.
 * The page on screen stays until the next one has loaded and been drawn beneath it.
 */
internal class LibraryArtifactFollower(
    private val repository: ArtifactsRepository,
    private val artifactId: String,
    private val state: StateFlow<LibraryArtifactViewerUiState>,
    private val scope: CoroutineScope,
    private val host: LibraryFollowerHost,
) {
    /** The user chose the version on screen, an older one, and stays there. One that is merely behind doesn't. */
    var isHeld = false

    /** The newest version heard of, which may still be on its way to the screen. */
    private var heard = 0
    private var following: Job? = null
    private var upcoming: UpcomingPage? = null

    /** The page that loads beneath the one on screen, and what it said meanwhile. */
    private class UpcomingPage(val url: String) {
        /** False when it could not be loaded. */
        val loaded = CompletableDeferred<Boolean>()
        val messages = ArrayList<LibraryPageMessage>()
    }

    /** A version newer than the one on screen is on its way there. */
    val isBehind: Boolean get() = !state.value.outdated && heard > (state.value.currentVersion ?: 0)

    fun hear(version: Int) {
        if (version <= heard) return
        heard = version
        catchUp()
    }

    /** To be called too once a page has come on screen, for what was heard while it was loading. */
    fun catchUp() {
        val shown = state.value
        heard = maxOf(heard, shown.currentVersion ?: 0)
        when {
            shown.loading || heard <= (shown.version ?: return) -> Unit
            isHeld -> if (heard > (shown.currentVersion ?: 0)) check()
            shown.url == null || shown.frameFailed -> host.onReload()
            else -> follow()
        }
    }

    /** Finds a version that no stream told of, as after a time in the background, or that was missed. */
    fun check() {
        if (state.value.version == null) return
        scope.launch {
            val newest = (repository.get(artifactId) as? Result.Success)?.data?.artifact ?: return@launch
            when {
                isHeld -> host.onChange(newest)
                newest.currentVersion > heard -> hear(newest.currentVersion)
                following?.isActive != true -> catchUp()
            }
        }
    }

    private fun follow() {
        cancel()
        following = scope.launch {
            val newest = (repository.view(artifactId, null) as? Result.Success)?.data
            if (newest == null) {
                host.onMissed(heard)
                return@launch
            }
            if (newest.version.number <= (state.value.version ?: 0)) {
                heard = newest.artifact.currentVersion
                return@launch
            }
            heard = maxOf(heard, newest.version.number)
            if (host.isVisible()) {
                val page = UpcomingPage(newest.url)
                upcoming = page
                host.onNext(newest)
                if (withTimeoutOrNull(LOAD_LIMIT) { page.loaded.await() } == false) {
                    upcoming = null
                    host.onMissed(newest.version.number)
                    return@launch
                }
            }
            host.onSwap(newest)
        }
    }

    fun cancel() {
        following?.cancel()
        following = null
        upcoming = null
    }

    /** The screen has gone, and the page beneath with it, so nothing is left to wait for. */
    fun onHidden() {
        upcoming?.loaded?.complete(true)
    }

    /** Keeps [message] of the page at [url] until [release] when that is the next page; else false. */
    fun hold(url: String?, method: String?, message: LibraryPageMessage): Boolean {
        val page = upcoming?.takeIf { it.url == url } ?: return false
        page.messages += message
        if (method in LOADED) message.whenPainted { page.loaded.complete(true) }
        if (method == SILENT) page.loaded.complete(false)
        return true
    }

    /** What the next page, now on screen, has said until then. */
    fun release(): List<LibraryPageMessage> = upcoming?.messages.orEmpty().also { upcoming = null }

    private companion object {
        /** A page that says one of these has loaded, also when it can't draw the artifact. */
        val LOADED = setOf("ui/notifications/initialized", "exhibit/report", "exhibit/failed")
        const val SILENT = "exhibit/silent"

        /** Longer than a page takes to be found silent. */
        val LOAD_LIMIT = 10.seconds
    }
}

internal class LibraryPageMessage(val raw: String, val reply: (String) -> Unit, val whenPainted: (() -> Unit) -> Unit)
