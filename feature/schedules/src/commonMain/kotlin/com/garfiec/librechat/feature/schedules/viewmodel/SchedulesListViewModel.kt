package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.config.isSchedulesEnabled
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.hasAccessOrPermissive
import com.garfiec.librechat.core.model.permissions.hasAccessStrictOrDenied
import com.garfiec.librechat.core.model.schedule.SCHEDULE_RUN_HISTORY_LANDED
import com.garfiec.librechat.core.model.schedule.SCHEDULE_RUN_HISTORY_MIN_VERSION
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.UpdateScheduleRequest
import com.garfiec.librechat.core.ui.grant.RunGrantActions
import com.garfiec.librechat.core.ui.grant.RunGrantController
import com.garfiec.librechat.core.ui.grant.RunGrantSheetState
import com.garfiec.librechat.core.ui.grant.RunGrantSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class SchedulesListViewModel(
    private val scheduleRepository: ScheduleRepository,
    private val roleRepository: RoleRepository,
    private val configRepository: ConfigRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SchedulesListUiState())
    val uiState: StateFlow<SchedulesListUiState> = _uiState.asStateFlow()

    /** The schedule the user is signing in for, turned on once the sign-in is stored. */
    private var turnOnAfterSignIn: String? = null

    private val consent = RunGrantController(
        scope = viewModelScope,
        source = RunGrantSource(
            read = scheduleRepository::getMcpConsent,
            confirm = { sheet, authorization ->
                if (sheet.grantChoices) {
                    scheduleRepository.confirmMcpGrant(sheet.subjectId, authorization)
                } else {
                    scheduleRepository.confirmMcpConsent(
                        id = sheet.subjectId,
                        offerDigest = authorization.offerDigest,
                        expectedRevision = authorization.expectedRevision,
                        lifetimeHours = authorization.lifetimeHours,
                    )
                }.map { }
            },
            revoke = scheduleRepository::revokeMcpConsent,
            // The list's `hasMcpConsent` follows the enrollment.
            onWritten = ::refreshAndSettle,
        ),
        sheet = { _uiState.value.consent },
        setSheet = { _uiState.value = _uiState.value.copy(consent = it) },
    )
    val consentActions: RunGrantActions get() = consent.actions

    init {
        observeGates()
        viewModelScope.launch {
            scheduleRepository.writesRefused.collect { refused ->
                if (refused) _uiState.value = _uiState.value.copy(serverRefusedWrites = true)
            }
        }
    }

    /**
     * Both halves of the gate, together.
     *
     * The permission half is permissive on USE and fail-closed on CREATE, matching this codebase's
     * convention and the route split. The config half is fail-CLOSED and is the real feature
     * switch, which is what makes the permissive USE safe: a server that has not opted in cannot
     * be opened up by a missing permission key.
     */
    private fun observeGates() {
        viewModelScope.launch {
            combine(
                roleRepository.userPermissions,
                configRepository.startupConfig,
                // The consent routes are v0.8.9-rc1; schedules themselves are not version-gated.
                configRepository.detectedBackendVersion.map { version ->
                    version != null && BackendVersion.isCompatibleOrNewer(version, CONSENT_MIN_VERSION)
                },
                configRepository.detectedBackend.map { detected ->
                    BackendVersion.supportsFeature(detected, RUN_GRANT_MIN_VERSION, RUN_GRANT_LANDED) to
                        BackendVersion.supportsFeature(
                            detected,
                            SCHEDULE_RUN_HISTORY_MIN_VERSION,
                            SCHEDULE_RUN_HISTORY_LANDED,
                        )
                },
            ) { role, config, consentRoutes, (grantChoices, runHistory) ->
                Gates(
                    canCreate = role.hasAccessStrictOrDenied(PermissionType.SCHEDULES, Permission.CREATE),
                    // A role without schedules can still open this page for its event automations.
                    enabled = isSchedulesEnabled(config?.interfaceConfig?.schedules) &&
                        role.hasAccessOrPermissive(PermissionType.SCHEDULES, Permission.USE),
                    writesUnavailable = config?.automationsUnavailable != null,
                    consentRoutes = consentRoutes,
                    grantChoices = grantChoices,
                    runHistory = runHistory,
                )
            }.collect { gated ->
                _uiState.value = _uiState.value.copy(
                    canCreate = gated.canCreate,
                    isDisabledOnServer = !gated.enabled,
                    writesUnavailable = gated.writesUnavailable,
                    consentRoutesAvailable = gated.consentRoutes,
                    grantChoices = gated.grantChoices,
                    runHistory = gated.runHistory,
                )
            }
        }
    }

    /**
     * Reloads the list.
     *
     * Driven by the screen's resume effect rather than from `init`: Nav3 retains this ViewModel, so
     * a schedule created in the editor would not show on return otherwise. Everything on a card —
     * `nextRunAt`, `lastRun`, `inFlight` — moves without this client acting, which is also why
     * nothing here is cached.
     */
    fun refresh(isUserInitiated: Boolean = false) {
        if (_uiState.value.isLoading || _uiState.value.isRefreshing) return
        _uiState.value = _uiState.value.copy(
            isLoading = !isUserInitiated && _uiState.value.schedules.isEmpty(),
            isRefreshing = isUserInitiated,
            error = null,
        )
        viewModelScope.launch {
            when (val result = scheduleRepository.listSchedules()) {
                is Result.Success -> {
                    _uiState.value = _uiState.value.copy(
                        schedules = result.data.schedules,
                        limits = result.data.limits,
                        isLoading = false,
                        isRefreshing = false,
                    )
                    // Every card on screen says what its schedule needs, so none of it is new any more.
                    scheduleRepository.acknowledgeAttention()
                }
                is Result.Error -> _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    isRefreshing = false,
                    error = result.message.takeUnless { _uiState.value.isDisabledOnServer },
                )
                is Result.Loading -> Unit
            }
        }
    }

    /**
     * Pauses or resumes a schedule.
     *
     * Builds the body directly rather than round-tripping through [ScheduleDraft]: the draft is
     * the EDITOR's model, and its `cadence` substitutes `hour ?: 0` / `minute ?: 0` for a time it
     * cannot represent. A cadence arm this build does not know — one with no hour/minute, or with
     * a field `ScheduleCadence` does not model — therefore comes back out of the form differing
     * from the original, and [diffAgainst] would include it, silently rewriting when the schedule
     * runs. Only the cron arm survives that round trip intact, so only cron was ever safe.
     *
     * `enabled` alone, with the revision fence, has nothing to round-trip and is safe for every
     * arm — present and future.
     */
    fun setEnabled(schedule: Schedule, enabled: Boolean) {
        if (!_uiState.value.canWrite) return
        write(schedule.id) { requestEnabled(schedule, enabled) }
    }

    private suspend fun requestEnabled(schedule: Schedule, enabled: Boolean): Result<Unit> =
        scheduleRepository.updateSchedule(
            schedule.id,
            UpdateScheduleRequest(
                enabled = enabled,
                expectedConfigRevision = schedule.configRevision,
            ),
        ).map { }

    /** A background sign-in is starting for [schedule], or for all of them. */
    fun signInStartedFor(schedule: Schedule?) {
        turnOnAfterSignIn = schedule?.id
    }

    /**
     * A background sign-in was stored. The server leaves the schedules it paused off, so the one the
     * user signed in for is turned on here, and the others are offered.
     */
    fun onSignedIn() {
        val tappedId = turnOnAfterSignIn
        turnOnAfterSignIn = null
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(busyScheduleId = tappedId)
            refreshAndSettle()
            val tapped = _uiState.value.schedules.find { it.id == tappedId && !it.enabled }
            if (tapped != null && _uiState.value.canWrite) {
                _uiState.value = _uiState.value.copy(busyScheduleId = tapped.id)
                val result = requestEnabled(tapped, enabled = true)
                if (result is Result.Error) reportWriteFailure(result)
                refreshAndSettle()
            }
            val state = _uiState.value
            val others = if (state.canWrite) state.schedules.filter { it.pausedForSignIn && it.id != tappedId } else emptyList()
            _uiState.value = when {
                others.isNotEmpty() -> state.copy(turnOnOffer = others)
                state.error == null && state.notice == null -> state.copy(notice = SchedulesListNotice.SIGNED_IN)
                else -> state
            }
        }
    }

    /** One at a time: each is its own write, and the server may refuse some. */
    fun turnOnOffered() {
        val offered = _uiState.value.turnOnOffer
        _uiState.value = _uiState.value.copy(turnOnOffer = emptyList())
        if (offered.isEmpty() || !_uiState.value.canWrite) return
        viewModelScope.launch {
            var turnedOn = 0
            offered.forEach { schedule ->
                _uiState.value = _uiState.value.copy(busyScheduleId = schedule.id)
                if (requestEnabled(schedule, enabled = true) is Result.Success) turnedOn++
            }
            refreshAndSettle()
            if (turnedOn < offered.size) {
                _uiState.value = _uiState.value.copy(turnOnShortfall = TurnOnShortfall(turnedOn, offered.size))
            }
        }
    }

    fun dismissTurnOnOffer() {
        _uiState.value = _uiState.value.copy(turnOnOffer = emptyList())
    }

    fun runNow(schedule: Schedule, onStarted: (conversationId: String) -> Unit) {
        if (!_uiState.value.canWrite) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(busyScheduleId = schedule.id, error = null)
            val result = scheduleRepository.runScheduleNow(schedule.id)
            when (result) {
                is Result.Success -> onStarted(result.data.conversationId)
                is Result.Error -> when (val skipped = result.runSkippedNotice) {
                    null -> reportWriteFailure(result)
                    else -> {
                        if (skipped == SchedulesListNotice.SIGN_IN_REQUIRED) {
                            turnOnAfterSignIn = schedule.id.takeIf { schedule.pausedForSignIn }
                        }
                        _uiState.value = _uiState.value.copy(notice = skipped)
                    }
                }
                is Result.Loading -> Unit
            }
            refreshAndSettle()
        }
    }

    fun delete(schedule: Schedule) {
        if (!_uiState.value.canCreate) return
        write(schedule.id) { scheduleRepository.deleteSchedule(schedule.id) }
    }

    /** Opens the MCP consent sheet for [schedule] and reads its current state. */
    fun openConsent(schedule: Schedule) {
        if (!_uiState.value.offersConsent(schedule)) return
        consent.open(
            RunGrantSheetState(
                subjectId = schedule.id,
                subjectName = schedule.name,
                canConfirm = _uiState.value.canWrite,
                grantChoices = _uiState.value.grantChoices,
            ),
        )
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(error = null, notice = null, turnOnShortfall = null)
    }

    private fun reportWriteFailure(result: Result.Error) {
        _uiState.value = when {
            result.isClusteredRefusal -> {
                scheduleRepository.noteWritesRefused()
                _uiState.value.copy(serverRefusedWrites = true, notice = SchedulesListNotice.CLUSTERED)
            }
            result.needsBackgroundSignIn -> _uiState.value.copy(notice = SchedulesListNotice.SIGN_IN_REQUIRED)
            else -> _uiState.value.copy(error = result.message)
        }
    }

    private fun write(scheduleId: String, block: suspend () -> Result<Unit>) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(busyScheduleId = scheduleId, error = null)
            val result = block()
            if (result is Result.Error) {
                if (result.needsBackgroundSignIn) turnOnAfterSignIn = scheduleId
                reportWriteFailure(result)
            }
            // Refreshed either way: a refused write leaves the server's copy authoritative, and a
            // successful one moves fields (nextRunAt, disabledReason) this client cannot derive.
            // The row stays busy ACROSS the refresh — clearing first makes it flash settled and
            // then busy again while the list reloads underneath it.
            refreshAndSettle()
        }
    }

    /** Re-reads the list and clears the busy row in ONE emission, so nothing flashes between. */
    private suspend fun refreshAndSettle() {
        val result = scheduleRepository.listSchedules()
        _uiState.value = when (result) {
            is Result.Success -> _uiState.value.copy(
                schedules = result.data.schedules,
                limits = result.data.limits,
                busyScheduleId = null,
            )
            // A failed reload is not worth reporting over the write's own outcome; the list is
            // simply left as it was and the next resume re-reads it.
            else -> _uiState.value.copy(busyScheduleId = null)
        }
    }

    private data class Gates(
        val canCreate: Boolean,
        val enabled: Boolean,
        val writesUnavailable: Boolean,
        val consentRoutes: Boolean,
        val grantChoices: Boolean,
        val runHistory: Boolean,
    )

    private companion object {
        const val CONSENT_MIN_VERSION = "0.8.9-rc1"

        /** Confirm takes the owner's choice of tools (`allow`), and the old body answers 400. */
        const val RUN_GRANT_MIN_VERSION = "0.9.0-rc1"
        const val RUN_GRANT_LANDED = "2026-11-19"
    }

    private fun <T> Result<T>.map(transform: (T) -> Unit): Result<Unit> = when (this) {
        is Result.Success -> Result.Success(transform(data))
        is Result.Error -> this
        is Result.Loading -> Result.Loading
    }
}
