package com.garfiec.librechat.feature.settings.model

import com.garfiec.librechat.core.model.Balance
import com.garfiec.librechat.core.model.balance.RefillIntervalUnit
import com.garfiec.librechat.core.model.balance.anchoredBoundaryAfter
import com.garfiec.librechat.core.model.balance.parseRefillAnchor
import com.garfiec.librechat.core.model.balance.refillEligibility
import com.google.common.truth.Truth.assertThat
import kotlinx.datetime.TimeZone
import org.junit.Test
import kotlin.time.Instant

/** Cases ported from upstream `packages/data-provider/src/balance.spec.ts`. */
class AutoRefillInfoTest {

    private val utc = TimeZone.UTC
    private val lastRefill = Instant.parse("2026-05-05T16:00:00.000Z")

    private fun eligibility(value: Double, unit: RefillIntervalUnit, from: Instant = lastRefill) =
        refillEligibility(from, value, unit, utc)

    @Test
    fun `each unit is added to the last refill`() {
        assertThat(eligibility(30.0, RefillIntervalUnit.SECONDS)).isEqualTo(Instant.parse("2026-05-05T16:00:30Z"))
        assertThat(eligibility(15.0, RefillIntervalUnit.MINUTES)).isEqualTo(Instant.parse("2026-05-05T16:15:00Z"))
        assertThat(eligibility(2.0, RefillIntervalUnit.HOURS)).isEqualTo(Instant.parse("2026-05-05T18:00:00Z"))
        assertThat(eligibility(1.0, RefillIntervalUnit.DAYS)).isEqualTo(Instant.parse("2026-05-06T16:00:00Z"))
        assertThat(eligibility(1.0, RefillIntervalUnit.WEEKS)).isEqualTo(Instant.parse("2026-05-12T16:00:00Z"))
        assertThat(eligibility(1.0, RefillIntervalUnit.MONTHS)).isEqualTo(Instant.parse("2026-06-05T16:00:00Z"))
    }

    @Test
    fun `a zero interval is the last refill itself`() {
        assertThat(eligibility(0.0, RefillIntervalUnit.DAYS)).isEqualTo(lastRefill)
    }

    @Test
    fun `a fractional week is truncated after converting to days, as upstream does`() {
        assertThat(eligibility(1.5, RefillIntervalUnit.WEEKS)).isEqualTo(Instant.parse("2026-05-15T16:00:00Z"))
    }

    @Test
    fun `an interval too large for a date is Unavailable rather than a crash`() {
        val huge = Balance(
            autoRefillEnabled = true,
            refillIntervalValue = 1e18,
            refillIntervalUnit = "months",
            lastRefill = "2026-10-12T09:04:11.000Z",
            refillAmount = 1.0,
        )

        assertThat(huge.autoRefillInfo(utc)).isEqualTo(AutoRefillInfo.Unavailable)
        assertThat(huge.copy(refillIntervalUnit = "seconds").autoRefillInfo(utc)).isEqualTo(AutoRefillInfo.Unavailable)
    }

    @Test
    fun `month end clamps where JavaScript rolls over`() {
        // Web shows 2026-03-03 here; see refillEligibility's KDoc.
        assertThat(eligibility(1.0, RefillIntervalUnit.MONTHS, Instant.parse("2026-01-31T12:00:00Z")))
            .isEqualTo(Instant.parse("2026-02-28T12:00:00Z"))
    }

    @Test
    fun `auto-refill off is Off`() {
        assertThat(Balance(tokenCredits = 1.0).autoRefillInfo(utc)).isEqualTo(AutoRefillInfo.Off)
    }

    @Test
    fun `a complete schedule is On with the next refill`() {
        val info = Balance(
            autoRefillEnabled = true,
            refillIntervalValue = 7.0,
            refillIntervalUnit = "days",
            lastRefill = "2026-10-12T09:04:11.000Z",
            refillAmount = 100_000.0,
        ).autoRefillInfo(utc)

        assertThat(info).isEqualTo(
            AutoRefillInfo.On(
                lastRefill = Instant.parse("2026-10-12T09:04:11Z"),
                refillAmount = 100_000.0,
                intervalValue = 7.0,
                intervalUnit = RefillIntervalUnit.DAYS,
                nextRefill = Instant.parse("2026-10-19T09:04:11Z"),
            ),
        )
    }

    @Test
    fun `a missing field or an unknown unit is Unavailable`() {
        val complete = Balance(
            autoRefillEnabled = true,
            refillIntervalValue = 1.0,
            refillIntervalUnit = "days",
            lastRefill = "2026-10-12T09:04:11.000Z",
            refillAmount = 1.0,
        )

        assertThat(complete.copy(lastRefill = null).autoRefillInfo(utc)).isEqualTo(AutoRefillInfo.Unavailable)
        assertThat(complete.copy(lastRefill = "yesterday").autoRefillInfo(utc)).isEqualTo(AutoRefillInfo.Unavailable)
        assertThat(complete.copy(refillAmount = null).autoRefillInfo(utc)).isEqualTo(AutoRefillInfo.Unavailable)
        assertThat(complete.copy(refillIntervalValue = null).autoRefillInfo(utc)).isEqualTo(AutoRefillInfo.Unavailable)
        assertThat(complete.copy(refillIntervalUnit = "years").autoRefillInfo(utc)).isEqualTo(AutoRefillInfo.Unavailable)
    }

    // Anchored schedules: cases from upstream `packages/data-provider/specs/balance.spec.ts`.

    private fun boundary(after: String, anchor: String, value: Double, unit: RefillIntervalUnit) =
        anchoredBoundaryAfter(Instant.parse(after), parseRefillAnchor(anchor)!!, value, unit)

    @Test
    fun `an anchor needs an explicit offset and a real date`() {
        assertThat(parseRefillAnchor("2026-01-05T09:30:00+05:30")?.time).isEqualTo(Instant.parse("2026-01-05T04:00:00Z"))
        assertThat(parseRefillAnchor("2026-01-05T00:00Z")?.time).isEqualTo(Instant.parse("2026-01-05T00:00:00Z"))
        assertThat(parseRefillAnchor("2026-01-05T00:00:00.250Z")?.time).isEqualTo(Instant.parse("2026-01-05T00:00:00.250Z"))
        listOf("2026-01-05T00:00:00", "2026-01-05", "2026-02-30T00:00:00Z", "2026-01-05T24:00:00Z", "2026-01-05T00:00:00+15:00", "")
            .forEach { assertThat(parseRefillAnchor(it)).isNull() }
    }

    @Test
    fun `boundaries step whole intervals from the anchor, either way`() {
        val monday = "2026-01-05T00:00:00Z"
        assertThat(boundary("2026-11-14T12:00:00Z", monday, 1.0, RefillIntervalUnit.WEEKS)).isEqualTo(Instant.parse("2026-11-16T00:00:00Z"))
        assertThat(boundary("2026-11-16T00:00:00Z", monday, 1.0, RefillIntervalUnit.WEEKS)).isEqualTo(Instant.parse("2026-11-23T00:00:00Z"))
        assertThat(boundary("2026-11-24T12:00:00Z", monday, 2.0, RefillIntervalUnit.WEEKS)).isEqualTo(Instant.parse("2026-12-07T00:00:00Z"))
        assertThat(boundary("2026-11-14T12:00:00Z", "2027-01-04T00:00:00Z", 1.0, RefillIntervalUnit.WEEKS))
            .isEqualTo(Instant.parse("2026-11-16T00:00:00Z"))
        assertThat(boundary("2026-11-14T12:20:00Z", "2026-01-01T00:30:00Z", 1.0, RefillIntervalUnit.HOURS))
            .isEqualTo(Instant.parse("2026-11-14T12:30:00Z"))
        listOf(0.0, -1.0, 1.5).forEach { assertThat(boundary("2026-11-14T00:00:00Z", monday, it, RefillIntervalUnit.WEEKS)).isNull() }
    }

    @Test
    fun `monthly boundaries keep the anchor's day and wall clock`() {
        val endOfMonth = "2026-01-31T00:00:00Z"
        val months = RefillIntervalUnit.MONTHS
        assertThat(boundary("2026-02-10T00:00:00Z", endOfMonth, 1.0, months)).isEqualTo(Instant.parse("2026-02-28T00:00:00Z"))
        assertThat(boundary("2026-02-28T00:00:00Z", endOfMonth, 1.0, months)).isEqualTo(Instant.parse("2026-03-31T00:00:00Z"))
        assertThat(boundary("2028-02-01T00:00:00Z", endOfMonth, 1.0, months)).isEqualTo(Instant.parse("2028-02-29T00:00:00Z"))
        val newYork = "2026-01-01T00:00:00-05:00"
        assertThat(boundary("2026-03-01T04:00:00Z", newYork, 1.0, months)).isEqualTo(Instant.parse("2026-03-01T05:00:00Z"))
        assertThat(boundary("2026-03-01T05:00:00Z", newYork, 1.0, months)).isEqualTo(Instant.parse("2026-04-01T05:00:00Z"))
        assertThat(boundary("2026-11-14T00:00:00Z", "2027-06-01T00:00:00Z", 3.0, months))
            .isEqualTo(Instant.parse("2026-12-01T00:00:00Z"))
    }

    @Test
    fun `an anchored schedule's next refill is the next boundary, not an interval after the last`() {
        val weekly = Balance(
            autoRefillEnabled = true,
            refillAmount = 1000.0,
            refillMode = "reset",
            refillIntervalValue = 1.0,
            refillIntervalUnit = "weeks",
            refillAnchor = "2026-01-05T00:00:00Z",
            lastRefill = "2026-11-14T12:00:00Z",
        )
        assertThat((weekly.autoRefillInfo(utc) as AutoRefillInfo.On).nextRefill).isEqualTo(Instant.parse("2026-11-16T00:00:00Z"))
        assertThat(weekly.copy(refillIntervalValue = 1.5).autoRefillInfo(utc)).isEqualTo(AutoRefillInfo.Unavailable)
    }
}
