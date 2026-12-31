package com.garfiec.librechat.feature.schedules.screen

import com.garfiec.librechat.core.model.events.EventLimit
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleCadence
import com.garfiec.librechat.feature.schedules.viewmodel.EventAttention
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationRow
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AutomationEntriesTest {

    private val cadence = ScheduleCadence.cron("0 9 * * *")
    private val daily =
        schedule(Schedule(id = "1", name = "Daily digest", agentId = "a1", enabled = true, cadence = cadence))
    private val paused =
        schedule(
            Schedule(id = "2", name = "Weekly", agentId = "a2", enabled = false, disabledReason = "too_many_failures", cadence = cadence),
        )
    private val review = event("1", "A review is submitted", "a2")
    private val broken = event("2", "An issue is opened", "a1", EventAttention.CONNECTION_GONE)
    private val all = listOf(daily, paused, review, broken)

    @Test
    fun what_needs_attention_comes_first_whichever_kind_it_is() {
        assertThat(all.sections()).containsExactly(
            AutomationSection.ATTENTION to listOf(paused, broken),
            AutomationSection.SCHEDULES to listOf(daily),
            AutomationSection.EVENTS to listOf(review),
        ).inOrder()
        // A schedule and an event may share an id.
        assertThat(all.map { it.key }.distinct()).hasSize(4)
    }

    @Test
    fun search_reads_names_agents_and_limits_and_adds_to_the_agent_filter() {
        val names = mapOf("a1" to "Triage", "a2" to "Reviewer")

        assertThat(all.matching(" triage ", null, names)).containsExactly(daily, broken)
        assertThat(all.matching("acme/app", null, names)).containsExactly(review, broken)
        assertThat(all.matching("digest", "a2", names)).isEmpty()
        assertThat(all.matching("", "a2", names)).containsExactly(paused, review)
    }

    private fun schedule(schedule: Schedule) = AutomationEntry.OfSchedule(schedule)

    private fun event(id: String, name: String, agentId: String, attention: EventAttention? = null) = AutomationEntry.OfEvent(
        EventAutomationRow(
            EventSubscription(id = id, agentId = agentId, filters = mapOf(EventLimit.REPOSITORIES to listOf("acme/app"))),
            attention = attention,
        ),
        name,
    )
}
