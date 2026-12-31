package com.garfiec.librechat.feature.insights.screen

import com.garfiec.librechat.core.common.datetime.DateTimeFormatPrefs
import com.garfiec.librechat.core.common.datetime.DateTimePatterns
import com.garfiec.librechat.core.common.datetime.ResolvedDateTimeFormat
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.InsightsPoint
import com.garfiec.librechat.core.model.insights.InsightsRange
import com.garfiec.librechat.core.model.insights.InsightsSummary
import com.garfiec.librechat.core.model.insights.UsageDay
import com.garfiec.librechat.core.model.insights.UsageDetail
import com.garfiec.librechat.core.model.insights.UsagePeriod
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_spend
import com.garfiec.librechat.feature.insights.resources.insights_tokens
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class InsightsFiguresTest {
    private val format = ResolvedDateTimeFormat(
        prefs = DateTimeFormatPrefs(),
        patterns = DateTimePatterns(
            dateWithYear = "MMM d, y",
            dateNoYear = "MMM d",
            time = "HH:mm",
            weekdayTime = "EEE HH:mm",
            dateTime = "MMM d, y HH:mm",
            monthYear = "MMMM y",
        ),
        localeTag = "en-US",
    )

    private fun tiles(now: InsightsSummary, before: InsightsSummary = InsightsSummary()) =
        insightsFigures(InsightsOverview(summary = now, previous = before), format).tiles

    @Test
    fun `a change is a rounded percentage of the previous period`() {
        val (users, conversations, messages) = tiles(
            now = InsightsSummary(totalUsers = 7, totalConversations = 90, totalMessages = 1_000),
            before = InsightsSummary(totalUsers = 6, totalConversations = 100, totalMessages = 1_001),
        )

        assertThat(users.change).isEqualTo(InsightsChange.By("17", direction = 1, neutral = false))
        assertThat(conversations.change).isEqualTo(InsightsChange.By("10", direction = -1, neutral = false))
        assertThat(messages.change).isEqualTo(InsightsChange.By("0", direction = 0, neutral = true))
        assertThat(messages.previous).isEqualTo("1,001")
    }

    @Test
    fun `something from nothing is new and nothing from nothing is unmarked`() {
        val (users, conversations) = tiles(InsightsSummary(totalUsers = 3))

        assertThat(users.change).isEqualTo(InsightsChange.New)
        assertThat(users.previous).isNull()
        assertThat(conversations.change).isNull()
    }

    @Test
    fun `spend is dollars and takes no side, and gives way to tokens where none is recorded`() {
        val spend = tiles(InsightsSummary(totalCost = 12.5), InsightsSummary(totalCost = 10.0)).last()
        assertThat(spend.label).isEqualTo(Res.string.insights_spend)
        assertThat(spend.value).isEqualTo("$12.50")
        assertThat(spend.change).isEqualTo(InsightsChange.By("25", direction = 1, neutral = true))

        val tokens = tiles(InsightsSummary(totalTokens = 1_300_000)).last()
        assertThat(tokens.label).isEqualTo(Res.string.insights_tokens)
        assertThat(tokens.value).isEqualTo("1.3M")
    }

    @Test
    fun `buckets keep the wall-clock time the server sent`() {
        val hours = insightsFigures(
            InsightsOverview(
                range = InsightsRange(bucket = "hour"),
                timeline = listOf(InsightsPoint("2026-12-08T14", messages = 4)),
                previousTimeline = listOf(InsightsPoint("2026-12-07T14", messages = 2)),
            ),
            format,
        ).buckets.single()
        assertThat(hours.tick).isEqualTo("14:00")
        assertThat(hours.name).isEqualTo("Tue 14:00")
        assertThat(hours.previous?.messages).isEqualTo(2)

        val days = List(30) { InsightsPoint("2026-12-${(it + 1).toString().padStart(2, '0')}") }
        val month = insightsFigures(InsightsOverview(timeline = days), format).buckets
        assertThat(month.first().tick).isEqualTo("Dec 1")
        assertThat(month.first().previous).isNull()
    }

    @Test
    fun `the page is empty only when both periods are`() {
        fun isEmpty(now: Long, before: Long) = insightsFigures(
            InsightsOverview(
                summary = InsightsSummary(totalMessages = now),
                previous = InsightsSummary(totalMessages = before),
            ),
            format,
        ).isEmpty

        assertThat(isEmpty(0, 0)).isTrue()
        assertThat(isEmpty(0, 5)).isFalse()
    }

    @Test
    fun `the axis tops out at a round number that halves evenly`() {
        assertThat(listOf(1L, 2L, 3L, 9L, 37L, 640L, 1_130L).map(::axisTop))
            .containsExactly(2L, 2L, 4L, 10L, 40L, 800L, 1_400L).inOrder()
    }

    @Test
    fun `usage gets a bar for every UTC day, the unused ones too`() {
        val now = Instant.parse("2026-12-30T01:00:00Z")
        val days = listOf(UsageDay("2026-12-24", 2), UsageDay("2026-12-30", 3))
        val detail = UsageDetail(uses = 5, users = 1, daily = days)

        val week = usageFigures(detail, UsagePeriod.Rolling.WEEK, format, now)
        assertThat(week.bars.map { it.value }).containsExactly(2L, 0L, 0L, 0L, 0L, 0L, 3L).inOrder()

        val day = usageFigures(detail, UsagePeriod.Between(now - 1.days, now), format, now)
        assertThat(day.bars.map { it.value }).containsExactly(0L, 3L).inOrder()

        assertThat(usageFigures(detail.copy(limited = true), UsagePeriod.Rolling.WEEK, format, now).bars).isEmpty()
    }
}
