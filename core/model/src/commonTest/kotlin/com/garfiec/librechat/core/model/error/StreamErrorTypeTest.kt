package com.garfiec.librechat.core.model.error

import com.garfiec.librechat.core.model.code.CodeWorkspaceUnavailableReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StreamErrorTypeTest {

    /**
     * The exact shape a v0.8.8-rc1 model-not-found failure arrives in: not a typed payload at
     * all, but provider JSON with a LangChain troubleshooting URL buried in the prose.
     */
    private val modelNotFoundInBand = """
        {"error":{"message":"404 {\"error\":{\"message\":\"The model `gpt-5-nonexistent` does not
        exist or you do not have access to it.\",\"type\":\"invalid_request_error\"}}
        Troubleshooting URL: https://js.langchain.com/docs/troubleshooting/errors/MODEL_NOT_FOUND/"}}
    """.trimIndent()

    @Test
    fun the_in_band_error_part_classifies_the_same_as_the_stream_end_reason() {
        // The failure reaches the user twice over: as the reason the run ended, and as an `error`
        // content part on the persisted assistant message. rc1 persists that message with
        // `error: false` and no text, so on a reopened conversation the part is the ONLY record
        // of it. Classify at one site only and the thread renders the raw payload above while the
        // snackbar shows the actionable sentence for the very same error.
        assertEquals(StreamErrorType.MODEL_NOT_FOUND, StreamErrorType.parse(modelNotFoundInBand))
        assertEquals(StreamErrorType.MODEL_NOT_FOUND.marker, StreamErrorType.markerOrText(modelNotFoundInBand))
    }

    @Test
    fun an_unrecognized_payload_becomes_the_generic_marker_with_its_own_message_as_detail() {
        val future = """{"type":"some_code_this_build_has_never_heard_of","message":"Upstream said no"}"""
        assertNull(StreamErrorType.parse(future))
        assertEquals(StreamErrorType.UNRECOGNIZED_MARKER, StreamErrorType.markerOrText(future))
        assertEquals("Upstream said no", StreamErrorType.unrecognizedDetail(future))

        val bare = """{"type":"agent_retired_forever"}"""
        assertEquals(StreamErrorType.UNRECOGNIZED_MARKER, StreamErrorType.markerOrText(bare))
        assertEquals(bare, StreamErrorType.unrecognizedDetail(bare))

        val envelope = """{"error":{"type":"invalid_request_error","message":"Bad tool schema"}}"""
        assertEquals(StreamErrorType.UNRECOGNIZED_MARKER, StreamErrorType.markerOrText(envelope))
        assertEquals("Bad tool schema", StreamErrorType.unrecognizedDetail(envelope))

        assertNull(StreamErrorType.unrecognizedDetail("""{"type":"agent_not_found"}"""))
        assertNull(StreamErrorType.unrecognizedDetail("No payload here."))

        val prose = "The provider is temporarily unavailable. Try again shortly."
        assertEquals(prose, StreamErrorType.markerOrText(prose))
    }

    @Test
    fun a_typed_payload_still_classifies_through_the_shared_entry_point() {
        val typed = """{"type":"resource_recovery_required","message":"Files could not be restored"}"""
        assertEquals(
            StreamErrorType.RESOURCE_RECOVERY_REQUIRED.marker,
            StreamErrorType.markerOrText(typed),
        )
    }

    @Test
    fun a_blank_error_part_stays_blank() {
        // `part.error ?: part.text.orEmpty()` can legitimately be empty; classifying it must not
        // invent a marker, and the render site draws nothing rather than an empty localized card.
        assertNull(StreamErrorType.parse(""))
        assertEquals("", StreamErrorType.markerOrText(""))
    }

    @Test
    fun the_url_pattern_does_not_fire_on_a_neighbouring_langchain_error_code() {
        // The rc1 fallback is matched by URL, which makes over-matching the risk: every LangChain
        // troubleshooting link shares the prefix.
        val other = "Troubleshooting URL: https://js.langchain.com/docs/troubleshooting/errors/INVALID_TOOL_RESULTS/"
        assertNull(StreamErrorType.parse(other))
    }

    @Test
    fun the_v088_rc2_codes_classify_off_the_typed_payload() {
        // Wire values copied from upstream `ErrorTypes` (packages/data-provider/src/config.ts),
        // except SHARE_LIMIT, which is a `ViolationTypes` member upstream's error registry keys
        // off the same `type` field.
        val expected = mapOf(
            "model_rate_limit" to StreamErrorType.MODEL_RATE_LIMIT,
            "final_context_overflow" to StreamErrorType.FINAL_CONTEXT_OVERFLOW,
            "compaction_skipped" to StreamErrorType.COMPACTION_SKIPPED,
            "compaction_failed" to StreamErrorType.COMPACTION_FAILED,
            "auth_rate_limited" to StreamErrorType.AUTH_RATE_LIMITED,
            "auth_banned" to StreamErrorType.AUTH_BANNED,
            "auth_cross_origin" to StreamErrorType.AUTH_CROSS_ORIGIN,
            "share_limit" to StreamErrorType.SHARE_LIMIT,
        )
        expected.forEach { (wire, type) ->
            assertEquals(type, StreamErrorType.parse("""{"type":"$wire","message":"server text"}"""))
            assertEquals(type.marker, StreamErrorType.markerOrText("""{"type":"$wire"}"""))
        }
    }

    /**
     * The `text` of the error turn upstream's `denyRequest` writes, exactly as the middleware
     * builds it: `JSON.stringify` of the violation object. Wire values are upstream
     * `ViolationTypes` (`packages/data-provider/src/config.ts`), plus `ErrorTypes.MODERATION`.
     */
    @Test
    fun a_refused_send_classifies_off_the_refusal_text() {
        val expected = mapOf(
            """{"type":"message_limit","max":40,"limiter":"ip","windowInMinutes":1,""" +
                """"resetAt":1760000000000,"retryAfterSeconds":42}""" to StreamErrorType.MESSAGE_LIMIT,
            """{"type":"ban"}""" to StreamErrorType.BAN,
            """{"type":"moderation"}""" to StreamErrorType.MODERATION,
            """{"type":"convo_access","error":"User not authorized for this conversation"}""" to
                StreamErrorType.CONVO_ACCESS,
        )
        expected.forEach { (text, type) ->
            assertEquals(type.marker, StreamErrorType.refusalMarker(text))
        }
    }

    @Test
    fun a_message_limit_refusal_carries_its_retry_wait() {
        // The shape messageLimiters.js writes, getRateLimitReset's two fields spread in.
        val raw = """{"type":"message_limit","max":40,"limiter":"ip","windowInMinutes":60,""" +
            """"resetAt":1760000000000,"retryAfterSeconds":2700}"""
        assertEquals(2700L, StreamErrorType.messageLimitRetryAfterSeconds(raw))
    }

    @Test
    fun a_retry_wait_is_only_read_where_it_is_trustworthy() {
        // Longer than one window: no reset can lie that far out, so the number is garbage.
        assertNull(
            StreamErrorType.messageLimitRetryAfterSeconds(
                """{"type":"message_limit","windowInMinutes":1,"retryAfterSeconds":3600}""",
            ),
        )
        // Absent, zero, or quoted: nothing to say.
        assertNull(StreamErrorType.messageLimitRetryAfterSeconds("""{"type":"message_limit","windowInMinutes":1}"""))
        assertNull(StreamErrorType.messageLimitRetryAfterSeconds("""{"type":"message_limit","retryAfterSeconds":0}"""))
        assertNull(StreamErrorType.messageLimitRetryAfterSeconds("""{"type":"message_limit","retryAfterSeconds":"60"}"""))
        // Another code's field is not a message-limit wait.
        assertNull(StreamErrorType.messageLimitRetryAfterSeconds("""{"type":"share_limit","retryAfterSeconds":60}"""))
    }

    @Test
    fun a_prose_refusal_has_no_marker() {
        // moderateText's catch denies with a bare sentence; it must reach the user as the server's
        // text, never as a guessed code.
        assertNull(StreamErrorType.refusalMarker("error in moderation check"))
    }

    /**
     * The shape rc2's terminal-run handler actually composes: prose, a newline, then the payload
     * (`packages/api/src/agents/failures/terminal.ts`). A case built from a bare JSON object
     * passes whether or not `parse` can find an EMBEDDED payload, which is how a mapped type can
     * still reach the user as raw JSON in the assistant message body.
     */
    @Test
    fun a_payload_prefixed_with_prose_still_classifies() {
        val raw = "The model provider could not complete this request.\n" +
            """{"type":"upstream_model_error","status":503}"""

        assertEquals(StreamErrorType.UPSTREAM_MODEL_ERROR, StreamErrorType.parse(raw))
        assertEquals(StreamErrorType.UPSTREAM_MODEL_ERROR.marker, StreamErrorType.markerOrText(raw))
    }

    /** `resolveModelStreamError` (packages/api/src/agents/errors.ts): fallback prose, then the typed payload. */
    @Test
    fun model_stream_closed_and_stalled_classify_off_the_prose_prefixed_payload() {
        val closed = "The model provider closed the connection before the response finished. Try again.\n" +
            """{"type":"model_stream_closed"}"""
        val stalled = "The model provider stopped sending the response, and the request timed out. Try again.\n" +
            """{"type":"model_stream_stalled"}"""

        assertEquals(StreamErrorType.MODEL_STREAM_CLOSED.marker, StreamErrorType.markerOrText(closed))
        assertEquals(StreamErrorType.MODEL_STREAM_STALLED.marker, StreamErrorType.markerOrText(stalled))
    }

    /** `getChatProjectTurnFailure` (packages/api/src/projects/turn.ts), v0.8.9-rc1. */
    @Test
    fun a_start_post_refused_for_project_context_maps_to_its_marker() {
        val changed =
            """{"code":"PROJECT_RESOURCES_CHANGED","retryable":true,"error":"Project files changed. Please retry."}"""
        val gone = """{"error":"Conversation context unavailable"}"""

        assertEquals(StreamErrorType.PROJECT_RESOURCES_CHANGED.marker, StreamErrorType.startFailureMarker(changed, 409))
        assertEquals(StreamErrorType.PROJECT_CONTEXT_UNAVAILABLE.marker, StreamErrorType.startFailureMarker(gone, 404))
        // The sentence alone, on another status, is not this failure.
        assertNull(StreamErrorType.startFailureMarker(gone, 400))
        assertNull(StreamErrorType.startFailureMarker("""{"error":"Conversation not found"}""", 404))
        assertNull(StreamErrorType.parse(changed))
    }

    /** `assertForegroundAppendReady` and `requireAssistantProtectionRequest`, 0.9.0-rc1. */
    @Test
    fun a_start_post_refused_for_a_moved_branch_or_reply_protection_maps_to_its_marker() {
        val moved = """{"code":"COMPLETION_BRANCH_CHANGED","error":"Refresh the conversation before sending another message."}"""
        val assistant = """{"code":"assistant_output_unsupported","error":"content_filter_block",""" +
            """"message":"Start a regular text-only Agent turn"}"""
        val tool = """{"code":"tool_output_unsupported","error":"content_filter_block","message":"Start a new text-only Agent chat"}"""

        assertEquals(StreamErrorType.COMPLETION_BRANCH_CHANGED.marker, StreamErrorType.startFailureMarker(moved, 409))
        assertEquals(StreamErrorType.ASSISTANT_OUTPUT_UNSUPPORTED.marker, StreamErrorType.startFailureMarker(assistant, 400))
        assertEquals(StreamErrorType.TOOL_OUTPUT_UNSUPPORTED.marker, StreamErrorType.startFailureMarker(tool, 400))
        assertNull(StreamErrorType.parse(assistant))
    }

    /** `accessDenied` / `notFound` (`packages/api/src/middleware/access.ts`): the cause rides under `type`. */
    @Test
    fun a_start_post_refused_by_the_agent_check_maps_to_its_marker() {
        val denied = """{"error":"Forbidden","message":"Insufficient permissions to access this agent","type":"agent_access"}"""
        val gone = """{"error":"Not Found","message":"agent not found","type":"agent_not_found"}"""

        assertEquals(StreamErrorType.AGENT_ACCESS.marker, StreamErrorType.startFailureMarker(denied, 403))
        assertEquals(StreamErrorType.AGENT_NOT_FOUND.marker, StreamErrorType.startFailureMarker(gone, 404))
        assertNull(StreamErrorType.startFailureMarker("""{"error":"Forbidden","message":"Insufficient permissions"}""", 403))
    }

    /** `getRetiredConversationRefusal` and `withRetiredEndpointGuard`, 0.9.0-rc1. */
    @Test
    fun a_start_post_refused_for_a_retired_endpoint_maps_to_its_marker() {
        val readOnly = """{"code":"CONVERSATION_ENDPOINT_RETIRED",""" +
            """"error":"This conversation is read-only. Start a new chat to continue."}"""
        val gone = """{"message":"This chat endpoint has been retired"}"""

        assertEquals(StreamErrorType.CONVERSATION_ENDPOINT_RETIRED.marker, StreamErrorType.startFailureMarker(readOnly, 409))
        assertEquals(StreamErrorType.CONVERSATION_ENDPOINT_RETIRED.marker, StreamErrorType.startFailureMarker(gone, 410))
        assertNull(StreamErrorType.startFailureMarker(gone, 400))
        assertNull(StreamErrorType.parse(readOnly))
    }

    @Test
    fun the_no_answer_and_withheld_types_parse_from_a_run_failure() {
        assertEquals(StreamErrorType.OUTPUT_BUDGET_EXHAUSTED, StreamErrorType.parse("""{"type":"output_budget_exhausted"}"""))
        assertEquals(StreamErrorType.MODEL_TOOL_CALL_FAILED, StreamErrorType.parse("""{"type":"model_tool_call_failed"}"""))
        assertEquals(StreamErrorType.MODEL_NO_ANSWER, StreamErrorType.parse("""{"type":"model_no_answer"}"""))
        assertEquals(StreamErrorType.AGENT_NOT_FOUND, StreamErrorType.parse("""{"code":"agent_not_found"}"""))
        assertEquals(StreamErrorType.SUBSCRIPTION_RUN_REFUSED, StreamErrorType.parse("""{"type":"subscription_run_refused"}"""))
        assertEquals(StreamErrorType.ASSISTANT_OUTPUT_WITHHELD, StreamErrorType.parse("""{"type":"assistant_output_withheld"}"""))
        assertEquals(StreamErrorType.TOOL_OUTPUT_WITHHELD, StreamErrorType.parse("""{"type":"tool_output_withheld"}"""))
        assertEquals(StreamErrorType.ASSISTANT_OUTPUT_BLOCKED, StreamErrorType.parse("""{"type":"assistant_output_blocked"}"""))
    }

    /** `PROJECT_CONTEXT_CHANGED_REASON` / `PROJECT_CONTEXT_CHANGED_RESPONSE` (`packages/api/src/projects/resume.ts`). */
    @Test
    fun the_resume_project_context_reason_maps_to_its_marker() {
        val reason = "Project context changed before approval could be resumed"
        val conflict = """{"code":"PROJECT_CONTEXT_CHANGED","error":"Project context changed; start a new turn."}"""

        assertEquals("stream_error:PROJECT_CONTEXT_CHANGED", StreamErrorType.markerOrText(reason))
        assertNull(StreamErrorType.parse(reason))
        // The resume 409's code is read at that one site, never from a run's error text.
        assertEquals(StreamErrorType.UNRECOGNIZED_MARKER, StreamErrorType.markerOrText(conflict))
        assertEquals("Project context changed; start a new turn.", StreamErrorType.unrecognizedDetail(conflict))
    }

    /** `GenerationAdmissionDeniedError` / `GenerationAdmissionUnavailableError` (IJobStore.ts). */
    @Test
    fun a_start_post_refused_at_generation_admission_maps_to_its_marker() {
        val deleting = """{"error":"Account deletion is in progress","code":"ACCOUNT_DELETION_IN_PROGRESS"}"""
        val unavailable = """{"error":"Generation admission could not be verified","code":"GENERATION_ADMISSION_UNAVAILABLE"}"""

        assertEquals(StreamErrorType.ACCOUNT_DELETION_IN_PROGRESS.marker, StreamErrorType.startFailureMarker(deleting, 409))
        assertEquals(
            StreamErrorType.GENERATION_ADMISSION_UNAVAILABLE.marker,
            StreamErrorType.startFailureMarker(unavailable, 503),
        )
        assertNull(StreamErrorType.parse(deleting))
    }

    /** `getInitializationFailure` + `getAgentErrorMetadata` (api/server/controllers/agents/request.js). */
    @Test
    fun a_start_post_refused_for_mcp_auth_maps_to_its_marker_only_at_that_site() {
        val rejected = """{"status":403,"code":"MCP_AUTHENTICATION_REJECTED","retryable":false,"error":"denied"}"""
        val refresh = """{"status":503,"code":"MCP_AUTHENTICATION_REFRESH_FAILED","retryable":true,"error":"later"}"""

        assertEquals(StreamErrorType.MCP_AUTHENTICATION_REJECTED.marker, StreamErrorType.startFailureMarker(rejected))
        assertEquals(StreamErrorType.MCP_AUTHENTICATION_REFRESH_FAILED.marker, StreamErrorType.startFailureMarker(refresh))
        assertNull(StreamErrorType.startFailureMarker("""{"code":"RUN_REPLACED"}"""))
        assertNull(StreamErrorType.startFailureMarker("""{"error":"MCP_AUTHENTICATION_REJECTED"}"""))
        assertNull(StreamErrorType.startFailureMarker(null))
        // In a run's error text the server's own sentence is the useful part; parse leaves it alone.
        assertNull(StreamErrorType.parse("Reconnect GitHub. $rejected"))
    }

    /** Braces in the prose must not swallow the payload: the span is BALANCED, not outermost-pair. */
    @Test
    fun braces_in_the_prose_do_not_break_the_extraction() {
        val raw = """Template {placeholder} failed. {"type":"empty_messages"}"""

        assertEquals(StreamErrorType.EMPTY_MESSAGES, StreamErrorType.parse(raw))
    }

    /**
     * Upstream reads `code ?? type` and then unwraps an `error` envelope.
     * `CodeWorkspaceSelectionError` names itself under `code` and never under `type`.
     */
    @Test
    fun the_identifier_is_read_from_code_and_from_an_error_envelope() {
        assertEquals(
            StreamErrorType.CODE_WORKSPACE_UNAVAILABLE,
            StreamErrorType.parse("""{"code":"code_workspace_unavailable","status":409}"""),
        )
        assertEquals(
            StreamErrorType.MODERATION,
            StreamErrorType.parse("""{"error":{"type":"moderation"}}"""),
        )
    }

    /**
     * Upstream gates the envelope on `topLevelKey == null`, so a top-level identifier it does not
     * recognize is FINAL and the provider's own sentence is what the user reads. Resolving through
     * the lookup table first and searching on for a hit instead reports a content-filter block for
     * an ordinary invalid-request error.
     */
    @Test
    fun an_unrecognized_top_level_identifier_stops_the_search() {
        assertNull(
            StreamErrorType.parse(
                """{"type":"invalid_request_error","error":{"type":"moderation"}}""",
            ),
        )
        // …and one that IS recognized still wins over the envelope beneath it.
        assertEquals(
            StreamErrorType.EMPTY_MESSAGES,
            StreamErrorType.parse("""{"type":"empty_messages","error":{"type":"moderation"}}"""),
        )
    }

    /**
     * The walk resumes past each span it parsed, not one character into it. Re-entering offers a
     * payload's own children as top-level payloads, which is the same fall-through by another
     * route — here the nested `moderation` would be reached as if it stood alone.
     */
    @Test
    fun the_walk_does_not_re_enter_a_span_it_already_parsed() {
        assertNull(
            StreamErrorType.parse(
                """Provider said: {"type":"invalid_request_error","error":{"type":"moderation"}}""",
            ),
        )
        // The span-advance on its own, with the envelope gate out of the picture: the top level
        // names no identifier and carries no `error` envelope, so upstream renders it
        // unclassified. Re-entering the span offers `{"type":"moderation"}` as a payload of its
        // own, at any nesting depth and under any key.
        assertNull(StreamErrorType.parse("""{"data":{"type":"moderation"}}"""))
    }

    /**
     * …and the advance skips only a span that PARSED. A brace run that is not JSON at all is
     * prose, and a real payload can sit inside one — skipping it would narrow the very widening
     * the walk exists for. (A run that DOES parse and names nothing is settled, exactly as
     * upstream's single-run `extractJson` settles it.)
     */
    @Test
    fun a_payload_nested_in_a_non_json_brace_run_is_still_found() {
        assertEquals(
            StreamErrorType.EMPTY_MESSAGES,
            StreamErrorType.parse("""Retry {1 2 3 {"type":"empty_messages"}} gave up."""),
        )
    }

    /** A message with no payload at all still degrades to the server's own text. */
    @Test
    fun prose_with_no_payload_is_left_alone() {
        val raw = "Something went wrong."

        assertNull(StreamErrorType.parse(raw))
        assertEquals(raw, StreamErrorType.markerOrText(raw))
    }

    @Test
    fun markers_round_trip_through_the_wire_value() {
        // `localizedStreamError` resolves a marker by matching the enum on `wire`, so a marker
        // this side mints has to be resolvable by that lookup for every entry.
        StreamErrorType.entries.forEach { type ->
            assertEquals(type.wire, type.marker.removePrefix(StreamErrorType.MARKER_PREFIX))
        }
    }

    @Test
    fun upstream_model_error_detail_carries_the_provider_message_and_status() {
        // The exact composition of packages/api/src/agents/failures/terminal.ts at v0.8.8-rc4.
        val raw = "Something went wrong.\n" +
            """{"type":"upstream_model_error","status":400,"message":"Gateway rejected: {bad} \"field\""}"""
        assertEquals(
            UpstreamModelErrorDetail(status = 400, message = "Gateway rejected: {bad} \"field\""),
            StreamErrorType.upstreamModelErrorDetail(raw),
        )
        assertEquals(StreamErrorType.UPSTREAM_MODEL_ERROR, StreamErrorType.parse(raw))
    }

    @Test
    fun a_classified_rate_limit_or_unknown_model_carries_the_gateway_info() {
        val info = "Budget exhausted. Waiting will not help."
        assertEquals(info, StreamErrorType.classifiedProviderInfo("""{"type":"model_rate_limit","info":"$info"}"""))
        assertEquals(info, StreamErrorType.classifiedProviderInfo("""{"type":"model_not_found","info":"$info"}"""))
        // Withheld under a content policy, and never sent by older servers.
        assertNull(StreamErrorType.classifiedProviderInfo("""{"type":"model_rate_limit"}"""))
        assertNull(StreamErrorType.classifiedProviderInfo("""{"type":"upstream_model_error","info":"$info"}"""))
    }

    @Test
    fun upstream_model_error_detail_tolerates_a_missing_message_or_status() {
        // Pre-rc4 servers, and rc4 with a content policy active, send no message.
        assertEquals(
            UpstreamModelErrorDetail(status = 503, message = null),
            StreamErrorType.upstreamModelErrorDetail("""x\n{"type":"upstream_model_error","status":503}"""),
        )
        assertEquals(
            UpstreamModelErrorDetail(status = null, message = null),
            StreamErrorType.upstreamModelErrorDetail("""{"type":"upstream_model_error","message":"  "}"""),
        )
    }

    @Test
    fun upstream_model_error_detail_reads_the_envelope_that_named_it() {
        // Upstream hands its renderer the `error` envelope when the type lives there.
        assertEquals(
            UpstreamModelErrorDetail(status = 502, message = "Bad gateway from proxy"),
            StreamErrorType.upstreamModelErrorDetail(
                """{"error":{"type":"upstream_model_error","status":502,"message":"Bad gateway from proxy"}}""",
            ),
        )
    }

    @Test
    fun upstream_model_error_detail_ignores_a_status_that_is_not_a_finite_whole_number() {
        for (status in listOf("\"NaN\"", "\"Infinity\"", "1e20", "429.5")) {
            assertEquals(
                UpstreamModelErrorDetail(status = null, message = null),
                StreamErrorType.upstreamModelErrorDetail("""{"type":"upstream_model_error","status":$status}"""),
                "status $status",
            )
        }
    }

    @Test
    fun upstream_model_error_detail_is_null_for_every_other_error() {
        assertNull(StreamErrorType.upstreamModelErrorDetail("""{"type":"model_rate_limit","message":"slow down"}"""))
        assertNull(StreamErrorType.upstreamModelErrorDetail("plain prose"))
        assertNull(StreamErrorType.upstreamModelErrorDetail(""))
        // Classified as model-not-found by the legacy prose check, so no provider detail either.
        assertNull(
            StreamErrorType.upstreamModelErrorDetail(
                """see https://js.langchain.com/docs/troubleshooting/errors/MODEL_NOT_FOUND/ """ +
                    """{"type":"upstream_model_error","message":"no such model"}""",
            ),
        )
    }

    @Test
    fun readsTheCodeWorkspaceRejectionReason() {
        val start = """{"status":409,"code":"code_workspace_unavailable","reason":"locked",""" +
            """"error":"This conversation already has a different code environment decision."}"""
        assertEquals(CodeWorkspaceUnavailableReason.LOCKED, StreamErrorType.codeWorkspaceReason(start))
        for (reason in CodeWorkspaceUnavailableReason.entries) {
            assertEquals(
                reason,
                StreamErrorType.codeWorkspaceReason("""{"code":"code_workspace_unavailable","reason":"${reason.wire}"}"""),
            )
        }
        assertNull(StreamErrorType.codeWorkspaceReason("""{"code":"code_workspace_unavailable","reason":"new"}"""))
        assertNull(StreamErrorType.codeWorkspaceReason("""{"code":"code_workspace_unavailable"}"""))
        assertNull(StreamErrorType.codeWorkspaceReason("""{"type":"message_limit","reason":"locked"}"""))
    }

    @Test
    fun aCodeWorkspaceMarkerCarriesItsReasonOnEveryPath() {
        val body = """{"status":409,"code":"code_workspace_unavailable","reason":"missing","error":"gone"}"""
        val expected = StreamErrorType.CODE_WORKSPACE_UNAVAILABLE.marker + StreamErrorType.ARG_SEPARATOR + "missing"
        assertEquals(expected, StreamErrorType.markerOrText(body))
        assertEquals(expected, StreamErrorType.startFailureMarker(body, 409))
        assertEquals(CodeWorkspaceUnavailableReason.MISSING, StreamErrorType.codeWorkspaceReasonOfMarker(expected))
        // No known reason: the bare marker, which still localizes to the generic copy.
        assertEquals(
            StreamErrorType.CODE_WORKSPACE_UNAVAILABLE.marker,
            StreamErrorType.markerOrText("""{"code":"code_workspace_unavailable"}"""),
        )
        assertNull(StreamErrorType.codeWorkspaceReasonOfMarker(StreamErrorType.CODE_WORKSPACE_UNAVAILABLE.marker))
    }

    /** `checkBalance` (packages/api/src/middleware) and the saved init failure in request.js. */
    @Test
    fun a_saved_balance_or_missing_mcp_tools_turn_maps_to_its_marker() {
        val balance = """{"type":"token_balance","balance":1722.2,"tokenCost":2826,"promptTokens":12,"generations":[]}"""
        val mcp = """{"status":503,"code":"AGENT_EXPECTED_MCP_TOOLS_UNAVAILABLE",""" +
            """"error":"Agent \"M\" is configured to use MCP tools, but none are available."}"""

        assertEquals(StreamErrorType.TOKEN_BALANCE.marker, StreamErrorType.markerOrText(balance))
        assertEquals(StreamErrorType.AGENT_EXPECTED_MCP_TOOLS_UNAVAILABLE.marker, StreamErrorType.markerOrText(mcp))
    }

    @Test
    fun the_v090_codes_classify_off_the_typed_payload() {
        // Wire values copied from upstream `ErrorTypes` (packages/data-provider/src/config.ts).
        val expected = mapOf(
            "endpoint_address_blocked" to StreamErrorType.ENDPOINT_ADDRESS_BLOCKED,
            "code_environment_refused" to StreamErrorType.CODE_ENVIRONMENT_REFUSED,
            "sdk_runtime_invalid" to StreamErrorType.SDK_RUNTIME_INVALID,
            "sdk_runtime_forbidden" to StreamErrorType.SDK_RUNTIME_FORBIDDEN,
            "sdk_runtime_unavailable" to StreamErrorType.SDK_RUNTIME_UNAVAILABLE,
            "sdk_runtime_tools_unsupported" to StreamErrorType.SDK_RUNTIME_TOOLS_UNSUPPORTED,
            "sdk_runtime_composition_unsupported" to StreamErrorType.SDK_RUNTIME_COMPOSITION_UNSUPPORTED,
            "a2a_unavailable" to StreamErrorType.A2A_UNAVAILABLE,
            "a2a_task_failed" to StreamErrorType.A2A_TASK_FAILED,
            "a2a_rejected" to StreamErrorType.A2A_REJECTED,
            "a2a_too_large" to StreamErrorType.A2A_TOO_LARGE,
            "a2a_files_unsupported" to StreamErrorType.A2A_FILES_UNSUPPORTED,
            "a2a_question_unsupported" to StreamErrorType.A2A_QUESTION_UNSUPPORTED,
            "a2a_history_unsupported" to StreamErrorType.A2A_HISTORY_UNSUPPORTED,
            "a2a_answer_revised" to StreamErrorType.A2A_ANSWER_REVISED,
        )
        expected.forEach { (wire, type) -> assertEquals(type, StreamErrorType.parse("""{"type":"$wire"}"""), wire) }
    }
}
