package com.garfiec.librechat.core.model.error

import com.garfiec.librechat.core.model.code.CodeWorkspaceUnavailableReason
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The typed `type` values the backend puts on a stream-error payload — upstream's `ErrorTypes`
 * (`packages/data-provider/src/config.ts`).
 *
 * The server used to swallow several of these and let the run continue on stale state; it now
 * raises them as typed errors and propagates them. Without a mapping a client renders the raw
 * JSON payload as the error text, which is how `{"type":"resource_recovery_required", …}` ends up
 * on screen where a sentence telling the user to reattach their files belongs.
 *
 * Only the codes with something ACTIONABLE to say are listed. That is the point of the type: an
 * unrecognized code must fall through to the generic message rather than being surfaced raw, so
 * adding a case is how a code stops being generic — never a requirement for one to be safe.
 *
 * The user-provided-key codes deliberately are NOT here. They route through [parseUserKeyError],
 * to a snackbar with a Settings action while streaming and to the thread's own key-error copy once
 * saved; listing them here would surface a live failure twice.
 */
enum class StreamErrorType(
    val wire: String,
    /**
     * False for a code that is only ever classified at one known site, never by [parse]. [parse]
     * reads `code` as well as `type`, so listing such a code there would also swallow the
     * server's own wording wherever the same code rides inside a run's error text.
     */
    private val classifiesPayload: Boolean = true,
) {
    /**
     * Required CodeAPI files could not be restored before the model ran.
     *
     * Recoverable only by the user: the files behind the run are gone, so retrying the same turn
     * fails identically until they are attached again.
     */
    RESOURCE_RECOVERY_REQUIRED("resource_recovery_required"),

    /** The model the turn asked for is not available on this deployment any more. */
    MISSING_MODEL("missing_model"),

    /**
     * The provider rejected the model as unknown.
     *
     * A typed `ErrorTypes` member from v0.8.8-rc2 onward. Servers at or below rc1 have no code for
     * it and instead embed a LangChain documentation URL in provider prose, which
     * [Companion.MODEL_NOT_FOUND_PATTERN] still matches.
     */
    MODEL_NOT_FOUND("model_not_found"),

    /** The provider throttled the request for exceeding a rate or spend allowance. */
    MODEL_RATE_LIMIT("model_rate_limit"),

    /** The provider accepted the request, then closed the connection before the response finished. */
    MODEL_STREAM_CLOSED("model_stream_closed"),

    /** The provider accepted the request, then sent nothing for longer than the response timeout. */
    MODEL_STREAM_STALLED("model_stream_stalled"),

    /** The models configuration has not loaded, so no model can be resolved yet. */
    MODELS_NOT_LOADED("models_not_loaded"),

    /** This endpoint's model list has not loaded. */
    ENDPOINT_MODELS_NOT_LOADED("endpoint_models_not_loaded"),

    /** The admin excluded this agent's provider. */
    INVALID_AGENT_PROVIDER("invalid_agent_provider"),

    /** The requester lacks permission on the selected agent; a start's 403 names it under `type`. */
    AGENT_ACCESS("agent_access"),

    /** The selected agent no longer exists; a start's 404 names it under `type`. */
    AGENT_NOT_FOUND("agent_not_found"),

    /** The model declined to answer on content-policy grounds. Not a failure to retry. */
    REFUSAL("refusal"),

    /** The model spent its whole output budget (on reasoning) before writing any answer text. */
    OUTPUT_BUDGET_EXHAUSTED("output_budget_exhausted"),

    /** The model hit its output token limit before finishing a tool call's arguments. */
    TOOL_CALL_TRUNCATED("tool_call_truncated"),

    /** The model stopped without an answer because it could not form a valid tool call. */
    MODEL_TOOL_CALL_FAILED("model_tool_call_failed"),

    /** The model stopped for an unusual reason without writing any answer text. */
    MODEL_NO_ANSWER("model_no_answer"),

    /** The prompt is longer than the model accepts. */
    INPUT_LENGTH("INPUT_LENGTH"),

    /**
     * The formatted provider payload still exceeded the context budget after pruning. Distinct
     * from [INPUT_LENGTH], which is the request the user can shorten: this one means the
     * conversation itself no longer fits.
     */
    FINAL_CONTEXT_OVERFLOW("final_context_overflow"),

    /** A manual compaction the graph declined to attempt; the history is untouched. */
    COMPACTION_SKIPPED("compaction_skipped"),

    /** A manual compaction whose summarizer produced nothing; the history is untouched. */
    COMPACTION_FAILED("compaction_failed"),

    /** The newest message's PDFs hold more pages than one request may carry. */
    DOCUMENT_PAGE_LIMIT("document_page_limit"),

    /** A spreadsheet went to Code Interpreter with no extracted text while Run Code is off. */
    CODE_INTERPRETER_SPREADSHEET_UNAVAILABLE("code_interpreter_spreadsheet_unavailable"),

    /** An agent-session recipient run reached its spend ceiling. */
    SESSION_RUN_BUDGET_EXHAUSTED("session_run_budget_exhausted"),

    /** An agent-session recipient run could not check its spend ceiling, so it did not start. */
    SESSION_RUN_BUDGET_UNAVAILABLE("session_run_budget_unavailable"),

    /** The request tripped the deployment's moderation. */
    MODERATION("moderation"),

    /** Sign-in was refused by a rate limiter rather than by bad credentials. */
    AUTH_RATE_LIMITED("auth_rate_limited"),

    /** Sign-in was refused because the account or the IP is banned. */
    AUTH_BANNED("auth_banned"),

    /**
     * The server's `requireSameOrigin` guard rejected an auth request as cross-site.
     *
     * The client's own diagnostic for breaking the header invariant recorded in `DISCOVERY.md`:
     * it is produced by sending `Origin` or `Sec-Fetch-Site`, which this app must never do.
     */
    AUTH_CROSS_ORIGIN("auth_cross_origin"),

    /**
     * Shared-link retrieval was rate-limited. Upstream's `ViolationTypes.SHARE_LIMIT`, which its
     * error registry keys off the same `type` field as the entries above.
     */
    SHARE_LIMIT("share_limit"),

    /**
     * The send was refused by the server's message rate limiter. `ViolationTypes.MESSAGE_LIMIT`.
     * Repeated violations escalate to [BAN].
     */
    MESSAGE_LIMIT("message_limit"),

    /** The send was refused because the account or the IP is banned. `ViolationTypes.BAN`. */
    BAN("ban"),

    /** The send named a conversation this account does not own. `ViolationTypes.CONVO_ACCESS`. */
    CONVO_ACCESS("convo_access"),

    /**
     * The SSE job 404'd — it completed, expired, or was deleted before this client subscribed.
     * Reconnecting or reopening the conversation is the resolution, not retrying the send.
     */
    STREAM_EXPIRED("stream_expired"),

    /**
     * An event subscription's run was not started or not continued: the subscription was off or
     * changed, lost what it needs, or the run had already ended.
     */
    SUBSCRIPTION_RUN_REFUSED("subscription_run_refused"),

    /**
     * The model provider itself failed the request — a 5xx, a timeout, a refusal to answer.
     *
     * Ordinary, not exotic: rc2's terminal-run handler raises it for every unattributed provider
     * failure, and composes its message as prose FOLLOWED by the JSON payload — which is why
     * [Companion.parse] extracts the JSON rather than requiring the whole string to be one.
     */
    UPSTREAM_MODEL_ERROR("upstream_model_error"),

    /**
     * Context pruning removed every message, so there was nothing left to send.
     *
     * Reached by an ordinary long conversation on a small window, not by a malformed request.
     */
    EMPTY_MESSAGES("empty_messages"),

    /**
     * The chat's attached-machine workspace decision was refused; the payload's `reason` says why
     * ([codeWorkspaceReason]). On the start POST's 409 and in-band on the stream.
     */
    CODE_WORKSPACE_UNAVAILABLE("code_workspace_unavailable"),

    /** A stateful code environment was asked for on a deployment that does not permit one. */
    STATEFUL_CODE_ENVIRONMENT_NOT_ALLOWED("stateful_code_environment_not_allowed"),

    /**
     * The send was refused because the user's balance does not cover it. `ViolationTypes.TOKEN_BALANCE`;
     * its payload carries `balance` and `tokenCost` in the server's units, which the copy leaves out.
     */
    TOKEN_BALANCE("token_balance"),

    /**
     * The agent is configured with MCP tools and none of them could be loaded (the server is
     * down, or the user lacks access). Upstream's `AGENT_EXPECTED_MCP_TOOLS_UNAVAILABLE`
     * (`packages/api/src/agents/errors.ts`), saved as the failed turn's `code`.
     */
    AGENT_EXPECTED_MCP_TOOLS_UNAVAILABLE("AGENT_EXPECTED_MCP_TOOLS_UNAVAILABLE"),

    /**
     * The chat start POST was refused 403 because an MCP server's credential for this user was
     * rejected (v0.8.8, `getAgentErrorMetadata`). The user has to reconnect; never retried.
     * Classified only from the start POST's body — see [startFailureMarker].
     */
    MCP_AUTHENTICATION_REJECTED(ServerErrorCode.MCP_AUTHENTICATION_REJECTED, classifiesPayload = false),

    /** The start POST's 503 counterpart: the MCP credential could not be refreshed. Retryable. */
    MCP_AUTHENTICATION_REFRESH_FAILED(ServerErrorCode.MCP_AUTHENTICATION_REFRESH_FAILED, classifiesPayload = false),

    /**
     * The chat start POST was refused 409 because a project chat's files changed while the turn was
     * starting (v0.8.9-rc1). Retryable. Classified only from the start POST — see [startFailureMarker].
     */
    PROJECT_RESOURCES_CHANGED(ServerErrorCode.PROJECT_RESOURCES_CHANGED, classifiesPayload = false),

    /**
     * The chat start POST was refused 404 because the chat's project could not be resolved
     * (v0.8.9-rc1): deleted, or not this user's. Classified only from the start POST.
     */
    PROJECT_CONTEXT_UNAVAILABLE("project_context_unavailable", classifiesPayload = false),

    /**
     * A project chat's context changed during a tool-approval or ask pause (v0.8.9-rc1), so the server
     * ended the run. Classified from the resume POST's 409 code and from the run's terminal sentence
     * ([PROJECT_CONTEXT_CHANGED_REASON]), never by [parse].
     */
    PROJECT_CONTEXT_CHANGED(ServerErrorCode.PROJECT_CONTEXT_CHANGED, classifiesPayload = false),

    /**
     * The chat start POST was refused 409 because the account is being deleted (generation
     * admission). Nothing ran. Classified only from the start POST.
     */
    ACCOUNT_DELETION_IN_PROGRESS(ServerErrorCode.ACCOUNT_DELETION_IN_PROGRESS, classifiesPayload = false),

    /**
     * The chat start POST was refused 503 because the server could not check generation admission.
     * Nothing ran; retryable. Classified only from the start POST.
     */
    GENERATION_ADMISSION_UNAVAILABLE(ServerErrorCode.GENERATION_ADMISSION_UNAVAILABLE, classifiesPayload = false),

    /**
     * The chat start POST was refused 409 because automatic completions added turns this client has
     * not loaded (0.9.0-rc1). Nothing ran; the chat is reloaded so the next send follows them.
     */
    COMPLETION_BRANCH_CHANGED(ServerErrorCode.COMPLETION_BRANCH_CHANGED, classifiesPayload = false),

    /**
     * The chat start POST was refused 400 by assistant reply protection: only a new text-only agents
     * turn is allowed (no regenerate, continue, edit, files or quotes). Classified only from the start POST.
     */
    ASSISTANT_OUTPUT_UNSUPPORTED(ServerErrorCode.ASSISTANT_OUTPUT_UNSUPPORTED, classifiesPayload = false),

    /** The tool output protection counterpart: only a new text-only agents chat is allowed. */
    TOOL_OUTPUT_UNSUPPORTED(ServerErrorCode.TOOL_OUTPUT_UNSUPPORTED, classifiesPayload = false),

    /**
     * A chat start refused because the conversation's endpoint (Assistants) is retired: the 409
     * [ServerErrorCode.CONVERSATION_ENDPOINT_RETIRED], or the uncoded 410 for a body naming it.
     * Classified only from the start POST.
     */
    CONVERSATION_ENDPOINT_RETIRED(ServerErrorCode.CONVERSATION_ENDPOINT_RETIRED, classifiesPayload = false),

    /** Reply protection withheld the reply: it could not pass the privacy checks. */
    ASSISTANT_OUTPUT_WITHHELD("assistant_output_withheld"),

    /** Tool output protection withheld a tool result that could not pass the privacy checks. */
    TOOL_OUTPUT_WITHHELD("tool_output_withheld"),

    /** Reply protection blocked the reply; only the approved text is kept. */
    ASSISTANT_OUTPUT_BLOCKED("assistant_output_blocked"),

    /** The custom endpoint's address is one this server does not allow. */
    ENDPOINT_ADDRESS_BLOCKED("endpoint_address_blocked"),

    /** The code environment the agent is set to use refused it or is not available. */
    CODE_ENVIRONMENT_REFUSED("code_environment_refused"),

    /** The runtime an agent runs on is set up wrong. */
    SDK_RUNTIME_INVALID("sdk_runtime_invalid"),

    /** The user may not use the runtime the agent runs on. */
    SDK_RUNTIME_FORBIDDEN("sdk_runtime_forbidden"),

    /** This server does not have the runtime the agent runs on. */
    SDK_RUNTIME_UNAVAILABLE("sdk_runtime_unavailable"),

    /** The agent runs on a remote agent, which takes no tools from here. */
    SDK_RUNTIME_TOOLS_UNSUPPORTED("sdk_runtime_tools_unsupported"),

    /** The agent's runtime cannot have subagents or handoffs. */
    SDK_RUNTIME_COMPOSITION_UNSUPPORTED("sdk_runtime_composition_unsupported"),

    /** The remote (A2A) agent could not be reached or stopped answering. */
    A2A_UNAVAILABLE("a2a_unavailable"),

    /** The remote agent failed the task. */
    A2A_TASK_FAILED("a2a_task_failed"),

    /** The remote agent refused the task or canceled it. */
    A2A_REJECTED("a2a_rejected"),

    /** The message or the answer is over the size limit for a remote agent. */
    A2A_TOO_LARGE("a2a_too_large"),

    /** The remote agent does not take the attached files. */
    A2A_FILES_UNSUPPORTED("a2a_files_unsupported"),

    /** The remote agent asked something this run could not put to the user. */
    A2A_QUESTION_UNSUPPORTED("a2a_question_unsupported"),

    /** The request carried earlier messages, which a remote agent cannot be given. */
    A2A_HISTORY_UNSUPPORTED("a2a_history_unsupported"),

    /**
     * The remote agent changed its answer after it was shown. The last part of a GOOD reply: a note,
     * never a failure (`MessageContentPart.isFailure`).
     */
    A2A_ANSWER_REVISED("a2a_answer_revised"),
    ;

    companion object {
        private val byWire = entries.filter { it.classifiesPayload }.associateBy { it.wire }

        /**
         * The marker for a chat start POST that failed up front with an MCP authentication code, a
         * project context failure, a generation admission refusal, an agent permission refusal, a
         * retired endpoint or a refused code-workspace decision (with its reason), or null
         * for any other start failure. [body] is the raw
         * error-response body; the code is read with [ServerErrorCode.generationCodeOf], since that
         * route's `error` key is prose. The one uncoded case, the project-context 404, is matched on
         * [status] and the server's exact sentence together.
         */
        fun startFailureMarker(body: String?, status: Int? = null): String? =
            when (ServerErrorCode.generationCodeOf(body)) {
                CODE_WORKSPACE_UNAVAILABLE.wire -> body?.let { markerFor(CODE_WORKSPACE_UNAVAILABLE, it) }
                ServerErrorCode.MCP_AUTHENTICATION_REJECTED -> MCP_AUTHENTICATION_REJECTED.marker
                ServerErrorCode.MCP_AUTHENTICATION_REFRESH_FAILED -> MCP_AUTHENTICATION_REFRESH_FAILED.marker
                ServerErrorCode.PROJECT_RESOURCES_CHANGED -> PROJECT_RESOURCES_CHANGED.marker
                ServerErrorCode.ACCOUNT_DELETION_IN_PROGRESS -> ACCOUNT_DELETION_IN_PROGRESS.marker
                ServerErrorCode.GENERATION_ADMISSION_UNAVAILABLE -> GENERATION_ADMISSION_UNAVAILABLE.marker
                ServerErrorCode.COMPLETION_BRANCH_CHANGED -> COMPLETION_BRANCH_CHANGED.marker
                ServerErrorCode.ASSISTANT_OUTPUT_UNSUPPORTED -> ASSISTANT_OUTPUT_UNSUPPORTED.marker
                ServerErrorCode.TOOL_OUTPUT_UNSUPPORTED -> TOOL_OUTPUT_UNSUPPORTED.marker
                ServerErrorCode.CONVERSATION_ENDPOINT_RETIRED -> CONVERSATION_ENDPOINT_RETIRED.marker
                null -> PROJECT_CONTEXT_UNAVAILABLE.marker.takeIf {
                    status == HTTP_NOT_FOUND && ServerErrorCode.from(body) == ServerErrorCode.PROJECT_CONTEXT_UNAVAILABLE_MESSAGE
                } ?: uncodedStartMarker(body, status)
                else -> null
            }

        private const val HTTP_NOT_FOUND = 404

        /**
         * The marker for a generation POST the server's middleware refused, or null when the
         * refusal names no code this client recognizes. [refusalText] is the refused turn's text
         * (`ChatRefusal` in `:core:network`): a typed payload's JSON, or prose.
         *
         * The refusal's own text is passed rather than the frame it rode in: the payload is a JSON
         * *string* inside that frame, which [parse]'s brace walk skips over.
         */
        fun refusalMarker(refusalText: String): String? = parse(refusalText)?.let { markerFor(it, refusalText) }

        /**
         * The typed error in a raw stream-error message, or null.
         *
         * Null covers every degrade-to-generic case: the message carries no JSON payload at all,
         * or names a code this client does not recognize. A newer server's code must never crash
         * a client or reach the user as a bare identifier.
         *
         * **The payload is EMBEDDED, not the whole string.** rc2's terminal-run handler composes
         * `"<prose>\n<json>"` — `packages/api/src/agents/failures/terminal.ts` literally returns
         * `` `${UPSTREAM_MODEL_ERROR_FALLBACK}\n${JSON.stringify({ type, status })}` `` — so
         * requiring the message to parse whole is not a malformed-input guard, it rejects a shape
         * the server actively produces. Upstream's client runs `extractJson` (a brace-balanced
         * substring, `client/src/utils/json.ts`) first for the same reason.
         *
         * **The identifier can arrive under `code` or `type`, at the top level or inside an
         * `error` envelope.** `CodeWorkspaceSelectionError` carries `code`, never `type`, and an
         * OpenAI-compatible provider body is shaped `{"error":{"type":…}}`. Upstream reads
         * `readString(json,'code') ?? readString(json,'type')` and unwraps `error` only when the
         * top level names neither — see [identifier], which mirrors that gate.
         *
         * Checked BEFORE the JSON parse, because [MODEL_NOT_FOUND] arrives as provider prose
         * rather than as a typed payload and would otherwise fall straight through to generic.
         */
        fun parse(rawMessage: String): StreamErrorType? {
            if (rawMessage.isBlank()) return null
            if (MODEL_NOT_FOUND_PATTERN.containsMatchIn(rawMessage)) return MODEL_NOT_FOUND
            return identifiedPayload(rawMessage)?.let { (_, identifier) -> byWire[identifier] }
        }

        /**
         * The provider's own account of an [UPSTREAM_MODEL_ERROR], or null for any other message.
         *
         * From v0.8.8-rc4 the payload can carry the provider's `message` next to its `status`,
         * because a gateway or proxy rejection explains itself there and nothing generic can.
         * Upstream withholds it while a content policy is active, and older servers never send
         * it, so both fields are optional and a detail with neither is still returned: the
         * `status` alone is worth a headline.
         */
        fun upstreamModelErrorDetail(rawMessage: String): UpstreamModelErrorDetail? {
            // Only when [parse] agrees: a provider message quoting LangChain's MODEL_NOT_FOUND URL
            // is classified as that, and a detail here would put the wrong headline over it.
            if (parse(rawMessage) != UPSTREAM_MODEL_ERROR) return null
            val (payload, _) = identifiedPayload(rawMessage) ?: return null
            return UpstreamModelErrorDetail(
                // A finite whole number only, as upstream's `readNumber` insists on a finite one:
                // Double.toInt() would headline NaN as "status 0" and Infinity as Int.MAX_VALUE.
                status = (payload["status"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
                    ?.takeIf { it.isFinite() && it == it.toInt().toDouble() }
                    ?.toInt(),
                message = (payload["message"] as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.content
                    ?.takeIf { it.isNotBlank() },
            )
        }

        /**
         * Why a [CODE_WORKSPACE_UNAVAILABLE] rejection refused the chat's workspace decision, or
         * null for any other message or a `reason` this client does not know. The rejection is
         * `{ code: "code_workspace_unavailable", reason }` (`packages/api/src/code/errors.ts`), on
         * the start POST's 409 body and in-band on the stream alike.
         */
        fun codeWorkspaceReason(rawMessage: String): CodeWorkspaceUnavailableReason? {
            if (parse(rawMessage) != CODE_WORKSPACE_UNAVAILABLE) return null
            val (payload, _) = identifiedPayload(rawMessage) ?: return null
            return CodeWorkspaceUnavailableReason.of((payload["reason"] as? JsonPrimitive)?.contentOrNull)
        }

        /**
         * How many seconds until a [MESSAGE_LIMIT] refusal's window reopens, counted from when the
         * refusal arrived, or null for any other message or a payload that does not say.
         *
         * The payload (`messageLimiters.js`, via `getRateLimitReset` in
         * `packages/api/src/utils/limiter.ts`) carries both a relative `retryAfterSeconds` and an
         * absolute `resetAt`. Only the relative one is read: it was measured on the server's clock
         * at the moment of refusal, while `resetAt` would be compared against this device's, which
         * can disagree. A wait longer than the limiter's own `windowInMinutes` is discarded, as
         * upstream's `LimitError` discards it — no reset can lie further out than one window.
         */
        fun messageLimitRetryAfterSeconds(rawMessage: String): Long? {
            if (parse(rawMessage) != MESSAGE_LIMIT) return null
            val (payload, _) = identifiedPayload(rawMessage) ?: return null
            val seconds = payload.wholeNumber("retryAfterSeconds")?.takeIf { it > 0 } ?: return null
            val windowMinutes = payload.wholeNumber("windowInMinutes")
            if (windowMinutes != null && seconds > windowMinutes * SECONDS_PER_MINUTE) return null
            return seconds
        }

        private const val SECONDS_PER_MINUTE = 60L

        /** A finite whole number under [key], or null. */
        private fun JsonObject.wholeNumber(key: String): Long? =
            (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.contentOrNull?.toDoubleOrNull()
                ?.takeIf { it.isFinite() && it == it.toLong().toDouble() }
                ?.toLong()

        /**
         * The first payload in [rawMessage] that names an identifier, with that identifier. See
         * [parse] for why the walk stops at the first identifying payload, mapped or not.
         *
         * The object returned is the one that NAMED the identifier: the `error` envelope when the
         * top level named none, as upstream hands its renderer the envelope in that case
         * (`payload = nestedKey != null ? envelope : json`), so its fields are read from there.
         */
        internal fun identifiedPayload(rawMessage: String): Pair<JsonObject, String>? {
            var from = rawMessage.indexOf('{')
            while (from >= 0) {
                val span = balancedObjectAt(rawMessage, from)
                val payload = span
                    ?.let { runCatching { parser.parseToJsonElement(it) }.getOrNull() }
                    as? JsonObject
                // The FIRST payload that names an identifier settles it, mapped or not. Resolving
                // `byWire` first and searching on for a hit is the difference between this and
                // upstream, and it is the difference between "generic" and "wrong": for
                // `{"type":"invalid_request_error","error":{"type":"moderation"}}` upstream reads
                // the present top-level key, finds no renderer, and shows the provider's own
                // sentence, while a hit-seeking walk descends into the envelope and tells the user
                // their message was blocked by a content filter.
                payload?.identified()?.let { return it }
                // Past a span that PARSED, into one that did not. Re-entering a parsed object
                // re-offers its own children as payloads; skipping a run that is not JSON at all
                // would drop a real payload nested inside prose braces (`Run {id: 1, e:
                // {"type":…}}`), which is the widening this walk exists for.
                from = rawMessage.indexOf('{', from + if (payload != null) span!!.length else 1)
            }
            return null
        }

        /**
         * The identifier this payload names, with the object that named it, or null — `code` then
         * `type` at the top level, and the `error` envelope only when the top level names neither,
         * exactly as upstream's `readString(json,'code') ?? readString(json,'type')` and its
         * `topLevelKey == null` gate.
         *
         * Returns the raw string rather than a [StreamErrorType]: presence and recognition are
         * different questions, and collapsing them is what lets an unrecognized identifier fall
         * through to a nested one.
         */
        private fun JsonObject.identified(): Pair<JsonObject, String>? {
            ownIdentifier()?.let { return this to it }
            val envelope = this["error"] as? JsonObject ?: return null
            return envelope.ownIdentifier()?.let { envelope to it }
        }

        private fun JsonObject.ownIdentifier(): String? {
            // Safe-cast, not `.jsonPrimitive`: that extension throws on an object or array value,
            // and this runs inside the SSE mapping coroutine.
            val code = (this["code"] as? JsonPrimitive)?.contentOrNull
            return code ?: (this["type"] as? JsonPrimitive)?.contentOrNull
        }

        /**
         * The brace-balanced `{…}` run starting at [start], or null if it never closes.
         *
         * Quoted braces are skipped, so a `{` inside a string value cannot end the run early —
         * the same string/escape awareness upstream's `extractJson` (`client/src/utils/json.ts`)
         * gained in v0.8.8-rc4, once provider prose started riding in the payload's `message`.
         *
         * **One deliberate divergence remains**, widening and unable to classify anything
         * `byWire` does not already name: upstream returns only the FIRST balanced run and gives
         * up; [parse] walks every `{` until one identifies, because prose around the payload can
         * carry braces of its own (`Template {placeholder} failed. {"type":…}`) and upstream would
         * stop at the first.
         */
        private fun balancedObjectAt(raw: String, start: Int): String? {
            var depth = 0
            var inString = false
            var escaped = false
            for (i in start until raw.length) {
                val c = raw[i]
                when {
                    escaped -> escaped = false
                    c == '\\' && inString -> escaped = true
                    c == '"' -> inString = !inString
                    inString -> Unit
                    c == '{' -> depth++
                    c == '}' -> {
                        depth--
                        if (depth == 0) return raw.substring(start, i + 1)
                    }
                }
            }
            return null
        }

        /**
         * What a display surface should show for a raw error string: this type's [marker] when
         * the string is recognized, the server's own text when it is not.
         *
         * **The single entry point for classification.** A stream error reaches the user two
         * ways — as the reason a run ended (`StreamEndReason.Error`) and as an in-band `error`
         * content part on the assistant message — and the second one is not a lesser case: an
         * rc1 model-not-found failure persists the message with `error: false` and no text, so
         * the part is the *only* place the failure exists. Classifying at one of the two sites
         * put actionable copy on the snackbar and raw provider JSON in the thread for the same
         * error. Route both through here rather than reaching for [parse] directly, so a second
         * regex home can never be added beside this one.
         *
         * A typed payload naming a code this build doesn't know becomes [UNRECOGNIZED_MARKER], so the
         * JSON never reaches the user; text with no payload is kept as the server wrote it.
         */
        fun markerOrText(rawMessage: String): String =
            if (rawMessage == PROJECT_CONTEXT_CHANGED_REASON) {
                PROJECT_CONTEXT_CHANGED.marker
            } else {
                parse(rawMessage)?.let { markerFor(it, rawMessage) }
                    ?: UNRECOGNIZED_MARKER.takeIf { identifiedPayload(rawMessage) != null }
                    ?: rawMessage
            }

        /**
         * The uncoded text a run ends with when its project context changed during a pause: upstream's
         * `PROJECT_CONTEXT_CHANGED_REASON` (`packages/api/src/projects/resume.ts`), matched exactly. If
         * upstream rewords it, the banner silently shows the server's English again; watched in
         * `scripts/mirrors.json`.
         */
        const val PROJECT_CONTEXT_CHANGED_REASON = "Project context changed before approval could be resumed"

        /**
         * [type]'s marker, carrying what the localized copy needs from the payload: a
         * [CODE_WORKSPACE_UNAVAILABLE] marker carries its reason after [ARG_SEPARATOR], read back
         * with [codeWorkspaceReasonOfMarker]. Without a known reason it is the bare marker.
         */
        private fun markerFor(type: StreamErrorType, rawMessage: String): String =
            if (type == CODE_WORKSPACE_UNAVAILABLE) {
                codeWorkspaceReason(rawMessage)?.let { "${type.marker}$ARG_SEPARATOR${it.wire}" } ?: type.marker
            } else {
                type.marker
            }

        /** The reason a [CODE_WORKSPACE_UNAVAILABLE] marker carries, or null for any other value. */
        fun codeWorkspaceReasonOfMarker(value: String): CodeWorkspaceUnavailableReason? {
            val prefix = CODE_WORKSPACE_UNAVAILABLE.marker + ARG_SEPARATOR
            if (!value.startsWith(prefix)) return null
            return CodeWorkspaceUnavailableReason.of(value.removePrefix(prefix))
        }

        /** U+001F, as `ChatNotice` uses: no wire code or reason carries a control character. */
        const val ARG_SEPARATOR = "\u001F"

        /**
         * LEGACY fallback for servers at or below v0.8.8-rc1, which have no typed code for
         * [MODEL_NOT_FOUND] and instead surface a LangChain documentation URL embedded in provider
         * prose. rc2 deleted upstream's own copy of this regex (`langChainModelNotFoundUrl`) when
         * `model_not_found` became a typed `ErrorTypes` member, so there is no longer an upstream
         * symbol to mirror and the `scripts/mirrors.json` entry that watched one was retired.
         *
         * Matched anywhere in the text rather than parsed. `\b` is spelled out as a lookahead on a
         * non-word character or end-of-input, because Kotlin's `Regex` on Android is ICU and its
         * `\b` handling around a URL is not worth relying on.
         *
         * Every literal brace stays escaped: a pattern that compiles on the JVM can still throw at
         * class-init under ICU, and no unit test on this side would catch it.
         */
        private val MODEL_NOT_FOUND_PATTERN =
            Regex("""langchain\.com/.*/MODEL_NOT_FOUND(?:/|[^A-Za-z0-9_]|$)""", RegexOption.IGNORE_CASE)

        private val parser = Json { ignoreUnknownKeys = true; isLenient = true }

        /**
         * Prefix for the marker a ViewModel puts on the shared error channel so the UI can swap
         * in a localized string.
         *
         * The ViewModel layer cannot reach compose resources, and the error channel carries a
         * String — the same constraint `McpViewModel.DEFERRED_MARKER` solves the same way. The
         * alternative, resolving the string in the UI from a second state field, means every
         * error surface has to know about both fields and the two can disagree.
         */
        const val MARKER_PREFIX = "stream_error:"

        /**
         * The marker for a typed payload (`{"type":…}` or `{"code":…}`) naming a code this build
         * doesn't know: the UI shows a generic sentence, never the JSON. No enum entry may use its wire.
         */
        const val UNRECOGNIZED_MARKER = "${MARKER_PREFIX}unrecognized"
    }

    /** The marker form of this error, for the shared string-typed error channel. */
    val marker: String get() = "$MARKER_PREFIX$wire"
}

/**
 * The start refusals with no `code`: the retired-endpoint 410 (its `message`, with the status),
 * and the agent permission check's 403/404, which names its cause under `type`.
 */
private fun uncodedStartMarker(body: String?, status: Int?): String? {
    if (body.isNullOrBlank()) return null
    val obj = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
    val message = (obj["message"] as? JsonPrimitive)?.contentOrNull
    if (status == HTTP_GONE && message == ServerErrorCode.RETIRED_ENDPOINT_MESSAGE) {
        return StreamErrorType.CONVERSATION_ENDPOINT_RETIRED.marker
    }
    return when ((obj["type"] as? JsonPrimitive)?.contentOrNull) {
        StreamErrorType.AGENT_ACCESS.wire -> StreamErrorType.AGENT_ACCESS.marker
        StreamErrorType.AGENT_NOT_FOUND.wire -> StreamErrorType.AGENT_NOT_FOUND.marker
        else -> null
    }
}

private const val HTTP_GONE = 410

/**
 * The provider's or gateway's own message a classified [StreamErrorType.MODEL_RATE_LIMIT] or
 * [StreamErrorType.MODEL_NOT_FOUND] payload carries as `info` (v0.8.9), or null. A gateway
 * explains there what no generic sentence can ("budget exhausted, waiting will not help").
 * Upstream withholds it under a content policy, and older servers never send it.
 */
fun StreamErrorType.Companion.classifiedProviderInfo(rawMessage: String): String? {
    val type = parse(rawMessage)
    if (type != StreamErrorType.MODEL_RATE_LIMIT && type != StreamErrorType.MODEL_NOT_FOUND) return null
    val (payload, identifier) = identifiedPayload(rawMessage) ?: return null
    if (identifier != type.wire) return null
    return (payload["info"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
}

/**
 * What an [StreamErrorType.UNRECOGNIZED_MARKER] error says for itself: its payload's `message` (or
 * string `error`) when it carries one, else the raw text. Null when [rawMessage] isn't an
 * unrecognized typed payload.
 */
fun StreamErrorType.Companion.unrecognizedDetail(rawMessage: String): String? {
    if (parse(rawMessage) != null) return null
    val (payload, _) = identifiedPayload(rawMessage) ?: return null
    return payload.text("message") ?: payload.text("error") ?: rawMessage
}

private fun JsonObject.text(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

/**
 * What an [StreamErrorType.UPSTREAM_MODEL_ERROR] payload says beyond its type: the provider's HTTP
 * [status] and, from v0.8.8-rc4 and only when the deployment lets provider text through, the
 * provider's own [message]. Either may be absent.
 */
data class UpstreamModelErrorDetail(
    val status: Int?,
    val message: String?,
)

/**
 * The [StreamErrorType.CODE_WORKSPACE_UNAVAILABLE] marker for this reason, as a refusal outside the
 * stream (a workspace move) reports it; read back with [StreamErrorType.codeWorkspaceReasonOfMarker].
 */
fun CodeWorkspaceUnavailableReason.streamErrorMarker(): String =
    StreamErrorType.CODE_WORKSPACE_UNAVAILABLE.marker + StreamErrorType.ARG_SEPARATOR + wire
