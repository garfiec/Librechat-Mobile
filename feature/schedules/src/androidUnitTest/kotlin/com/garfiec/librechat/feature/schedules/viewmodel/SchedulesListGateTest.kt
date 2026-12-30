package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.config.InterfaceConfig
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleCadence
import com.garfiec.librechat.core.model.schedule.ScheduleListResponse
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The gate, at the composition rather than on the resolver.
 *
 * `isSchedulesEnabled` is unit-tested on its own, but the mistake worth catching is one level up:
 * reading the flag through some other helper, or asking only the permission. The config half is
 * the one where ABSENT means OFF — the opposite of every other `interface.*` flag — so a screen
 * that trusted the permission alone would offer create and run operations the backend rejects.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SchedulesListGateTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val scheduleRepository = mockk<ScheduleRepository>(relaxed = true)
    private val roleRepository = mockk<RoleRepository>()
    private val configRepository = mockk<ConfigRepository>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse())
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun a_server_that_never_mentions_schedules_has_them_off() = runTest(dispatcher) {
        val vm = viewModel(schedules = null, canCreate = true)

        assertThat(vm.uiState.value.isDisabledOnServer).isTrue()
    }

    @Test
    fun an_empty_config_block_turns_them_on() = runTest(dispatcher) {
        val vm = viewModel(schedules = element("{}"), canCreate = true)

        assertThat(vm.uiState.value.isDisabledOnServer).isFalse()
    }

    @Test
    fun a_role_without_schedules_has_them_off_and_hears_no_error() = runTest(dispatcher) {
        coEvery { scheduleRepository.listSchedules() } returns Result.Error(message = "Forbidden")
        val vm = viewModel(
            schedules = element("{}"),
            permissions = UserRolePermissions(name = "user", permissions = mapOf("SCHEDULES" to mapOf("USE" to false))),
        )

        vm.refresh()

        assertThat(vm.uiState.value.isDisabledOnServer).isTrue()
        assertThat(vm.uiState.value.error).isNull()
    }

    @Test
    fun a_use_false_block_turns_them_off_again() = runTest(dispatcher) {
        val vm = viewModel(schedules = element("""{"use": false}"""), canCreate = true)

        assertThat(vm.uiState.value.isDisabledOnServer).isTrue()
    }

    @Test
    fun the_boolean_form_answers_directly() = runTest(dispatcher) {
        assertThat(viewModel(element("true"), canCreate = true).uiState.value.isDisabledOnServer)
            .isFalse()
        assertThat(viewModel(element("false"), canCreate = true).uiState.value.isDisabledOnServer)
            .isTrue()
    }

    @Test
    fun the_write_affordances_are_fail_closed_on_the_permission() = runTest(dispatcher) {
        // Every schedule route that mutates needs USE *and* CREATE, so create, edit, delete and
        // run-now are all hidden unless CREATE is explicitly granted.
        val granted = viewModel(element("true"), canCreate = true)
        val denied = viewModel(element("true"), canCreate = false)
        val silent = viewModel(element("true"), permissions = UserRolePermissions(name = "user"))

        assertThat(granted.uiState.value.canCreate).isTrue()
        assertThat(denied.uiState.value.canCreate).isFalse()
        // A role that does not mention SCHEDULES at all is a denial for a mutation affordance.
        assertThat(silent.uiState.value.canCreate).isFalse()
    }

    @Test
    fun the_feature_stays_off_on_an_enabled_permission_and_a_silent_server() = runTest(dispatcher) {
        // The half that must not be able to open the feature on its own.
        val vm = viewModel(schedules = null, canCreate = true)

        assertThat(vm.uiState.value.isDisabledOnServer).isTrue()
    }

    @Test
    fun a_clustered_server_keeps_delete_and_takes_every_other_write_away() = runTest(dispatcher) {
        val vm = viewModel(element("true"), canCreate = true, automationsUnavailable = "clustered")

        assertThat(vm.uiState.value.canCreate).isTrue()
        assertThat(vm.uiState.value.writesUnavailable).isTrue()
        assertThat(vm.uiState.value.canWrite).isFalse()
        assertThat(viewModel(element("true"), canCreate = true).uiState.value.canWrite).isTrue()
    }

    @Test
    fun a_write_refused_as_clustered_makes_the_list_read_only() = runTest(dispatcher) {
        coEvery { scheduleRepository.runScheduleNow("s1") } returns Result.Error(
            exception = ApiException(statusCode = 501, message = "Not Implemented", body = """{"code":"SCHEDULES_NOT_SUPPORTED"}"""),
            message = "Not Implemented",
        )
        val vm = viewModel(element("true"), canCreate = true)

        vm.runNow(Schedule(id = "s1", cadence = ScheduleCadence.cron("0 9 * * *")), onStarted = {})

        assertThat(vm.uiState.value.notice).isEqualTo(SchedulesListNotice.CLUSTERED)
        assertThat(vm.uiState.value.error).isNull()
        assertThat(vm.uiState.value.readOnly).isTrue()
        assertThat(vm.uiState.value.canWrite).isFalse()
    }

    @Test
    fun run_now_without_a_background_sign_in_says_where_to_sign_in() = runTest(dispatcher) {
        coEvery { scheduleRepository.runScheduleNow("s1") } returns Result.Error(
            exception = ApiException(statusCode = 409, message = "Conflict", body = """{"skipped":"sign_in_required"}"""),
            message = "Conflict",
        )
        val vm = viewModel(element("true"), canCreate = true)

        vm.runNow(Schedule(id = "s1", cadence = ScheduleCadence.cron("0 9 * * *")), onStarted = {})

        assertThat(vm.uiState.value.notice).isEqualTo(SchedulesListNotice.SIGN_IN_REQUIRED)
        assertThat(vm.uiState.value.error).isNull()
        assertThat(vm.uiState.value.canWrite).isTrue()
    }

    @Test
    fun a_stored_sign_in_turns_on_the_schedule_it_was_for_and_offers_the_others() = runTest(dispatcher) {
        val mine = pausedForSignIn("mine")
        val other = pausedForSignIn("other")
        val byUser = pausedForSignIn("byUser").copy(disabledReason = null)
        coEvery { scheduleRepository.listSchedules() } returnsMany listOf(
            Result.Success(ScheduleListResponse(schedules = listOf(mine, other, byUser))),
            Result.Success(ScheduleListResponse(schedules = listOf(mine.copy(enabled = true, disabledReason = null), other, byUser))),
        )
        coEvery { scheduleRepository.updateSchedule(any(), any()) } returns Result.Success(mine)
        val vm = viewModel(element("true"), canCreate = true)

        vm.signInStartedFor(mine)
        vm.onSignedIn()

        coVerify(exactly = 1) { scheduleRepository.updateSchedule("mine", match { it.enabled == true && it.expectedConfigRevision == 3 }) }
        coVerify(exactly = 0) { scheduleRepository.updateSchedule(neq("mine"), any()) }
        assertThat(vm.uiState.value.turnOnOffer).containsExactly(other)
        assertThat(vm.uiState.value.notice).isNull()
    }

    @Test
    fun a_sign_in_for_all_schedules_turns_none_on_unasked() = runTest(dispatcher) {
        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse(schedules = listOf(pausedForSignIn("a").copy(enabled = true, disabledReason = null))))
        val vm = viewModel(element("true"), canCreate = true)

        vm.signInStartedFor(null)
        vm.onSignedIn()

        coVerify(exactly = 0) { scheduleRepository.updateSchedule(any(), any()) }
        assertThat(vm.uiState.value.turnOnOffer).isEmpty()
        assertThat(vm.uiState.value.notice).isEqualTo(SchedulesListNotice.SIGNED_IN)
    }

    @Test
    fun turning_the_others_on_says_how_many_the_server_took() = runTest(dispatcher) {
        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse(schedules = listOf("a", "b", "c").map(::pausedForSignIn)))
        coEvery { scheduleRepository.updateSchedule(any(), any()) } returns Result.Success(pausedForSignIn("a"))
        coEvery { scheduleRepository.updateSchedule("b", any()) } returns Result.Error(message = "Agent not found")
        val vm = viewModel(element("true"), canCreate = true)
        vm.onSignedIn()

        vm.turnOnOffered()

        assertThat(vm.uiState.value.turnOnShortfall).isEqualTo(TurnOnShortfall(turnedOn = 2, asked = 3))
        assertThat(vm.uiState.value.turnOnOffer).isEmpty()
        assertThat(vm.uiState.value.busyScheduleId).isNull()
    }

    @Test
    fun a_switch_refused_for_want_of_a_sign_in_is_turned_on_after_it() = runTest(dispatcher) {
        val strict = pausedForSignIn("strict").copy(disabledReason = null, mcpStrict = true)
        coEvery { scheduleRepository.listSchedules() } returns Result.Success(ScheduleListResponse(schedules = listOf(strict)))
        coEvery { scheduleRepository.updateSchedule("strict", any()) } returns Result.Error(
            exception = ApiException(
                statusCode = 400,
                message = "Bad Request",
                body = """{"code":"mcp_configuration_missing","skipped":"sign_in_required"}""",
            ),
            message = "Bad Request",
        )
        val vm = viewModel(element("true"), canCreate = true)

        vm.setEnabled(strict, enabled = true)
        assertThat(vm.uiState.value.notice).isEqualTo(SchedulesListNotice.SIGN_IN_REQUIRED)
        assertThat(vm.uiState.value.error).isNull()

        coEvery { scheduleRepository.updateSchedule("strict", any()) } returns Result.Success(strict)
        vm.clearError()
        vm.onSignedIn()
        coVerify(exactly = 2) { scheduleRepository.updateSchedule("strict", match { it.enabled == true }) }
    }

    private fun pausedForSignIn(id: String) = Schedule(
        id = id,
        name = id,
        cadence = ScheduleCadence.cron("0 9 * * *"),
        enabled = false,
        disabledReason = "sign_in_required",
        configRevision = 3,
    )

    @Test
    fun run_now_says_why_nothing_started() = runTest(dispatcher) {
        val vm = viewModel(element("true"), canCreate = true)
        fun noticeFor(status: Int, skipped: String): SchedulesListNotice? {
            coEvery { scheduleRepository.runScheduleNow("s1") } returns Result.Error(
                exception = ApiException(
                    statusCode = status,
                    message = "Conflict",
                    body = """{"error":"Run skipped","skipped":"$skipped"}""",
                ),
                message = "Run skipped",
            )
            vm.clearError()
            vm.runNow(Schedule(id = "s1", cadence = ScheduleCadence.cron("0 9 * * *")), onStarted = {})
            return vm.uiState.value.notice
        }

        assertThat(noticeFor(409, "overlap")).isEqualTo(SchedulesListNotice.RUN_OVERLAP)
        assertThat(noticeFor(409, "balance")).isEqualTo(SchedulesListNotice.RUN_BALANCE)
        assertThat(noticeFor(409, "capacity")).isEqualTo(SchedulesListNotice.RUN_CAPACITY)
        assertThat(noticeFor(429, "rate_limited")).isEqualTo(SchedulesListNotice.RUN_RATE_LIMITED)
        assertThat(noticeFor(409, "agent_deleted")).isEqualTo(SchedulesListNotice.AGENT_DELETED)
        assertThat(noticeFor(409, "permission_revoked")).isEqualTo(SchedulesListNotice.PERMISSION_REVOKED)
        assertThat(noticeFor(409, "project_deleted")).isEqualTo(SchedulesListNotice.PROJECT_DELETED)
        assertThat(noticeFor(409, "project_required")).isEqualTo(SchedulesListNotice.PROJECT_REQUIRED)
        assertThat(noticeFor(409, "duplicate")).isEqualTo(SchedulesListNotice.RUN_FAILED)
        assertThat(vm.uiState.value.error).isNull()
    }

    @Test
    fun a_write_the_editor_saw_refused_as_clustered_makes_the_list_read_only() = runTest(dispatcher) {
        every { scheduleRepository.writesRefused } returns flowOf(true)

        val vm = viewModel(element("true"), canCreate = true)

        assertThat(vm.uiState.value.readOnly).isTrue()
        assertThat(vm.uiState.value.canWrite).isFalse()
    }

    @Test
    fun a_listed_screen_marks_what_its_schedules_need_as_seen() = runTest(dispatcher) {
        val vm = viewModel(element("true"))

        vm.refresh()

        coVerify { scheduleRepository.acknowledgeAttention() }
    }

    private fun element(raw: String): JsonElement = Json.parseToJsonElement(raw)

    private fun viewModel(
        schedules: JsonElement?,
        canCreate: Boolean = true,
        automationsUnavailable: String? = null,
        permissions: UserRolePermissions = UserRolePermissions(
            name = "user",
            permissions = mapOf("SCHEDULES" to mapOf("USE" to true, "CREATE" to canCreate)),
        ),
    ): SchedulesListViewModel {
        every { roleRepository.userPermissions } returns MutableStateFlow(permissions)
        every { configRepository.detectedBackendVersion } returns MutableStateFlow(null)
        every { configRepository.detectedBackend } returns MutableStateFlow(null)
        every { configRepository.startupConfig } returns MutableStateFlow(
            StartupConfig(
                interfaceConfig = InterfaceConfig(schedules = schedules),
                automationsUnavailable = automationsUnavailable,
            ),
        )
        return SchedulesListViewModel(scheduleRepository, roleRepository, configRepository)
    }

    @Test
    fun activity_is_offered_only_where_the_server_keeps_a_run_history() = runTest(dispatcher) {
        assertThat(viewModel(element("true")).uiState.value.runHistory).isFalse()

        every { configRepository.detectedBackend } returns
            MutableStateFlow(DetectedBackend(version = "0.9.0-rc1", classification = BackendBuildClass.RC))
        val vm = SchedulesListViewModel(scheduleRepository, roleRepository, configRepository)

        assertThat(vm.uiState.value.runHistory).isTrue()
    }
}
