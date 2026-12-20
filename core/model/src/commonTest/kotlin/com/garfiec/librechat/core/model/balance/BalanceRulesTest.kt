package com.garfiec.librechat.core.model.balance

import com.garfiec.librechat.core.model.Balance
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class BalanceRulesTest {

    private val monthly = Balance(
        tokenCredits = 1_000.0,
        autoRefillEnabled = true,
        refillIntervalValue = 1.0,
        refillIntervalUnit = "months",
        lastRefill = "2026-12-01T00:00:00Z",
        refillAmount = 10_000.0,
        refillMode = "reset",
    )

    @Test
    fun summary_carries_the_share_spent_and_the_next_reset() {
        val summary = monthly.summarize(BalanceDisplay.CREDITS, startBalance = null, timeZone = TimeZone.UTC)
        assertEquals(10_000.0, summary.allotment)
        assertEquals(90, summary.usedPercent)
        assertEquals(BalanceTone.WARNING, summary.tone)
        assertEquals(BalanceTone.DANGER, summary.copy(credits = 0.0).tone)
        assertEquals(BalanceTone.NORMAL, summary.copy(usedPercent = 89).tone)
        assertTrue(summary.reset)
        assertFalse(summary.anchored)
        assertEquals(Instant.parse("2027-01-01T00:00:00Z"), summary.nextRefill)
    }

    @Test
    fun an_anchored_schedule_reads_as_anchored() {
        val anchored = monthly.copy(refillAnchor = "2026-01-15T00:00:00Z")
        val summary = anchored.summarize(BalanceDisplay.CREDITS, startBalance = null, timeZone = TimeZone.UTC)
        assertTrue(summary.anchored)
        assertEquals(Instant.parse("2026-12-15T00:00:00Z"), summary.nextRefill)
    }

    @Test
    fun no_auto_refill_has_no_next_refill() {
        assertNull(monthly.copy(autoRefillEnabled = false).nextRefill(TimeZone.UTC))
        assertNull(monthly.copy(refillIntervalUnit = "fortnights").nextRefill(TimeZone.UTC))
    }

    @Test
    fun running_low_is_under_the_fraction_of_the_allotment_or_empty() {
        val summary = monthly.summarize(BalanceDisplay.CREDITS, startBalance = null, timeZone = TimeZone.UTC)
        assertTrue(summary.isRunningLow(0.15))
        assertFalse(summary.copy(credits = 1_500.0).isRunningLow(0.15))
        assertFalse(summary.copy(allotment = null, credits = 3_000.0).isRunningLow(0.15))
        assertTrue(summary.copy(allotment = null, credits = 2_999.0).isRunningLow(0.15))
        assertTrue(summary.copy(allotment = null, credits = 0.0).isRunningLow(0.15))
    }

    @Test
    fun usage_figure_reads_used_against_the_allowance_else_what_remains() {
        val summary = monthly.summarize(BalanceDisplay.CREDITS, startBalance = null, timeZone = TimeZone.UTC)
        assertEquals(UsageFigure(UsageUnit.CREDITS_USED, amount = 9_000.0), summary.usageFigure())
        assertEquals(UsageFigure(UsageUnit.USED, amount = 9_000.0), summary.copy(display = BalanceDisplay.CURRENCY).usageFigure())
        assertEquals(UsageFigure(UsageUnit.REMAINING, amount = 12_000.0), summary.copy(credits = 12_000.0).usageFigure())
        assertEquals(UsageFigure(UsageUnit.REMAINING, amount = 1_000.0), summary.copy(allotment = null).usageFigure())
        assertEquals(UsageFigure(UsageUnit.USED, percent = 90), summary.copy(display = BalanceDisplay.PERCENT).usageFigure())
        assertNull(summary.copy(display = BalanceDisplay.PERCENT, usedPercent = null).usageFigure())
    }
}
