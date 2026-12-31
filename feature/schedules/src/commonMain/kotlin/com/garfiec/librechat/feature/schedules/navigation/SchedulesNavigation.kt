package com.garfiec.librechat.feature.schedules.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.feature.schedules.screen.AutomationsAgent
import com.garfiec.librechat.feature.schedules.screen.EventAutomationScreen
import com.garfiec.librechat.feature.schedules.screen.EventConnectionsScreen
import com.garfiec.librechat.feature.schedules.screen.EventDeadLettersScreen
import com.garfiec.librechat.feature.schedules.screen.EventEditorScreen
import com.garfiec.librechat.feature.schedules.screen.FixedRunReviewScreen
import com.garfiec.librechat.feature.schedules.screen.ScheduleEditorScreen
import com.garfiec.librechat.feature.schedules.screen.ScheduleRunHistoryScreen
import com.garfiec.librechat.feature.schedules.screen.SchedulesListScreen
import com.garfiec.librechat.feature.schedules.viewmodel.ActivitySubject
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorOpening
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunTarget
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

@Serializable sealed interface SchedulesRoute : NavKey

@Serializable data object SchedulesList : SchedulesRoute

/** The automations of one agent; what is created there starts on it. */
@Serializable data class AgentAutomations(val agentId: String, val agentName: String) : SchedulesRoute

/**
 * [scheduleId] null = create a new schedule; non-null = edit an existing one. [inConversationId] creates
 * one that posts into that chat on every run, and [agentId] is the agent a new one starts on.
 */
@Serializable
data class ScheduleEditor(
    val scheduleId: String? = null,
    val inConversationId: String? = null,
    val agentId: String? = null,
) : SchedulesRoute

/**
 * Activity; [scheduleId] or [automationId] narrows it to one schedule or event automation, and
 * [everyone] opens it on what events did for everyone, for whoever manages them.
 */
@Serializable
data class ScheduleRunHistory(
    val scheduleId: String? = null,
    val automationId: String? = null,
    val everyone: Boolean = false,
) : SchedulesRoute

/** What events arrive from (0.9.0-rc1): connected accounts and webhook sources. */
@Serializable data object EventConnections : SchedulesRoute

/** The deliveries the server gave up on, for whoever may view events. */
@Serializable data object EventDeadLetters : SchedulesRoute

/** The review of [scheduleId]'s fixed-chat run in [conversationId]; [runId] when already known. */
@Serializable
data class FixedRunReview(
    val scheduleId: String,
    val conversationId: String,
    val runId: String? = null,
) : SchedulesRoute

/** One event automation (0.9.0-rc1), by its server id. */
@Serializable data class EventAutomation(val automationId: String) : SchedulesRoute

/** Edits [automationId], or creates an event automation on one of [provider]'s connections, on [agentId] to begin with. */
@Serializable
data class EventEditor(
    val automationId: String? = null,
    val provider: String = "",
    val agentId: String? = null,
) : SchedulesRoute

/**
 * [runHistoryReloads] fires when a link opens the run history while it is already on top;
 * [reviewReopens] carries a review's route when a link opens it while it is already on top.
 * [onOpenAgent] starts a new chat with an agent.
 */
fun EntryProviderScope<NavKey>.schedulesEntries(
    onNavigate: (NavKey) -> Unit,
    onBack: () -> Unit,
    onOpenConversation: (String) -> Unit,
    onOpenAgent: (agentId: String) -> Unit = {},
    runHistoryReloads: Flow<Unit> = emptyFlow(),
    reviewReopens: Flow<FixedRunReview> = emptyFlow(),
) {
    val review: (ScheduleRunRow) -> Unit = { row ->
        row.conversationId?.let { onNavigate(FixedRunReview(row.scheduleId, it, row.id)) }
    }
    val list = @Composable { agent: AutomationsAgent? ->
        SchedulesListScreen(
            onBack = onBack,
            onCreate = { onNavigate(ScheduleEditor(agentId = agent?.id)) },
            onEdit = { id -> onNavigate(ScheduleEditor(scheduleId = id)) },
            onOpenConversation = onOpenConversation,
            onOpenRuns = { onNavigate(ScheduleRunHistory()) },
            onOpenAgent = onOpenAgent,
            onOpenConnections = { onNavigate(EventConnections) },
            onOpenEvent = { id -> onNavigate(EventAutomation(id)) },
            onCreateEvent = { provider -> onNavigate(EventEditor(provider = provider, agentId = agent?.id)) },
            agent = agent,
        )
    }
    entry<SchedulesList> { list(null) }
    entry<AgentAutomations> { key -> list(AutomationsAgent(key.agentId, key.agentName)) }
    entry<EventAutomation> { key ->
        EventAutomationScreen(
            automationId = key.automationId,
            onBack = onBack,
            onOpenConversation = onOpenConversation,
            onSeeAllActivity = { onNavigate(ScheduleRunHistory(automationId = key.automationId)) },
            onEdit = { onNavigate(EventEditor(automationId = key.automationId)) },
        )
    }
    entry<EventConnections> {
        EventConnectionsScreen(
            onBack = onBack,
            onOpenEveryone = { onNavigate(ScheduleRunHistory(everyone = true)) },
            onOpenDeadLetters = { onNavigate(EventDeadLetters) },
        )
    }
    entry<EventDeadLetters> { EventDeadLettersScreen(onBack = onBack) }
    entry<EventEditor> { key ->
        EventEditorScreen(
            opening = EventEditorOpening(key.automationId, key.provider, key.agentId),
            onBack = onBack,
            onDone = { id ->
                onBack()
                // Editing returns to the automation's page; a new one has none open yet.
                if (key.automationId == null) onNavigate(EventAutomation(id))
            },
        )
    }
    entry<ScheduleEditor> { key ->
        ScheduleEditorScreen(
            scheduleId = key.scheduleId,
            inConversationId = key.inConversationId,
            startingAgentId = key.agentId,
            onBack = onBack,
            onSaveComplete = onBack,
            onOpenConversation = onOpenConversation,
            onReviewRun = review,
            onSeeAllRuns = { id -> onNavigate(ScheduleRunHistory(scheduleId = id)) },
        )
    }
    entry<ScheduleRunHistory> { key ->
        ScheduleRunHistoryScreen(
            subject = ActivitySubject(key.scheduleId, key.automationId),
            everyone = key.everyone,
            onBack = onBack,
            onOpenConversation = onOpenConversation,
            onReview = review,
            reloads = runHistoryReloads,
        )
    }
    entry<FixedRunReview> { key ->
        FixedRunReviewScreen(
            target = FixedRunTarget(key.scheduleId, key.conversationId, key.runId),
            onBack = onBack,
            onOpenConversation = onOpenConversation,
            reopens = remember(key, reviewReopens) { reviewReopens.filter { it == key }.map { } },
        )
    }
}

val schedulesSerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(SchedulesList::class, SchedulesList.serializer())
        subclass(AgentAutomations::class, AgentAutomations.serializer())
        subclass(ScheduleEditor::class, ScheduleEditor.serializer())
        subclass(ScheduleRunHistory::class, ScheduleRunHistory.serializer())
        subclass(FixedRunReview::class, FixedRunReview.serializer())
        subclass(EventEditor::class, EventEditor.serializer())
        subclass(EventConnections::class, EventConnections.serializer())
        subclass(EventDeadLetters::class, EventDeadLetters.serializer())
        subclass(EventAutomation::class, EventAutomation.serializer())
    }
}
