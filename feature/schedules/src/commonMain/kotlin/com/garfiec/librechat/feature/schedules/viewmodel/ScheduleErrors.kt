package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.schedule.ScheduleErrorCode

/** `501 SCHEDULES_NOT_SUPPORTED`: a clustered server, which reads and deletes schedules but never writes or runs them. */
internal val Result.Error.isClusteredRefusal: Boolean
    get() {
        val api = exception as? ApiException ?: return false
        return api.statusCode == HTTP_NOT_IMPLEMENTED ||
            ServerErrorCode.generationCodeOf(api.body) == ScheduleErrorCode.NOT_SUPPORTED
    }

private const val HTTP_NOT_IMPLEMENTED = 501
