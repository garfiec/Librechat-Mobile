package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.error.StreamErrorType
import com.garfiec.librechat.core.network.api.chatRefusalText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What the error channel shows for a send the server's middleware refused (`ChatRefusal`), or null
 * when [e] is not one. A message limit that says how long to wait is [ChatNotice.MESSAGE_LIMIT_RETRY];
 * any other recognized code is its stream-error marker; an unrecognized one is
 * [ChatNotice.SEND_REFUSED]. A prose refusal is also null: it is the server's own sentence, and the
 * caller's screened message already carries it.
 */
internal fun refusalErrorMarker(e: Throwable?): String? {
    val api = e as? ApiException ?: return null
    val text = api.chatRefusalText ?: return null
    StreamErrorType.messageLimitRetryAfterSeconds(text)?.let { return ChatNotice.MESSAGE_LIMIT_RETRY.marker(it) }
    return StreamErrorType.refusalMarker(text)
        ?: ChatNotice.SEND_REFUSED.marker().takeUnless { api.serverAuthored }
}

/**
 * The violation a denied `POST /api/agents/chat/resume` names, or null when [e] is not one. The
 * resume route's `denyRequest` answers 429 (message limit) or 403 with `{ message }` alone, the
 * violation's JSON stringified into it or a plain sentence; the route's own refusals carry `code` or
 * `error` instead. A message limit that says how long to wait is [ChatNotice.MESSAGE_LIMIT_RETRY]; a
 * recognized code is its marker; any other payload is [ChatNotice.SEND_REFUSED]. A sentence is null
 * here: the caller's screened message carries it ([isResumeDenial] tells the two apart).
 */
internal fun resumeDenialMarker(e: Throwable?): String? {
    val text = resumeDenialText(e) ?: return null
    StreamErrorType.messageLimitRetryAfterSeconds(text)?.let { return ChatNotice.MESSAGE_LIMIT_RETRY.marker(it) }
    return StreamErrorType.refusalMarker(text)
        ?: ChatNotice.SEND_REFUSED.marker().takeIf { text.trimStart().startsWith("{") }
}

/** Whether [e] is a denied resume ([resumeDenialMarker]), payload or sentence. */
internal fun isResumeDenial(e: Throwable?): Boolean = resumeDenialText(e) != null

private fun resumeDenialText(e: Throwable?): String? {
    val api = e as? ApiException ?: return null
    if (api.statusCode != HTTP_FORBIDDEN && api.statusCode != HTTP_TOO_MANY_REQUESTS) return null
    val body = runCatching { Json.parseToJsonElement(api.body.orEmpty()) }.getOrNull() as? JsonObject ?: return null
    if ("code" in body || "error" in body) return null
    return (body["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}

private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_TOO_MANY_REQUESTS = 429

/**
 * What the error channel shows for a send the server's content filter blocked
 * (`content_filter_block`, v0.8.9-rc1), or null when [e] is not one. The filter's own sentence
 * names what to remove ("Submitted content contains a email address. Remove it and try again."), so
 * it is shown when it survived screening ([screened] is the caller's screened message). A body with
 * no `message` would otherwise surface its code: the generic extraction falls back to `error`,
 * which here holds `content_filter_block` itself.
 *
 * Nothing was saved or sent to the model, so the turn is un-sent like any other pre-`created`
 * failure and its text goes back to the composer.
 */
internal fun contentFilterNotice(e: Throwable?, screened: String?): String? {
    val api = e as? ApiException ?: return null
    if (!ServerErrorCode.isContentFilterBlock(api.body)) return null
    val serverSentence = screened?.takeIf {
        api.serverAuthored && it == api.message && it != ServerErrorCode.CONTENT_FILTER_BLOCK
    }
    return serverSentence ?: ChatNotice.CONTENT_BLOCKED.marker()
}

/**
 * What the error channel shows when an external prompt's text could not be read. The codes are
 * MIRRORED from upstream `TPromptResolveErrorCode` (scripts/mirrors.json). Most of these refusals
 * carry a code and no sentence, so the HTTP client's status wording is not shown for them.
 */
internal fun promptResolveNotice(error: Result.Error): String {
    val fallback = ChatNotice.PROMPT_RESOLVE_FAILED.marker()
    val api = error.exception as? ApiException
    // A 401 is about the app's session and a 403 about access, whatever the body says.
    if (api == null || api.statusCode == HTTP_UNAUTHORIZED || api.statusCode == HTTP_FORBIDDEN) {
        return error.message ?: fallback
    }
    return when (ServerErrorCode.from(api.body)) {
        "not_found" -> ChatNotice.PROMPT_NOT_FOUND.marker()
        "not_available" -> ChatNotice.PROMPT_SOURCE_OFF.marker()
        "not_configured", "source_changed", "unauthorized" -> ChatNotice.PROMPT_SOURCE_CHANGED.marker()
        else -> error.message?.takeIf { api.serverAuthored && it == api.message } ?: fallback
    }
}
