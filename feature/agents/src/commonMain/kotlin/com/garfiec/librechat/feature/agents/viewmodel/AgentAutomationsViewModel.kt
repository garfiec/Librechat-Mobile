package com.garfiec.librechat.feature.agents.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.config.isSchedulesEnabled
import com.garfiec.librechat.core.model.events.offersEventAutomations
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.hasAccessOrPermissive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Counts the user's schedules and event automations that run [agentId]. */
class AgentAutomationsViewModel(
    private val scheduleRepository: ScheduleRepository,
    private val eventRepository: EventAutomationRepository,
    configRepository: ConfigRepository,
    roleRepository: RoleRepository,
    private val agentId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AgentAutomationsUiState())
    val uiState: StateFlow<AgentAutomationsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(configRepository.startupConfig, roleRepository.userPermissions) { config, role ->
                val schedules = isSchedulesEnabled(config?.interfaceConfig?.schedules) &&
                    role.hasAccessOrPermissive(PermissionType.SCHEDULES, Permission.USE)
                schedules to config.offersEventAutomations(role)
            }.distinctUntilChanged().collect { (schedules, events) ->
                _uiState.update { it.copy(offersSchedules = schedules, offersEvents = events) }
                refresh()
            }
        }
    }

    /** A failed read keeps the last count; the page behind the row says what went wrong. */
    fun refresh() {
        val state = _uiState.value
        if (state.offersSchedules) {
            viewModelScope.launch {
                val listed = scheduleRepository.listSchedules().getOrNull() ?: return@launch
                _uiState.update { it.copy(schedules = listed.schedules.count { schedule -> schedule.agentId == agentId }) }
            }
        }
        if (state.offersEvents) {
            viewModelScope.launch {
                val listed = eventRepository.list().getOrNull() ?: return@launch
                _uiState.update { it.copy(events = listed.subscriptions.count { event -> event.agentId == agentId }) }
            }
        }
    }
}
