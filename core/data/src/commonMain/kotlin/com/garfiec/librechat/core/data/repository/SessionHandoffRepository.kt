package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.handoff.HandoffConfirmation
import com.garfiec.librechat.core.model.handoff.HandoffDraft
import com.garfiec.librechat.core.model.handoff.HandoffErrorCode
import com.garfiec.librechat.core.model.handoff.HandoffProposal
import com.garfiec.librechat.core.model.handoff.HandoffReceipt
import com.garfiec.librechat.core.network.api.SessionHandoffApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Session handoff (0.8.10-rc1). Server-only state: nothing is cached. */
class SessionHandoffRepository(
    private val api: SessionHandoffApi,
) {
    suspend fun propose(draft: HandoffDraft): Result<HandoffProposal> = safeApiCall { api.propose(draft) }

    suspend fun confirm(id: String, input: String): Result<HandoffConfirmation> = safeApiCall { api.confirm(id, input) }

    suspend fun receipt(id: String): Result<HandoffReceipt> = safeApiCall { api.receipt(id) }
}

/** Why a handoff request was refused, from its `code` (upstream `handoffHttp.ts`). */
enum class HandoffFailure {
    /** 403 on a confirmation whose proposal the server has retired: a new one must be drafted. */
    DENIED_FRESH_PROPOSAL,
    DENIED,
    INVALID,
    UNCONFIRMED,
    UNAVAILABLE,

    /** The feature is off on the server (the whole router answers 404). */
    DISABLED,

    /** No answer, or one without a handoff code. */
    OTHER,
}

fun Result.Error.handoffFailure(): HandoffFailure {
    val api = exception as? ApiException ?: return HandoffFailure.OTHER
    return when (ServerErrorCode.from(api.body)) {
        HandoffErrorCode.DENIED -> if (api.body.freshProposal()) HandoffFailure.DENIED_FRESH_PROPOSAL else HandoffFailure.DENIED
        HandoffErrorCode.INVALID -> HandoffFailure.INVALID
        HandoffErrorCode.UNCONFIRMED -> HandoffFailure.UNCONFIRMED
        HandoffErrorCode.UNAVAILABLE -> HandoffFailure.UNAVAILABLE
        else -> if (api.statusCode == HTTP_NOT_FOUND) HandoffFailure.DISABLED else HandoffFailure.OTHER
    }
}

@Suppress("TooGenericExceptionCaught") // an unreadable body is not a fresh-proposal refusal
private fun String?.freshProposal(): Boolean = try {
    ((this?.let(Json::parseToJsonElement) as? JsonObject)?.get("freshProposal") as? JsonPrimitive)?.booleanOrNull == true
} catch (_: Exception) {
    false
}

private const val HTTP_NOT_FOUND = 404
