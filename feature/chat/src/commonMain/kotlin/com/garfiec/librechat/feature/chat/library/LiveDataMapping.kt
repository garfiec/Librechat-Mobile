package com.garfiec.librechat.feature.chat.library

import com.garfiec.librechat.core.model.exhibits.LibraryLiveCall
import com.garfiec.librechat.core.model.exhibits.LiveCode
import com.garfiec.librechat.core.model.exhibits.LiveOffer
import com.garfiec.librechat.core.model.exhibits.LiveParam
import com.garfiec.librechat.core.model.exhibits.LivePerson
import com.garfiec.librechat.core.model.exhibits.LiveQuestion
import com.garfiec.librechat.core.model.exhibits.isolated
import com.garfiec.librechat.core.model.exhibits.visible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** Whether the web view keeps a page from passing on what it reads. */
internal enum class LiveCheck { CHECKING, ABLE, UNPROVEN }

/** What a line of the bar is made from. */
internal class LiveLineSource(
    val state: LiveState,
    val calls: Map<String, LibraryLiveCall>,
    /** Set for an artifact inside the page. */
    val insideTitle: String?,
)

/** The first server that can't be read from before the user has done something about it. */
internal fun LiveLineSource.waitsFor(code: String): String? =
    state.problems.entries.firstOrNull { it.value == code }?.let { calls[it.key]?.server }
        ?: state.question?.missing?.firstOrNull { it.code == code }?.server

internal fun LiveLineSource.toLine(check: LiveCheck, hasCompanySignIn: Boolean): LiveDataUi {
    val problems = state.problems
    val connect = waitsFor(LiveCode.NEEDS_CONNECTION)
    return when {
        state.end == LiveEnd.FOREIGN -> LiveDataUi(LiveLine.FOREIGN)
        state.end == LiveEnd.OFF -> LiveDataUi(LiveLine.OFF)
        check == LiveCheck.CHECKING -> LiveDataUi(LiveLine.CHECKING)
        check == LiveCheck.UNPROVEN -> LiveDataUi(LiveLine.UNPROVEN, remedy = LiveRemedy.CHECK_AGAIN)
        state.dialog == LiveDialog.PAGE -> LiveDataUi(LiveLine.WAITING)
        waitsFor(LiveCode.SIGN_IN) != null ->
            LiveDataUi(LiveLine.COMPANY, remedy = LiveRemedy.SIGN_IN.takeIf { hasCompanySignIn })
        connect != null -> LiveDataUi(LiveLine.CONNECT, subject = isolated(connect), remedy = LiveRemedy.CONNECT)
        LiveCode.DECLINED in problems.values -> {
            val isMissing = state.question?.let { it.missing.isNotEmpty() && it.offers.all(LiveOffer::isAllowed) } == true
            LiveDataUi(if (isMissing) LiveLine.MISSING else LiveLine.DECLINED)
        }
        LiveCode.BUSY in problems.values -> LiveDataUi(LiveLine.BUSY)
        problems.isNotEmpty() -> {
            val names = problems.keys.joinToString { isolated(it) }
            LiveDataUi(LiveLine.FAILED, subject = insideTitle?.let { "${isolated(it)} ($names)" } ?: names)
        }
        state.readAt == null -> LiveDataUi(LiveLine.IDLE)
        else -> LiveDataUi(LiveLine.READ, readAt = state.readAt)
    }
}

/** One line for all of them: the most urgent, or else when the newest data was read. Null without any. */
internal fun mostUrgent(sources: List<LiveLineSource>, check: LiveCheck, hasCompanySignIn: Boolean): Pair<LiveLineSource, LiveDataUi>? =
    sources.sortedByDescending { it.state.readAt ?: 0 }
        .map { it to it.toLine(check, hasCompanySignIn) }
        .minByOrNull { it.second.tone.ordinal }

/** [title] and [outer], the page that shows this one, are titles as they were written. */
internal fun LiveQuestion.toUi(isAsked: Boolean, title: String, isInside: Boolean, outer: String): LiveQuestionUi {
    val wasAnswered = offers.any { it.isAllowed }
    return LiveQuestionUi(
        stamp = stamp,
        made = when {
            maker.id != user -> LiveMaker.SOMEONE
            isCopy -> LiveMaker.OWN_COPY
            else -> LiveMaker.OWN
        },
        page = titleOf(title),
        isInside = isInside,
        outer = titleOf(outer),
        maker = maker.toUi(user),
        publisher = publisher.takeIf { it.id != maker.id }?.toUi(user),
        publishedAt = publishedAt,
        offers = offers.map { it.toUi(isAsked, isNew = isAsked && wasAnswered && !it.isAllowed) },
        missing = missing.map {
            LiveMissingUi(isolated(it.server), needsSignIn = it.code == LiveCode.NEEDS_CONNECTION || it.code == LiveCode.SIGN_IN)
        },
        readsAsUser = offers.any { !it.isShared },
    )
}

/** Null for an artifact without a title. */
internal fun titleOf(title: String): String? = title.takeIf(String::isNotBlank)?.let(::isolated)

private fun LivePerson.toUi(userId: String) = LivePersonUi(isYou = id == userId, name = name?.let(::isolated))

private fun LiveOffer.toUi(isAsked: Boolean, isNew: Boolean) = LiveOfferUi(
    name = name,
    server = isolated(server),
    tool = isolated(tool),
    owner = when (owner) {
        LiveOffer.OWNER_DEPLOYMENT -> LiveOwner.DEPLOYMENT
        LiveOffer.OWNER_VIEWER -> LiveOwner.VIEWER
        else -> LiveOwner.SOMEONE
    },
    ownerName = ownerName?.let(::isolated),
    isShared = isShared,
    getsSignIn = getsSignIn,
    isSilent = kind != LiveOffer.KIND_READS,
    isNew = isNew,
    isSuggested = isAllowed || (isAsked && kind == LiveOffer.KIND_READS),
    fixed = arguments.map { (name, value) -> LiveValueUi(isolated(name), visible(written(value))) },
    chosen = params.map { (name, param) -> param.toUi(isolated(name)) },
)

private fun LiveParam.toUi(name: String) = LiveChoiceUi(
    name = name,
    kind = when (type) {
        "enum" -> LiveChoice.ONE_OF
        "boolean" -> LiveChoice.YES_NO
        "date" -> LiveChoice.DAY
        "integer" -> LiveChoice.NUMBER
        else -> LiveChoice.OTHER
    },
    values = values.map { visible(it.content) },
    min = visible(min?.content.orEmpty()),
    max = visible(max?.content.orEmpty()),
)

private val prettyJson = Json { prettyPrint = true }

/** Text as it is, everything else as it is sent. Each stands in a box of its own, so none can imitate another. */
private fun written(value: JsonElement): String =
    if (value is JsonPrimitive && value.isString) value.content else prettyJson.encodeToString(JsonElement.serializer(), value)
