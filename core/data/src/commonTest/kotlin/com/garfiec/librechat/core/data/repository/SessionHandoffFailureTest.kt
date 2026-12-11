package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import kotlin.test.Test
import kotlin.test.assertEquals

/** The `code` a refused handoff request carries (upstream `handoffHttp.ts`). */
class SessionHandoffFailureTest {

    private fun refused(status: Int, body: String?) = Result.Error(ApiException(statusCode = status, message = "x", body = body))

    @Test
    fun each_code_maps_to_its_failure() {
        assertEquals(HandoffFailure.DENIED, refused(403, """{"code":"HANDOFF_DENIED"}""").handoffFailure())
        assertEquals(
            HandoffFailure.DENIED_FRESH_PROPOSAL,
            refused(403, """{"code":"HANDOFF_DENIED","freshProposal":true}""").handoffFailure(),
        )
        assertEquals(HandoffFailure.INVALID, refused(400, """{"code":"HANDOFF_INVALID"}""").handoffFailure())
        assertEquals(HandoffFailure.UNCONFIRMED, refused(409, """{"code":"HANDOFF_UNCONFIRMED"}""").handoffFailure())
        assertEquals(HandoffFailure.UNAVAILABLE, refused(503, """{"code":"HANDOFF_UNAVAILABLE"}""").handoffFailure())
    }

    @Test
    fun a_bare_404_is_the_feature_off_and_anything_else_is_other() {
        assertEquals(HandoffFailure.DISABLED, refused(404, "Not Found").handoffFailure())
        assertEquals(HandoffFailure.OTHER, refused(500, "<html>").handoffFailure())
        assertEquals(HandoffFailure.OTHER, Result.Error(message = "offline").handoffFailure())
    }
}
