package com.garfiec.librechat.core.model.schedule

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScheduleWireTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = false
        explicitNulls = false
        coerceInputValues = true
    }

    @Test
    fun decodes_the_list_route_with_its_limits() {
        // The list is the ONLY route that wraps; the single-schedule routes answer a bare
        // schedule, so a caller that expects the wrapper everywhere fails to decode a create.
        val body = """
            {
              "schedules": [
                {
                  "id": "sched_1", "user": "u1", "name": "Morning digest",
                  "prompt": "Summarise my inbox", "agent_id": "agent_abc",
                  "cadence": {"frequency": "daily", "hour": 7, "minute": 30},
                  "timezone": "Europe/London", "target": "new",
                  "chatProjectId": "proj_1", "enabled": true,
                  "nextRunAt": "2026-09-19T06:30:00.000Z",
                  "runCount": 12, "failureCount": 0, "configRevision": 3,
                  "createdAt": "2026-09-01T00:00:00.000Z",
                  "updatedAt": "2026-09-18T00:00:00.000Z",
                  "inFlight": [{"conversationId": "convo-9"}]
                }
              ],
              "limits": {"maxPerUser": 5, "minIntervalMinutes": 15, "requireProject": true}
            }
        """.trimIndent()

        val response = json.decodeFromString<ScheduleListResponse>(body)
        val schedule = response.schedules.single()

        assertEquals("sched_1", schedule.id)
        assertEquals(ScheduleFrequency.DAILY, schedule.cadence.frequency)
        assertEquals(7, schedule.cadence.hour)
        assertEquals("convo-9", schedule.inFlight?.single()?.conversationId)
        assertEquals(3, schedule.configRevision)
        assertEquals(5, response.limits.maxPerUser)
        assertTrue(response.limits.requireProject)
        assertNull(response.limits.projectId)
    }

    @Test
    fun decodes_a_cron_cadence_without_the_structured_fields() {
        val schedule = json.decodeFromString<Schedule>(
            """
            {"id": "sched_2", "name": "Shift report", "prompt": "p", "agent_id": "a",
             "cadence": {"frequency": "cron", "expression": "0 9,17 * * 1-5"},
             "timezone": "UTC", "enabled": true, "runCount": 0, "failureCount": 0}
            """.trimIndent(),
        )

        assertTrue(schedule.cadence.isCron)
        assertEquals("0 9,17 * * 1-5", schedule.cadence.expression)
        assertNull(schedule.cadence.hour)
    }

    @Test
    fun a_disabled_schedule_decodes_its_reason_and_mcp_outcomes() {
        val schedule = json.decodeFromString<Schedule>(
            """
            {"id": "sched_3", "name": "n", "prompt": "p", "agent_id": "a",
             "cadence": {"frequency": "daily", "hour": 9, "minute": 0},
             "timezone": "UTC", "enabled": false,
             "disabledReason": "mcp_reauth_required",
             "lastRun": {"status": "error", "firedAt": "2026-09-17T09:00:00.000Z",
                         "mcp": [{"server": "github", "agentId": "agent_abc",
                                  "status": "mcp_reauth_required"}]},
             "runCount": 4, "failureCount": 2}
            """.trimIndent(),
        )

        assertEquals(ScheduleDisabledReason.MCP_REAUTH_REQUIRED, schedule.disabledReason)
        assertEquals(ScheduleMcpStatus.REAUTH_REQUIRED, schedule.lastRun?.mcp?.single()?.status)
        assertEquals("github", schedule.lastRun?.mcp?.single()?.server)
        assertEquals(false, schedule.pausedForUnattendedMcpAuth)
    }

    @Test
    fun a_configuration_pause_with_unattended_auth_detail_names_the_administrator() {
        fun decode(reason: String, detail: String?) = json.decodeFromString<Schedule>(
            """
            {"id": "sched_4", "name": "n", "prompt": "p", "agent_id": "a",
             "cadence": {"frequency": "daily", "hour": 9, "minute": 0},
             "timezone": "UTC", "enabled": false, "disabledReason": "$reason",
             "lastRun": {"status": "error",
                         "mcp": [{"server": "graph", "status": "mcp_configuration_missing"
                                  ${detail?.let { """, "detail": "$it"""" } ?: ""}}]}}
            """.trimIndent(),
        )

        val unattended =
            decode(ScheduleDisabledReason.MCP_CONFIGURATION_MISSING, ScheduleMcpDetail.UNATTENDED_AUTH_REQUIRED)
        assertEquals(ScheduleMcpDetail.UNATTENDED_AUTH_REQUIRED, unattended.lastRun?.mcp?.single()?.detail)
        assertEquals(true, unattended.pausedForUnattendedMcpAuth)
        assertEquals(false, decode(ScheduleDisabledReason.MCP_CONFIGURATION_MISSING, null).pausedForUnattendedMcpAuth)
        assertEquals(
            false,
            decode(ScheduleDisabledReason.TOO_MANY_FAILURES, ScheduleMcpDetail.UNATTENDED_AUTH_REQUIRED)
                .pausedForUnattendedMcpAuth,
        )
    }

    private fun pausedWith(reason: String, lastRun: String) = json.decodeFromString<Schedule>(
        """
        {"id": "sched_5", "name": "n", "prompt": "p", "agent_id": "a",
         "cadence": {"frequency": "daily", "hour": 9, "minute": 0},
         "timezone": "UTC", "enabled": false, "disabledReason": "$reason",
         "lastRun": $lastRun}
        """.trimIndent(),
    )

    private val unattendedError =
        """mcp_configuration_missing: [{\"server\":\"docs\",\"status\":\"mcp_configuration_missing\",""" +
            """\"detail\":\"unattended_auth_required\"}]"""

    @Test
    fun without_a_structured_mcp_list_the_outcomes_are_read_from_the_error_string() {
        val schedule = pausedWith(
            ScheduleDisabledReason.MCP_CONFIGURATION_MISSING,
            """{"status": "error", "error": "$unattendedError"}""",
        )

        val outcome = schedule.mcpRecoveryOutcomes().single()
        assertEquals("docs", outcome.server)
        assertEquals(ScheduleMcpDetail.UNATTENDED_AUTH_REQUIRED, outcome.detail)
        assertEquals(true, schedule.pausedForUnattendedMcpAuth)
    }

    @Test
    fun a_structured_mcp_list_wins_over_the_error_string() {
        val schedule = pausedWith(
            ScheduleDisabledReason.MCP_CONFIGURATION_MISSING,
            """{"status": "error", "error": "$unattendedError",
                "mcp": [{"server": "graph", "status": "mcp_configuration_missing"}]}""",
        )

        assertEquals("graph", schedule.mcpRecoveryOutcomes().single().server)
        assertEquals(false, schedule.pausedForUnattendedMcpAuth)
    }

    @Test
    fun a_structured_list_with_an_unknown_status_falls_back_to_the_error_string() {
        val schedule = pausedWith(
            ScheduleDisabledReason.MCP_CONFIGURATION_MISSING,
            """{"status": "error", "error": "$unattendedError",
                "mcp": [{"server": "graph", "status": "mcp_something_new"}]}""",
        )

        assertEquals("docs", schedule.mcpRecoveryOutcomes().single().server)
        assertEquals(true, schedule.pausedForUnattendedMcpAuth)
    }

    @Test
    fun the_error_fallback_accepts_only_the_recorded_preflight_form() {
        val outcome = """[{"server":"docs","status":"mcp_configuration_missing"}]"""
        assertEquals(1, readScheduleMcpOutcomes("mcp_unavailable: $outcome").size)
        assertTrue(readScheduleMcpOutcomes(null).isEmpty())
        assertTrue(readScheduleMcpOutcomes("Agent run failed: $outcome").isEmpty())
        assertTrue(readScheduleMcpOutcomes("prefix mcp_unavailable: $outcome").isEmpty())
        assertTrue(readScheduleMcpOutcomes("mcp_unavailable: [not json").isEmpty())
        assertTrue(readScheduleMcpOutcomes("""mcp_unavailable: [{"server":"docs","status":"odd"}]""").isEmpty())
        assertTrue(readScheduleMcpOutcomes("""mcp_unavailable: [{"server":"docs"}]""").isEmpty())
    }

    @Test
    fun only_a_paused_schedule_with_a_recoverable_reason_reads_outcomes() {
        val lastRun = """{"status": "error", "error": "$unattendedError"}"""

        assertTrue(pausedWith(ScheduleDisabledReason.AGENT_DELETED, lastRun).mcpRecoveryOutcomes().isEmpty())
        assertEquals(1, pausedWith(ScheduleDisabledReason.TOO_MANY_FAILURES, lastRun).mcpRecoveryOutcomes().size)
        val enabled = pausedWith(ScheduleDisabledReason.MCP_CONFIGURATION_MISSING, lastRun).copy(enabled = true)
        assertTrue(enabled.mcpRecoveryOutcomes().isEmpty())
        assertEquals(false, enabled.pausedForUnattendedMcpAuth)
    }

    @Test
    fun an_unknown_status_degrades_one_row_instead_of_failing_the_list() {
        val response = json.decodeFromString<ScheduleListResponse>(
            """
            {"schedules": [
               {"id": "s1", "name": "n", "prompt": "p", "agent_id": "a",
                "cadence": {"frequency": "some_future_cadence"},
                "timezone": "UTC", "enabled": true, "runCount": 0, "failureCount": 0,
                "disabledReason": "some_future_reason",
                "lastRun": {"status": "some_future_status"}}
             ],
             "limits": {"maxPerUser": 1, "minIntervalMinutes": 1, "requireProject": false}}
            """.trimIndent(),
        )

        assertEquals(1, response.schedules.size)
        assertEquals("some_future_cadence", response.schedules.single().cadence.frequency)
    }

    @Test
    fun a_create_body_sends_only_what_was_set() {
        // `encodeDefaults = false` plus nullable optionals: the server's zod schema rejects a
        // `null` where it expects an absent key, and a structured cadence carrying `expression`.
        val encoded = json.encodeToString(
            CreateScheduleRequest(
                name = "Morning digest",
                prompt = "Summarise my inbox",
                agentId = "agent_abc",
                cadence = ScheduleCadence.structured(ScheduleFrequency.DAILY, hour = 7, minute = 30),
                timezone = "Europe/London",
                clientRequestId = "req-1",
            ),
        )

        assertEquals(
            """{"name":"Morning digest","prompt":"Summarise my inbox","agent_id":"agent_abc",""" +
                """"cadence":{"frequency":"daily","hour":7,"minute":30},""" +
                """"timezone":"Europe/London","clientRequestId":"req-1"}""",
            encoded,
        )
    }

    @Test
    fun a_cron_create_body_carries_no_structured_fields() {
        val encoded = json.encodeToString(
            CreateScheduleRequest(
                name = "n",
                prompt = "p",
                agentId = "a",
                cadence = ScheduleCadence.cron("0 9 * * 1-5"),
                timezone = "UTC",
                clientRequestId = "req-2",
            ),
        )

        assertTrue(encoded.contains(""""cadence":{"frequency":"cron","expression":"0 9 * * 1-5"}"""))
        assertTrue(!encoded.contains("\"hour\""))
        assertTrue(!encoded.contains("\"minute\""))
    }

    @Test
    fun an_update_body_omits_everything_the_user_did_not_change() {
        // THE safety property of the editor. `cadence` is sent whole, so a body that always
        // included it would rewrite a cron expression into whatever the structured controls
        // happen to hold — and `file_ids` would detach attachments this client never managed.
        val encoded = json.encodeToString(
            UpdateScheduleRequest(name = "Renamed", expectedConfigRevision = 3),
        )

        assertEquals("""{"name":"Renamed","expectedConfigRevision":3}""", encoded)
    }

    @Test
    fun an_update_that_changes_nothing_is_recognised_before_it_is_sent() {
        assertTrue(UpdateScheduleRequest().isEmpty)
        assertTrue(UpdateScheduleRequest(expectedConfigRevision = 3).isEmpty)
        assertTrue(!UpdateScheduleRequest(enabled = false).isEmpty)
    }

    @Test
    fun a_cleared_project_is_distinguishable_from_an_unchanged_one() {
        // `chatProjectId: null` CLEARS the scope server-side, so it has to travel as an explicit
        // null — which `explicitNulls = false` would drop. The editor therefore cannot express a
        // clear through this DTO, and does not offer one; see the repository.
        val encoded = json.encodeToString(UpdateScheduleRequest(chatProjectId = null, name = "n"))

        assertEquals("""{"name":"n"}""", encoded)
    }

    @Test
    fun decodes_a_run_history_page_and_opens_only_runs_that_began() {
        val body = """
            {
              "runs": [
                {"id": "r2", "scheduleId": "s1", "scheduledFor": "2026-12-02T09:00:00.000Z",
                 "firedAt": "2026-12-02T09:00:01.000Z", "status": "success",
                 "conversationId": "c2", "durationMs": 4200},
                {"id": "r1", "scheduleId": "s1", "scheduledFor": "2026-12-01T09:00:00.000Z",
                 "status": "skipped_overlap", "conversationId": "c1"}
              ],
              "next": "MjAyNi0xMi0wMQ"
            }
        """.trimIndent()

        val page = json.decodeFromString<ScheduleRunHistory>(body)

        assertEquals("MjAyNi0xMi0wMQ", page.next)
        assertEquals("c2", page.runs[0].chatId)
        assertEquals(4200L, page.runs[0].durationMs)
        assertNull(page.runs[1].chatId)
        assertEquals("2026-12-01T09:00:00.000Z", page.runs[1].at)
    }

    @Test
    fun a_fixed_run_pause_reads_as_the_pending_action_it_holds() {
        val body = """
            {
              "conversationId": "c1", "scheduledFor": "2026-12-08T09:00:00.000Z", "agentId": "agent_1",
              "generationCreatedAt": 1765184400000, "actionId": "act_1", "expiresAt": 1765188000000,
              "payload": {"type": "tool_approval",
                "action_requests": [{"name": "send_mail", "tool_call_id": "call_1",
                  "description": "schedule_owner_approval"}],
                "review_configs": [{"action_name": "send_mail", "tool_call_id": "call_1",
                  "allowed_decisions": ["approve", "reject"]}]},
              "approvalRef": "ref-a", "streamRef": "ref-s"
            }
        """.trimIndent()

        val action = json.decodeFromString<FixedSchedulePause>(body).asPendingAction()

        assertTrue(action.isToolApproval)
        assertEquals("act_1", action.actionId)
        assertEquals(1765184400000L, action.createdAt)
        assertTrue(action.payload!!.actionRequests.single().isOwnerApproval)
    }
}
