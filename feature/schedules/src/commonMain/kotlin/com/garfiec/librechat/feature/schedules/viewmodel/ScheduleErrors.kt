package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.schedule.ScheduleDisabledReason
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

/**
 * Why Run now started nothing, from the refusal's `skipped` code (409, or 429 for `rate_limited`); null
 * for any other refusal. A code without words of its own never shows the server's text, which names it raw.
 */
internal val Result.Error.runSkippedNotice: SchedulesListNotice?
    get() = skipped?.let { RUN_SKIPPED_NOTICES[it] ?: SchedulesListNotice.RUN_FAILED }

/** A run, save or switch the server refused for want of a background sign-in. */
internal val Result.Error.needsBackgroundSignIn: Boolean
    get() = skipped == ScheduleErrorCode.SKIPPED_SIGN_IN_REQUIRED

private val Result.Error.skipped: String?
    get() {
        val body = (exception as? ApiException)?.body ?: return null
        return runCatching { Json.parseToJsonElement(body).jsonObject["skipped"]?.jsonPrimitive?.contentOrNull }.getOrNull()
    }

/** MIRRORED from upstream `RUN_SKIPPED_LABELS` (scripts/mirrors.json). */
private val RUN_SKIPPED_NOTICES = mapOf(
    ScheduleErrorCode.SKIPPED_SIGN_IN_REQUIRED to SchedulesListNotice.SIGN_IN_REQUIRED,
    "overlap" to SchedulesListNotice.RUN_OVERLAP,
    "balance" to SchedulesListNotice.RUN_BALANCE,
    "capacity" to SchedulesListNotice.RUN_CAPACITY,
    "rate_limited" to SchedulesListNotice.RUN_RATE_LIMITED,
    ScheduleDisabledReason.AGENT_DELETED to SchedulesListNotice.AGENT_DELETED,
    ScheduleDisabledReason.PERMISSION_REVOKED to SchedulesListNotice.PERMISSION_REVOKED,
    ScheduleDisabledReason.PROJECT_DELETED to SchedulesListNotice.PROJECT_DELETED,
    ScheduleDisabledReason.PROJECT_REQUIRED to SchedulesListNotice.PROJECT_REQUIRED,
)

private const val HTTP_NOT_IMPLEMENTED = 501
