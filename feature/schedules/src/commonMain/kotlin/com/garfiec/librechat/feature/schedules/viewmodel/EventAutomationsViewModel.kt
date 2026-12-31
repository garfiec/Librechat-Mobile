package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.data.repository.ProjectRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.events.AGENT_EVENTS_NOT_SUPPORTED
import com.garfiec.librechat.core.model.events.EventErrorCode
import com.garfiec.librechat.core.model.events.EventRunReceipt
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.offersEventAutomations
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.hasAccessStrictOrDenied
import com.garfiec.librechat.core.ui.grant.RunGrantActions
import com.garfiec.librechat.core.ui.grant.RunGrantController
import com.garfiec.librechat.core.ui.grant.RunGrantSheetState
import com.garfiec.librechat.core.ui.grant.RunGrantSource
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The user's event automations: the whole list, or [automationId]'s page, which also reads its runs
 * and tool access. Kept apart from the schedules, so either still shows when the other fails to load.
 */
class EventAutomationsViewModel(
    private val repository: EventAutomationRepository,
    private val agentRepository: AgentRepository,
    private val projectRepository: ProjectRepository,
    private val configRepository: ConfigRepository,
    private val roleRepository: RoleRepository,
    private val setupRepository: EventSetupRepository,
    private val automationId: String? = null,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EventAutomationsUiState())
    val uiState: StateFlow<EventAutomationsUiState> = _uiState.asStateFlow()

    /** One read at a time, so one begun before a write can't land after the read that follows it. */
    private val loading = Mutex()

    private val consent = RunGrantController(
        scope = viewModelScope,
        source = RunGrantSource(
            read = repository::grant,
            confirm = { sheet, authorization -> repository.confirmGrant(sheet.subjectId, authorization) },
            revoke = repository::revokeGrant,
            onWritten = ::load,
        ),
        sheet = { _uiState.value.consent },
        setSheet = { sheet -> _uiState.update { it.copy(consent = sheet) } },
    )
    val consentActions: RunGrantActions get() = consent.actions

    init {
        viewModelScope.launch {
            combine(configRepository.startupConfig, roleRepository.userPermissions) { config, role ->
                val usable = config.offersEventAutomations(role)
                Gate(
                    usable = usable,
                    canWrite = usable && role.hasAccessStrictOrDenied(PermissionType.AGENT_EVENTS, Permission.CREATE),
                    notOffered = !usable && config != null && role != null,
                )
            }.distinctUntilChanged().collect { (usable, canWrite, notOffered) ->
                _uiState.update { it.copy(usable = usable, canWrite = canWrite, notOffered = notOffered) }
                if (usable) load()
            }
        }
        if (automationId != null) {
            viewModelScope.launch {
                val server = configRepository.serverUrl.first().trimEnd('/')
                _uiState.update { it.copy(webUrl = "$server$WEB_PATH$automationId") }
            }
        }
    }

    /** On every return to the screen: events, the web and the server's own pauses all move this. */
    fun refresh() {
        if (_uiState.value.usable && !loading.isLocked) viewModelScope.launch { load() }
    }

    fun setEnabled(automation: EventSubscription, enabled: Boolean) {
        if (!_uiState.value.canWrite) return
        write(automation.id) { repository.setEnabled(automation, enabled) }
    }

    fun delete(automation: EventSubscription) {
        write(automation.id, done = EventAutomationsNotice.DELETED) { repository.delete(automation.id) }
    }

    /** [title] is the automation as the screen names it. */
    fun openGrant(automation: EventSubscription, title: String) {
        consent.open(
            RunGrantSheetState(
                subjectId = automation.id,
                subjectName = title,
                canConfirm = _uiState.value.canWrite,
                grantChoices = true,
                startsEmpty = true,
            ),
        )
    }

    /** Opens the test on the first of its events, which starts nothing. */
    fun openTest(automation: EventSubscription) {
        automation.events.firstOrNull()?.let { test(automation, it) }
    }

    fun test(automation: EventSubscription, type: String) {
        _uiState.update { it.copy(test = EventTestState(type)) }
        viewModelScope.launch {
            val result = repository.test(automation.id, type)
            _uiState.update { state ->
                // Closed, or moved to another event, while it was read.
                val open = state.test?.takeIf { it.type == type } ?: return@update state
                state.copy(test = open.copy(result = result.getOrNull(), failed = result is Result.Error))
            }
        }
    }

    fun closeTest() = _uiState.update { it.copy(test = null) }

    fun runNow(automation: EventSubscription) {
        if (!_uiState.value.canWrite || _uiState.value.manualRun?.isWaiting == true) return
        _uiState.update { it.copy(manualRun = EventManualRun()) }
        viewModelScope.launch {
            when (val queued = repository.run(automation)) {
                is Result.Success -> {
                    val receipt = awaitReceipt(automation.id, queued.data)
                    val run =
                        EventManualRun(receipt?.status ?: EventManualRun.UNCONFIRMED, chatId = receipt?.conversationId)
                    _uiState.update { it.copy(manualRun = run) }
                }
                is Result.Error -> {
                    // A coded refusal queued nothing; without an answer it may have been queued.
                    val refused = queued.eventErrorCode != null
                    _uiState.update {
                        it.copy(
                            manualRun = EventManualRun(status = EventManualRun.UNCONFIRMED).takeUnless { refused },
                            notice = if (refused) queued.notice() else it.notice,
                        )
                    }
                }
                is Result.Loading -> Unit
            }
            load()
        }
    }

    /** Asks at most as often as the web does; null when it never settled. */
    private suspend fun awaitReceipt(id: String, key: String): EventRunReceipt? {
        repeat(RECEIPT_READS) {
            delay(RECEIPT_INTERVAL_MS)
            repository.runReceipt(id, key).getOrNull()?.takeIf { it.status != EventRunReceipt.PENDING }?.let { return it }
        }
        return null
    }

    fun consumeNotice() = _uiState.update { it.copy(notice = null) }

    private fun write(id: String, done: EventAutomationsNotice? = null, block: suspend () -> Result<*>) {
        if (id in _uiState.value.busyIds) return
        _uiState.update { it.copy(busyIds = it.busyIds + id) }
        viewModelScope.launch {
            val result = block()
            val notice = if (result is Result.Error) result.notice() else done
            // Either way: a refused write leaves the server's copy authoritative.
            load()
            _uiState.update { it.copy(busyIds = it.busyIds - id, notice = notice ?: it.notice) }
        }
    }

    private suspend fun load() = loading.withLock { readAll() }

    private suspend fun readAll() = coroutineScope {
        val connections = async { repository.connections() }
        val grants = async { repository.grantStates() }
        val agents = async { agentRepository.getAgents() }
        val setup = if (automationId == null) async { setupRepository.access() } else null
        val runs = automationId?.let { async { repository.runs(it) } }
        val grant = automationId?.let { async { repository.grant(it) } }
        val listed = repository.list()
        val connected = connections.await().getOrNull()?.associateBy { it.id }
        val grantStates = grants.await().getOrNull().orEmpty()
        val names = agents.await().getOrNull()?.associate { it.id to it.name.orEmpty() }
        val lastRuns = runs?.await()
        val setupAccess = setup?.await()?.getOrNull()
        val access = grant?.await()?.getOrNull()
        val projectId = listed.getOrNull()?.subscriptions?.firstOrNull { it.id == automationId }?.chatProjectId
        val project = projectId?.let { projectRepository.getProject(it) }
        _uiState.update { state ->
            val agentNames = names ?: state.agentNames
            val next = state.copy(
                agentNames = agentNames,
                runs = lastRuns?.getOrNull() ?: state.runs,
                runsFailed = lastRuns is Result.Error,
                connections = connected?.values?.toList() ?: state.connections,
                setupAccess = setupAccess ?: state.setupAccess,
                grant = access ?: state.grant,
                project = when (project) {
                    is Result.Success -> listOf(ProjectChoice(project.data.id, project.data.name))
                    // One read before keeps its name; none can be opened where it has none.
                    else -> state.project.orEmpty()
                },
            )
            when (listed) {
                is Result.Success -> next.copy(
                    isLoaded = true,
                    loadFailed = false,
                    notRecorded = listed.data.recorded == false,
                    manualRuns = listed.data.manualRuns,
                    rows = listed.data.subscriptions.map { automation ->
                        EventAutomationRow(
                            automation = automation,
                            connection = connected?.get(automation.connection),
                            agentName = agentNames[automation.agentId]?.takeIf { it.isNotBlank() },
                            attention = automation.attention(connected?.keys, listed.data.actors, grantStates[automation.id]),
                        )
                    },
                )
                is Result.Error ->
                    if (listed.eventErrorCode == AGENT_EVENTS_NOT_SUPPORTED) {
                        next.copy(usable = false, canWrite = false, notOffered = true)
                    } else {
                        next.copy(loadFailed = true)
                    }
                is Result.Loading -> next
            }
        }
    }

    private fun Result.Error.notice(): EventAutomationsNotice = when (eventErrorCode) {
        EventErrorCode.CONFLICT -> EventAutomationsNotice.CONFLICT
        EventErrorCode.NOT_FOUND -> EventAutomationsNotice.GONE
        EventErrorCode.AGENT_UNAVAILABLE -> EventAutomationsNotice.AGENT_UNAVAILABLE
        EventErrorCode.CONNECTION_NOT_FOUND -> EventAutomationsNotice.CONNECTION_GONE
        EventErrorCode.PROJECT_UNAVAILABLE -> EventAutomationsNotice.PROJECT_UNAVAILABLE
        else -> EventAutomationsNotice.FAILED
    }

    private data class Gate(val usable: Boolean, val canWrite: Boolean, val notOffered: Boolean)

    private companion object {
        const val RECEIPT_READS = 12
        const val RECEIPT_INTERVAL_MS = 1_500L

        /** Upstream `ACTIVITY_PATH`, opened on one automation. */
        const val WEB_PATH = "/workspace/automations/activity?subscription="
    }
}
