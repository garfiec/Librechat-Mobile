package com.garfiec.librechat.feature.settings.model

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.model.Balance
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.YearMonth
import kotlinx.datetime.asTimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.math.floor
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Upstream `REFILL_INTERVAL_UNITS` (`packages/data-provider/src/balance.ts`), in upstream order. */
enum class RefillIntervalUnit(val wire: String, val dateTimeUnit: DateTimeUnit) {
    SECONDS("seconds", DateTimeUnit.SECOND),
    MINUTES("minutes", DateTimeUnit.MINUTE),
    HOURS("hours", DateTimeUnit.HOUR),
    DAYS("days", DateTimeUnit.DAY),
    WEEKS("weeks", DateTimeUnit.WEEK),
    MONTHS("months", DateTimeUnit.MONTH),
    ;

    companion object {
        fun fromWire(value: String?): RefillIntervalUnit? = entries.firstOrNull { it.wire == value }
    }
}

/**
 * Upstream `BALANCE_DISPLAY_MODES` (`packages/data-provider/src/balance.ts`, v0.8.9-rc1): how the
 * deployment shows a balance. An unknown or absent mode is [CREDITS], as web's `toDisplay`.
 */
enum class BalanceDisplay(val wire: String) {
    CREDITS("credits"),
    CURRENCY("currency"),
    PERCENT("percent"),
    ;

    companion object {
        fun fromWire(value: String?): BalanceDisplay = entries.firstOrNull { it.wire == value } ?: CREDITS
    }
}

/** Upstream `CREDITS_PER_USD`: transaction rates are USD per million tokens. */
const val CREDITS_PER_USD: Double = 1_000_000.0

/**
 * Upstream `getUsedPercent` (`client/src/utils/balance.ts`): the whole percent of [allotment]
 * spent, floored and held to 99 while credits remain so a nearly drained balance never reads
 * "100% used"; 100 once credits run out; null with no allotment to measure against.
 */
fun usedPercent(credits: Double, allotment: Double?): Int? {
    if (credits <= 0) return 100
    val whole = allotment?.takeIf { it.isFinite() && it > 0 } ?: return null
    val spent = (1 - credits / whole) * 100
    return floor(spent).toInt().coerceIn(0, MAX_USED_WHILE_CREDITS_REMAIN)
}

private const val MAX_USED_WHILE_CREDITS_REMAIN = 99

/**
 * Credits the current period started with, upstream `summarizeBalance`'s allotment: the stored grant
 * ([grantedAllotment]), else the refill amount under auto-refill (when positive), else the configured
 * starting balance (when positive).
 */
fun Balance.allotment(startBalance: Double?): Double? =
    grantedAllotment()
        ?: refillAmount.takeIf { autoRefillEnabled }?.takeIf { it.isFinite() && it > 0 }
        ?: startBalance?.takeIf { it.isFinite() && it > 0 }

/**
 * Upstream `getGrantedAllotment`: the record's grant when positive and both dates parse with
 * `allottedAt` not before `lastRefill`. A refill since, by a server that predates the field, leaves
 * the grant describing an earlier period.
 */
internal fun Balance.grantedAllotment(): Double? {
    val granted = allotment?.takeIf { it.isFinite() && it > 0 } ?: return null
    val grantedAt = allottedAt?.let(::parseIsoInstantOrNull) ?: return null
    val refilledAt = lastRefill?.let(::parseIsoInstantOrNull) ?: return null
    return granted.takeIf { grantedAt >= refilledAt }
}

/** What the Balance section shows for auto-refill, mirroring web's `AutoRefill` in `BillingControls.tsx`. */
@Immutable
sealed interface AutoRefillInfo {
    data object Off : AutoRefillInfo

    /** Enabled, but a field web requires is missing or unreadable. Web shows an error here. */
    data object Unavailable : AutoRefillInfo

    data class On(
        /** `refillMode: "reset"`: the allowance replaces the balance rather than topping it up. */
        val reset: Boolean = false,
        val lastRefill: Instant,
        val refillAmount: Double,
        val intervalValue: Double,
        val intervalUnit: RefillIntervalUnit,
        val nextRefill: Instant,
    ) : AutoRefillInfo
}

fun Balance.autoRefillInfo(timeZone: TimeZone = TimeZone.currentSystemDefault()): AutoRefillInfo {
    if (!autoRefillEnabled) return AutoRefillInfo.Off
    val last = lastRefill?.let(::parseIsoInstantOrNull)
    val amount = refillAmount
    val value = refillIntervalValue
    // An unknown unit means a newer server than this mirror; web would label it "seconds" and
    // show the last refill as the next one, so nothing is shown rather than something wrong.
    val unit = RefillIntervalUnit.fromWire(refillIntervalUnit)
    if (last == null || amount == null || value == null || unit == null) return AutoRefillInfo.Unavailable
    val anchor = parseRefillAnchor(refillAnchor)
    // An interval too large for a calendar date throws, here or when the screen formats it. An
    // anchored schedule with an interval no boundary can be built from has no next refill.
    val next = runCatching {
        val boundary = if (anchor != null) {
            anchoredBoundaryAfter(last, anchor, value, unit)
        } else {
            refillEligibility(last, value, unit, timeZone)
        }
        boundary?.also { it.toLocalDateTime(timeZone) }
    }.getOrNull() ?: return AutoRefillInfo.Unavailable
    return AutoRefillInfo.On(
        reset = refillMode == "reset",
        lastRefill = last,
        refillAmount = amount,
        intervalValue = value,
        intervalUnit = unit,
        nextRefill = next,
    )
}

/**
 * Port of upstream `getRefillEligibilityDate`: the earliest the server will refill. It refills only
 * once this has passed *and* a prompt would take the balance below zero.
 *
 * Date units are added in the device zone, as web's local `Date` setters do. Two divergences:
 * month-end clamps (Jan 31 + 1 month = Feb 28) where JS rolls over to Mar 3, and a fractional
 * value is truncated, as JS's setters truncate it. Weeks are added as `value * 7` days, so 1.5 weeks
 * is 10 days, as upstream's `setDate(getDate() + value * 7)` gives.
 */
fun refillEligibility(
    lastRefill: Instant,
    value: Double,
    unit: RefillIntervalUnit,
    timeZone: TimeZone,
): Instant = when (unit) {
    RefillIntervalUnit.WEEKS -> lastRefill.plus((value * DAYS_PER_WEEK).toLong(), DateTimeUnit.DAY, timeZone)
    else -> lastRefill.plus(value.toLong(), unit.dateTimeUnit, timeZone)
}

private const val DAYS_PER_WEEK = 7

/** A refill anchor's instant and the fixed UTC offset its calendar fields are read in (upstream `RefillAnchor`). */
data class RefillAnchor(val time: Instant, val offset: UtcOffset)

private val ANCHOR_PATTERN =
    Regex("""^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,3})\d*)?)?(Z|([+-])(\d{2}):(\d{2}))$""")

private const val MAX_ANCHOR_OFFSET_MINUTES = 14 * 60
private const val MILLIS_DIGITS = 3
private const val MONTHS_PER_YEAR = 12

/**
 * Port of upstream `parseRefillAnchor`: an ISO-8601 timestamp with an explicit `Z` or `±HH:MM`
 * offset, or null for anything else, including one without an offset (its meaning would depend on
 * the server's zone) and an impossible date.
 */
fun parseRefillAnchor(anchor: String?): RefillAnchor? {
    val match = anchor?.let(ANCHOR_PATTERN::matchEntire) ?: return null
    val g = match.groupValues
    val offsetMinutes = if (g[9].isEmpty()) 0 else (if (g[9] == "-") -1 else 1) * (g[10].toInt() * 60 + g[11].toInt())
    if (abs(offsetMinutes) > MAX_ANCHOR_OFFSET_MINUTES) return null
    val wall = runCatching {
        LocalDateTime(
            year = g[1].toInt(),
            month = g[2].toInt(),
            day = g[3].toInt(),
            hour = g[4].toInt(),
            minute = g[5].toInt(),
            second = g[6].ifEmpty { "0" }.toInt(),
            nanosecond = g[7].ifEmpty { "0" }.padEnd(MILLIS_DIGITS, '0').toInt() * 1_000_000,
        )
    }.getOrNull() ?: return null
    val offset = UtcOffset(minutes = offsetMinutes)
    return RefillAnchor(wall.toInstant(offset), offset)
}

/**
 * Port of upstream `getAnchoredBoundaryAfter`: the first period boundary strictly after [after],
 * boundaries falling on the anchor plus whole intervals either way. Months are counted on the
 * anchor's wall clock, a day the month lacks falling back to its last day. Null for a non-positive
 * or fractional interval.
 */
fun anchoredBoundaryAfter(after: Instant, anchor: RefillAnchor, value: Double, unit: RefillIntervalUnit): Instant? {
    if (value <= 0 || value != floor(value)) return null
    val interval = value.toLong()
    if (unit != RefillIntervalUnit.MONTHS) {
        val unitMillis = unitMillis(unit)
        if (interval > Long.MAX_VALUE / unitMillis) return null
        val stepMillis = unitMillis * interval
        val k = (after - anchor.time).inWholeMilliseconds.floorDiv(stepMillis) + 1
        return anchor.time + (k * stepMillis).milliseconds
    }
    val wall = after.toLocalDateTime(anchor.offset.asTimeZone())
    val anchorWall = anchor.time.toLocalDateTime(anchor.offset.asTimeZone())
    val elapsed = (wall.year - anchorWall.year) * MONTHS_PER_YEAR + (wall.month.ordinal - anchorWall.month.ordinal)
    var k = elapsed.toLong().floorDiv(interval)
    while (monthlyBoundary(anchor, anchorWall, k * interval) <= after) k++
    while (monthlyBoundary(anchor, anchorWall, (k - 1) * interval) > after) k--
    return monthlyBoundary(anchor, anchorWall, k * interval)
}

private fun unitMillis(unit: RefillIntervalUnit): Long = when (unit) {
    RefillIntervalUnit.SECONDS -> 1.seconds
    RefillIntervalUnit.MINUTES -> 1.minutes
    RefillIntervalUnit.HOURS -> 1.hours
    RefillIntervalUnit.DAYS -> 1.days
    RefillIntervalUnit.WEEKS -> DAYS_PER_WEEK.days
    RefillIntervalUnit.MONTHS -> error("months are counted on the calendar")
}.inWholeMilliseconds

private fun monthlyBoundary(anchor: RefillAnchor, anchorWall: LocalDateTime, months: Long): Instant {
    val index = anchorWall.year * MONTHS_PER_YEAR.toLong() + anchorWall.month.ordinal + months
    val year = index.floorDiv(MONTHS_PER_YEAR.toLong()).toInt()
    val month = Month.entries[(index - year.toLong() * MONTHS_PER_YEAR).toInt()]
    val day = minOf(anchorWall.day, YearMonth(year, month).numberOfDays)
    return LocalDateTime(year, month, day, anchorWall.hour, anchorWall.minute, anchorWall.second, anchorWall.nanosecond)
        .toInstant(anchor.offset)
}
