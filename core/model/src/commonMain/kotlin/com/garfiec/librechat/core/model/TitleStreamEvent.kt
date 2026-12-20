package com.garfiec.librechat.core.model

/** A frame of `GET /api/convos/:id/title/stream` (0.8.10-rc1). */
sealed interface TitleStreamEvent {
    /** The conversation's title. [setByUser] when a manual rename won over the generated one. */
    data class Title(val title: String, val setByUser: Boolean) : TitleStreamEvent

    /**
     * The stream's end. [settled] is false when no attempt owned the title, the route is missing or
     * the stream failed: the caller falls back to `/gen_title`.
     */
    data class Ended(val settled: Boolean) : TitleStreamEvent
}
