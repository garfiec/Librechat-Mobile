package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Keeps large artifact payloads out of the full-screen route key, and across the editor that covers the viewer.
 * What the screens read of it is snapshot state, as a save can end after its editor closed.
 */
class ArtifactViewerHandoff {

    data class Entry(val artifact: Artifact, val versions: List<Artifact>) {
        /** This with [text] as the content of the artifact at [place]. */
        fun edited(place: ArtifactPlace, text: String): Entry {
            fun Artifact.edited() = if (this.place == place) copy(content = text) else this
            return Entry(artifact.edited(), versions.map { it.edited() })
        }
    }

    /** [entry] as staged for the route of [identifier]/[version], whichever version it shows by now. */
    private data class Staged(val identifier: String, val version: Int, val entry: Entry)

    data class Edit(val place: ArtifactPlace, val text: String)

    /** A save of the artifact at [place] that failed when its editor was closed. [isKept]: its text is a draft. */
    data class Unsaved(val place: ArtifactPlace, val isKept: Boolean)

    private var pending by mutableStateOf<Staged?>(null)
    private var reopened: Pair<String, Entry>? = null

    /** The last edit saved, for a viewer that is open over its chat. */
    var lastEdit by mutableStateOf<Edit?>(null)
        private set

    /** The chat of an edit that its screen has yet to follow. */
    var editedChat by mutableStateOf<String?>(null)
        private set

    /** What the user has yet to be told. */
    var unsaved by mutableStateOf<Unsaved?>(null)

    /** The place opened in an editor last, and what stands for that editor. */
    var lastEditor: Pair<ArtifactPlace, Any>? = null

    private val _edits = MutableSharedFlow<Edit>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Each edit as it is saved, for an editor opened while another one's save went on. */
    val edits: SharedFlow<Edit> = _edits.asSharedFlow()

    fun put(artifact: Artifact, versions: List<Artifact>) {
        pending = Staged(artifact.identifier, artifact.version, Entry(artifact, versions))
    }

    /** Returns the pending entry only when it was staged for [identifier]/[version]. */
    fun peek(identifier: String, version: Int): Entry? =
        pending?.takeIf { it.identifier == identifier && it.version == version }?.entry

    /** The full-screen viewer shows [entry], one of its own versions, when it is back from the editor. */
    fun turnTo(entry: Entry) {
        pending = pending?.copy(entry = entry)
    }

    /** The viewer in the chat [conversationId] shows [entry] again when the editor is done. */
    fun reopenAfterEdit(conversationId: String, entry: Entry) {
        reopened = conversationId to entry
    }

    /** What the chat [conversationId] is to show again, once. */
    fun takeReopened(conversationId: String?): Entry? {
        val (chat, entry) = reopened ?: return null
        reopened = null
        return entry.takeIf { chat == conversationId }
    }

    /** The artifact at [place] has [text] in its message now. */
    fun edited(place: ArtifactPlace, text: String) {
        pending = pending?.let { it.copy(entry = it.entry.edited(place, text)) }
        reopened = reopened?.let { (chat, entry) -> chat to entry.edited(place, text) }
        lastEdit = Edit(place, text).also(_edits::tryEmit)
        editedChat = place.conversationId
    }

    /** [unsaved] when it is of the chat [conversationId]. */
    fun unsavedIn(conversationId: String): Unsaved? = unsaved?.takeIf { it.place.conversationId == conversationId }

    /** [lastEdit], once. */
    fun takeLastEdit(): Edit? = lastEdit.also { lastEdit = null }

    /** Whether an artifact of the chat [conversationId] was edited since the last call. */
    fun takeEdited(conversationId: String?): Boolean =
        (editedChat != null && editedChat == conversationId).also { if (it) editedChat = null }
}
