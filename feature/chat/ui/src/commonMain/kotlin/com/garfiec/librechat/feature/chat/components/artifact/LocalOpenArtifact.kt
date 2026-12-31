package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect

/**
 * Composition-scoped opener for an artifact viewer. Provided once at the chat/media
 * navigation entry, which owns the screen-level presentation: it reads the display-mode
 * pref and either pushes the full-screen `ArtifactFullscreen` route or opens the artifact in
 * the entry's `ArtifactPresentationHost`. Call sites deep in the message list (artifact buttons/inline views) just
 * fire this event with the tapped artifact and its version history.
 *
 * Null when no navigation host is in scope (e.g. previews/tests); callers no-op the tap.
 */
val LocalOpenArtifact =
    staticCompositionLocalOf<((Artifact, List<Artifact>) -> Unit)?> { null }

/** Where an artifact being opened was tapped, so the viewer can grow out of it and shrink back into it. */
@Stable
class ArtifactOrigin {
    /**
     * The tapped card's bounds in the window, or null once it has left the screen. Set by the card
     * just before it calls [LocalOpenArtifact].
     */
    var bounds: (() -> Rect?)? = null
}

/** Provided with [LocalOpenArtifact]; null where nothing animates from the card. */
val LocalArtifactOrigin = staticCompositionLocalOf<ArtifactOrigin?> { null }

/** Opens the code of an artifact that has a [Artifact.place] in the editor. Null where nothing can be edited. */
val LocalEditArtifact = staticCompositionLocalOf<((Artifact, List<Artifact>) -> Unit)?> { null }

/** The places of the artifacts in the message part being drawn. Null where they can't be edited. */
internal val LocalMessageArtifacts = compositionLocalOf<MessageArtifacts?> { null }

internal enum class ArtifactEditing { OFF, ON, IN_TEMPORARY_CHAT }

/** On where the messages are those of the user's own chat, whose artifacts may be edited. */
internal val LocalArtifactsEditable = staticCompositionLocalOf { ArtifactEditing.OFF }
