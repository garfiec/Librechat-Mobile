package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.schedule.ScheduleErrorCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** `501 SCHEDULES_NOT_SUPPORTED`: a clustered server, which reads and deletes schedules but never writes or runs them. */
internal val Result.Error.isClusteredRefusal: Boolean
    get() {
        val api = exception as? ApiException ?: return false
        return api.statusCode == HTTP_NOT_IMPLEMENTED ||
            ServerErrorCode.generationCodeOf(api.body) == ScheduleErrorCode.NOT_SUPPORTED
    }

/** Run now's `409 { skipped: "sign_in_required" }`: the schedule needs a background sign-in, stored on the web. */
internal val Result.Error.isSignInRequired: Boolean
    get() {
        val body = (exception as? ApiException)?.body ?: return false
        val skipped = runCatching { Json.parseToJsonElement(body).jsonObject["skipped"]?.jsonPrimitive?.contentOrNull }
            .getOrNull()
        return skipped == ScheduleErrorCode.SKIPPED_SIGN_IN_REQUIRED
    }

private const val HTTP_NOT_IMPLEMENTED = 501
