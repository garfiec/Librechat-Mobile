package com.garfiec.librechat.feature.schedules.di

import com.garfiec.librechat.feature.schedules.viewmodel.ActivitySubject
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationsViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.EventConnectionsViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.EventDeadLettersViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorOpening
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunReviewViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleEditorOpening
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleEditorViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunsViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleSignInViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.SchedulesListViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

val schedulesFeatureModule = module {
    viewModelOf(::SchedulesListViewModel)
    viewModelOf(::ScheduleSignInViewModel)
    viewModelOf(::EventConnectionsViewModel)
    viewModelOf(::EventDeadLettersViewModel)

    // The editor's scheduleId arrives via parametersOf from the nav layer, so the lambda form is
    // required — viewModelOf cannot read parametersOf.
    viewModel { params ->
        val opening = params.getOrNull<ScheduleEditorOpening>() ?: ScheduleEditorOpening(scheduleId = null)
        ScheduleEditorViewModel(
            scheduleRepository = get(),
            agentRepository = get(),
            projectRepository = get(),
            configRepository = get(),
            roleRepository = get(),
            scheduleId = opening.scheduleId,
            conversationRepository = get(),
            inConversationId = opening.inConversationId,
            startingAgentId = opening.agentId,
        )
    }
    viewModel { params ->
        ScheduleRunsViewModel(
            scheduleRepository = get(),
            eventRepository = get(),
            agentRepository = get(),
            configRepository = get(),
            roleRepository = get(),
            setupRepository = get(),
            subject = params.getOrNull() ?: ActivitySubject(),
            startsWithEveryone = params.getOrNull() ?: false,
        )
    }
    viewModel { params ->
        EventAutomationsViewModel(
            repository = get(),
            agentRepository = get(),
            projectRepository = get(),
            configRepository = get(),
            roleRepository = get(),
            setupRepository = get(),
            automationId = params.getOrNull(),
        )
    }
    viewModel { params ->
        EventEditorViewModel(
            repository = get(),
            agentRepository = get(),
            projectRepository = get(),
            roleRepository = get(),
            configRepository = get(),
            environments = get(),
            opening = params.getOrNull() ?: EventEditorOpening(),
        )
    }
    viewModel { params ->
        FixedRunReviewViewModel(
            scheduleRepository = get(),
            messageRepository = get(),
            conversationRepository = get(),
            configRepository = get(),
            target = params.get(),
        )
    }
}
