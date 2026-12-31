package com.garfiec.librechat.core.model

import kotlinx.serialization.Serializable

/** What of a message can hold artifacts: the [parts] that are plain text, null for the others, and its [text]. */
data class MessageTexts(val parts: List<String?>, val text: String?)

/** A message's texts as the server has them, with how often each artifact was edited, by its place. */
data class ArtifactMessage(val texts: MessageTexts, val revisions: Map<Int, Int>)

/** Body of `POST /api/messages/artifact/:messageId`. The server answers 409 when [revision] isn't the artifact's any more. */
@Serializable
data class EditArtifactRequest(val index: Int, val original: String, val updated: String, val revision: Int)
