package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.events.EventSetupErrorCode
import com.garfiec.librechat.feature.schedules.viewmodel.EventSetupNotice.Kind

/** [name] is the provider the request was about, for the refusals that name it. */
internal fun Result.Error.setupNotice(name: String = ""): EventSetupNotice {
    val kind = when (eventErrorCode) {
        EventSetupErrorCode.INVALID -> Kind.INVALID
        EventSetupErrorCode.NOT_FOUND -> Kind.GONE
        EventSetupErrorCode.NOT_CONFIGURED -> Kind.NOT_CONFIGURED
        EventSetupErrorCode.APP_REFUSED -> Kind.APP_REFUSED
        EventSetupErrorCode.UNAVAILABLE -> Kind.UNREACHABLE
        EventSetupErrorCode.AUDIT, EventSetupErrorCode.LETTER_AUDIT -> Kind.NOT_RECORDED
        EventSetupErrorCode.SOURCE_LIMIT -> Kind.SOURCE_LIMIT
        EventSetupErrorCode.SOURCE_ROTATING -> Kind.SOURCE_ROTATING
        EventSetupErrorCode.SOURCE_SINGLE -> Kind.SOURCE_SINGLE
        EventSetupErrorCode.KIND_DISABLED -> Kind.KIND_DISABLED
        EventSetupErrorCode.TOKEN_INVALID -> Kind.TOKEN_REFUSED
        EventSetupErrorCode.INTEGRATION_UNUSABLE -> Kind.ACCOUNT_UNUSABLE
        EventSetupErrorCode.LETTER_INVALID, EventSetupErrorCode.LETTER_NOT_FOUND -> Kind.LETTER_GONE
        EventSetupErrorCode.LETTER_NOT_REQUEUEABLE -> Kind.LETTER_NOT_REPEATABLE
        EventSetupErrorCode.LETTER_NOT_DISMISSABLE -> Kind.LETTER_NOT_DISMISSABLE
        EventSetupErrorCode.LETTER_UNAVAILABLE -> Kind.QUEUE_UNAVAILABLE
        EventSetupErrorCode.FORBIDDEN -> Kind.FORBIDDEN
        else -> if ((exception as? ApiException)?.statusCode == HTTP_FORBIDDEN) Kind.FORBIDDEN else Kind.FAILED
    }
    return EventSetupNotice(kind, name)
}

private const val HTTP_FORBIDDEN = 403
