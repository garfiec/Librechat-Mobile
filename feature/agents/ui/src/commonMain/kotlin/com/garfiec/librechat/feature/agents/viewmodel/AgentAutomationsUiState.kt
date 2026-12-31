package com.garfiec.librechat.feature.agents.viewmodel

import androidx.compose.runtime.Immutable

/** The user's own automations that run one agent. A count is null until it is read. */
@Immutable
data class AgentAutomationsUiState(
    val offersSchedules: Boolean = false,
    val offersEvents: Boolean = false,
    val schedules: Int? = null,
    val events: Int? = null,
)
