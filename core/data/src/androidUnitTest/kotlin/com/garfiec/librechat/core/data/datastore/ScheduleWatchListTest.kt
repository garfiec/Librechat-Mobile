package com.garfiec.librechat.core.data.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleCadence
import com.garfiec.librechat.core.model.schedule.ScheduleLastRun
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScheduleWatchListTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val alice = AccountId("a")

    private suspend fun TestScope.watchList(stored: String? = null): ScheduleWatchList {
        val prefs = PreferenceDataStoreFactory.create(scope = backgroundScope) { tmp.newFile("p.preferences_pb") }
        if (stored != null) prefs.edit { it[accountScopedKey(alice.value, "schedule_watch_list")] = stored }
        val accounts = InMemoryActiveAccountProvider()
        accounts.set(alice)
        return ScheduleWatchList(prefs, accounts)
    }

    private fun schedule(id: String, status: String, firedAt: String = "2026-12-10T09:00:00Z") = Schedule(
        id = id,
        cadence = ScheduleCadence.cron("0 9 * * *"),
        lastRun = ScheduleLastRun(status = status, firedAt = firedAt),
    )

    @Test
    fun `a failed or waiting run needs attention until seen and again on the next one`() = runTest {
        val list = watchList()
        list.replace(
            alice,
            listOf(
                schedule("s1", ScheduleRunStatus.ERROR),
                schedule("s2", ScheduleRunStatus.REQUIRES_ACTION),
                schedule("s3", ScheduleRunStatus.SUCCESS),
            ),
        )
        assertThat(list.attentionCount().first()).isEqualTo(2)

        list.acknowledgeAttention(alice)
        assertThat(list.attentionCount().first()).isEqualTo(0)

        // The same runs listed again stay seen; a newer failure is new.
        list.replace(
            alice,
            listOf(schedule("s1", ScheduleRunStatus.ERROR, "2026-12-11T09:00:00Z"), schedule("s2", ScheduleRunStatus.REQUIRES_ACTION)),
        )
        assertThat(list.attentionCount().first()).isEqualTo(1)
    }

    @Test
    fun `entries stored before attention was tracked count what they need now as seen`() = runTest {
        val list = watchList(stored = """[{"id":"s1","name":"","enabled":true},{"id":"s2","name":"","enabled":true}]""")
        list.replace(alice, listOf(schedule("s1", ScheduleRunStatus.ERROR), schedule("s2", ScheduleRunStatus.SUCCESS)))
        assertThat(list.attentionCount().first()).isEqualTo(0)

        list.replace(alice, listOf(schedule("s1", ScheduleRunStatus.ERROR), schedule("s2", ScheduleRunStatus.ERROR)))
        assertThat(list.attentionCount().first()).isEqualTo(1)
    }
}
