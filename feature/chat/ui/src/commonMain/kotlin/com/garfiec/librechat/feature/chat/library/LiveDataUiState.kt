package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Immutable

/** What the bar below a live page says, the most useful first (upstream `lineOf`). */
enum class LiveLine {
    OFF, FOREIGN, CHECKING, UNPROVEN, WAITING, COMPANY, CONNECT, MISSING, DECLINED, BUSY, FAILED, IDLE, READ, RECENT
}

enum class LiveTone { WARNING, BUSY, OFF, QUIET }

/** The way out the bar offers beside its line. */
enum class LiveRemedy { CHECK_AGAIN, SIGN_IN, CONNECT }

/** An artifact on the page that reads live data: the page itself, or one inside it. [title] is null when it has none. */
@Immutable
data class LiveReaderRow(val key: String, val title: String?)

/** The live data of the page on screen. Every name in here was made visible, and is ready to stand in a sentence. */
@Immutable
data class LiveDataUi(
    val line: LiveLine = LiveLine.CHECKING,
    /** The server of [LiveLine.CONNECT], or what [LiveLine.FAILED] names. */
    val subject: String? = null,
    /** Epoch milliseconds, with [LiveLine.READ]. */
    val readAt: Long? = null,
    val remedy: LiveRemedy? = null,
    val readers: List<LiveReaderRow> = emptyList(),
    val canRefresh: Boolean = false,
    val consent: LiveConsentUi? = null,
) {
    val tone: LiveTone
        get() = when (line) {
            LiveLine.COMPANY, LiveLine.CONNECT, LiveLine.MISSING, LiveLine.DECLINED, LiveLine.BUSY, LiveLine.FAILED -> LiveTone.WARNING
            LiveLine.CHECKING, LiveLine.WAITING -> LiveTone.BUSY
            LiveLine.OFF, LiveLine.FOREIGN, LiveLine.UNPROVEN -> LiveTone.OFF
            LiveLine.IDLE, LiveLine.READ, LiveLine.RECENT -> LiveTone.QUIET
        }
}

enum class LiveTrouble { CHANGED, SAVE_FAILED, SWITCHED_OFF, WITHDRAW_FAILED }

/** What the user is asked to let a page read, or has allowed it to. */
@Immutable
data class LiveConsentUi(
    /** The [LiveReaderRow.key] this is about. */
    val reader: String,
    /** The page asks; else the user looks at what they have allowed. */
    val isAsked: Boolean,
    /** Null while it is being read. */
    val question: LiveQuestionUi? = null,
    val trouble: LiveTrouble? = null,
    val busy: Boolean = false,
)

enum class LiveMaker { OWN, OWN_COPY, SOMEONE }

/** [name] is null when it is not known. */
@Immutable
data class LivePersonUi(val isYou: Boolean, val name: String?)

@Immutable
data class LiveQuestionUi(
    /** Another one is another question, which has to be looked at anew. */
    val stamp: String,
    val made: LiveMaker,
    /** Titles; null for a page without one. */
    val page: String?,
    val isInside: Boolean,
    /** The page that shows this one, when [isInside]. */
    val outer: String?,
    val maker: LivePersonUi,
    /** Set when somebody else published it last. */
    val publisher: LivePersonUi?,
    val publishedAt: String,
    val offers: List<LiveOfferUi>,
    val missing: List<LiveMissingUi>,
    /** At least one of the servers is read with the user's own account. */
    val readsAsUser: Boolean,
)

@Immutable
data class LiveMissingUi(val server: String, val needsSignIn: Boolean)

enum class LiveOwner { DEPLOYMENT, VIEWER, SOMEONE }

/** One call the page may make, complete: nothing is shortened, and nothing is left out. */
@Immutable
data class LiveOfferUi(
    /** The page's name for the call, which the answer goes by. */
    val name: String,
    val server: String,
    val tool: String,
    val owner: LiveOwner,
    val ownerName: String?,
    val isShared: Boolean,
    val getsSignIn: Boolean,
    /** Its tool doesn't say whether it only reads. */
    val isSilent: Boolean,
    /** Not allowed yet, on a page that was allowed others. */
    val isNew: Boolean,
    /** Ticked at first. */
    val isSuggested: Boolean,
    val fixed: List<LiveValueUi>,
    val chosen: List<LiveChoiceUi>,
)

@Immutable
data class LiveValueUi(val name: String, val text: String)

enum class LiveChoice { ONE_OF, YES_NO, DAY, NUMBER, OTHER }

/** What the page may fill in for [name]: one of [values], or from [min] to [max]. */
@Immutable
data class LiveChoiceUi(
    val name: String,
    val kind: LiveChoice,
    val values: List<String> = emptyList(),
    val min: String = "",
    val max: String = "",
)
