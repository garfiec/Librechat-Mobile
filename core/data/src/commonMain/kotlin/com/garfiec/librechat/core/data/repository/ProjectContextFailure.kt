package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.error.ServerErrorCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Why a project instructions save or a file add/remove failed (v0.8.9-rc1). The PATCH answers a stale
 * revision with `{ message, code: "CHAT_PROJECT_CONFLICT" }`; `POST /:id/files` answers a bare 409
 * `{ error }` at the file cap and (with no RAG API) for files being off, plus coded refusals.
 */
sealed interface ProjectContextFailure {
    /** The instructions changed on another device since the draft's revision. */
    data object Conflict : ProjectContextFailure

    /** The project is gone (404). The screens showing it close. */
    data object NotFound : ProjectContextFailure

    /** The project already holds as many reference files as the server allows. */
    data object FileLimit : ProjectContextFailure

    /** Project files are off on the server: no RAG API, or `projects.files` turned off. */
    data object FilesOff : ProjectContextFailure

    /** Refused as invalid (400): over a length limit, or a file that can't be a project file. */
    data object Invalid : ProjectContextFailure

    /** Anything else: offline, a 5xx, an unexpected status. */
    data object Other : ProjectContextFailure
}

/** Upstream's 409 code for an instructions save based on a stale `contextRevision`. */
const val CHAT_PROJECT_CONFLICT_CODE = "CHAT_PROJECT_CONFLICT"

/**
 * Reads a failed instructions save. Only a 409 that carries [CHAT_PROJECT_CONFLICT_CODE] is a
 * conflict; the code is read with `generationCodeOf`, which never falls back to the `error` prose.
 */
fun Result.Error.toProjectContextFailure(): ProjectContextFailure {
    val api = exception as? ApiException ?: return ProjectContextFailure.Other
    return when (api.statusCode) {
        HTTP_NOT_FOUND -> ProjectContextFailure.NotFound
        HTTP_BAD_REQUEST -> ProjectContextFailure.Invalid
        HTTP_CONFLICT ->
            if (ServerErrorCode.generationCodeOf(api.body) == CHAT_PROJECT_CONFLICT_CODE) {
                ProjectContextFailure.Conflict
            } else {
                ProjectContextFailure.Other
            }
        else -> ProjectContextFailure.Other
    }
}

/** Upstream's 409 code for a project create refused at `projects.maxProjectsPerUser`. */
const val CHAT_PROJECT_LIMIT_CODE = "CHAT_PROJECT_LIMIT"

/** Upstream's 403 code for a file add while `projects.files` is off. */
const val CHAT_PROJECT_FILES_OFF_CODE = "CHAT_PROJECT_FILES_OFF"

/**
 * The bare 409 `error` a file add gets while the server has no RAG API. It carries no `code`, and the
 * route's other bare 409 is the file limit, so this sentence is the only way to tell them apart.
 */
const val PROJECT_FILE_SEARCH_DISABLED_ERROR = "Project file search is disabled"

/** Whether a failed project create was refused at the per-user project cap. */
fun Result.Error.isProjectLimitReached(): Boolean {
    val api = exception as? ApiException ?: return false
    return api.statusCode == HTTP_CONFLICT && ServerErrorCode.generationCodeOf(api.body) == CHAT_PROJECT_LIMIT_CODE
}

/**
 * Reads a failed file add: on that route a bare 409 is the file limit, unless it is the RAG-off
 * refusal; a 403 with [CHAT_PROJECT_FILES_OFF_CODE] is project files turned off.
 */
fun Result.Error.toProjectFileAddFailure(): ProjectContextFailure {
    val api = exception as? ApiException ?: return ProjectContextFailure.Other
    val code = ServerErrorCode.generationCodeOf(api.body)
    return when {
        api.statusCode == HTTP_NOT_FOUND -> ProjectContextFailure.NotFound
        api.statusCode == HTTP_BAD_REQUEST -> ProjectContextFailure.Invalid
        api.statusCode == HTTP_FORBIDDEN && code == CHAT_PROJECT_FILES_OFF_CODE -> ProjectContextFailure.FilesOff
        api.statusCode == HTTP_CONFLICT && code == null && errorText(api.body) == PROJECT_FILE_SEARCH_DISABLED_ERROR ->
            ProjectContextFailure.FilesOff
        api.statusCode == HTTP_CONFLICT && code == null -> ProjectContextFailure.FileLimit
        else -> ProjectContextFailure.Other
    }
}

private fun errorText(body: String?): String? =
    runCatching { (Json.parseToJsonElement(body.orEmpty()) as? JsonObject)?.get("error") as? JsonPrimitive }
        .getOrNull()?.contentOrNull

private const val HTTP_BAD_REQUEST = 400
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404
private const val HTTP_CONFLICT = 409
