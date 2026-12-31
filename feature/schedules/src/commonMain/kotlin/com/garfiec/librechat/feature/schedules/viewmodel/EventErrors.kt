package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.events.EventErrorCode
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorError.Reason
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The code of an events refusal, one of [EventErrorCode] where the app words it. */
internal val Result.Error.eventErrorCode: String?
    get() = ServerErrorCode.generationCodeOf((exception as? ApiException)?.body)

/** [answered] is false when no answer came, which leaves a [creating] save in doubt. */
internal fun eventEditorError(code: String?, body: String?, answered: Boolean, creating: Boolean): EventEditorError = when (code) {
    EventErrorCode.INVALID -> EventEditorError(Reason.INVALID)
    EventErrorCode.PLACEHOLDER -> EventEditorError(Reason.PLACEHOLDER)
    EventErrorCode.LIMIT -> EventEditorError(Reason.LIMIT)
    EventErrorCode.AGENT_UNAVAILABLE -> EventEditorError(Reason.AGENT)
    EventErrorCode.CONNECTION_NOT_FOUND -> EventEditorError(Reason.CONNECTION)
    EventErrorCode.REPOSITORIES -> EventEditorError(Reason.REPOSITORIES)
    EventErrorCode.HOOKS -> hooksError(body)
    EventErrorCode.CONNECTION_UNAVAILABLE -> EventEditorError(Reason.PROVIDER_UNREACHABLE)
    EventErrorCode.PROJECT_UNAVAILABLE -> EventEditorError(Reason.PROJECT)
    EventErrorCode.PROJECT_SELECTION_UNAVAILABLE -> EventEditorError(Reason.PROJECT_NOT_OFFERED)
    else -> EventEditorError(if (creating && !answered) Reason.UNCONFIRMED else Reason.FAILED)
}

/** `detail` is upstream `ConnectionHookRefusal`: the repository or organization, and what the token lacks there. */
private fun hooksError(body: String?): EventEditorError {
    val detail = runCatching { Json.parseToJsonElement(body.orEmpty()) as? JsonObject }.getOrNull()?.get("detail") as? JsonObject
    fun text(key: String) = (detail?.get(key) as? JsonPrimitive)?.contentOrNull
    return EventEditorError(Reason.HOOKS, target = text("target"), need = text("need"))
}
