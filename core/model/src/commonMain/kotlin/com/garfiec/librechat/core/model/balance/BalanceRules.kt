package com.garfiec.librechat.core.model.balance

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
fun Balance.grantedAllotment(): Double? {
    val granted = allotment?.takeIf { it.isFinite() && it > 0 } ?: return null
    val grantedAt = allottedAt?.let(::parseIsoInstantOrNull) ?: return null
    val refilledAt = lastRefill?.let(::parseIsoInstantOrNull) ?: return null
    return granted.takeIf { grantedAt >= refilledAt }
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

/**
 * When the next auto-refill (or reset) becomes eligible: upstream `getNextRefillDate`. Null without
 * auto-refill, with a field missing or a unit this mirror doesn't know (a newer server), and for an
 * interval no date can be built from.
 */
fun Balance.nextRefill(timeZone: TimeZone = TimeZone.currentSystemDefault()): Instant? {
    if (!autoRefillEnabled) return null
    val last = lastRefill?.let(::parseIsoInstantOrNull) ?: return null
    val value = refillIntervalValue ?: return null
    val unit = RefillIntervalUnit.fromWire(refillIntervalUnit) ?: return null
    val anchor = parseRefillAnchor(refillAnchor)
    // An interval too large for a calendar date throws, here or when the screen formats it.
    return runCatching {
        val boundary = if (anchor != null) {
            anchoredBoundaryAfter(last, anchor, value, unit)
        } else {
            refillEligibility(last, value, unit, timeZone)
        }
        boundary?.also { it.toLocalDateTime(timeZone) }
    }.getOrNull()
}

/**
 * One reading of the balance as every surface shows it (upstream `summarizeBalance` in
 * `client/src/utils/balance.ts`): the credits, what the period started with, the share spent and when
 * it next refills or resets.
 */
data class BalanceSummary(
    val display: BalanceDisplay,
    val credits: Double,
    val allotment: Double?,
    val usedPercent: Int?,
    /** `refillMode: "reset"`: the allowance replaces the balance rather than topping it up. */
    val reset: Boolean,
    val nextRefill: Instant?,
    /** Periods fall on fixed calendar boundaries (`refillAnchor`), so the reset reads as a date. */
    val anchored: Boolean,
) {
    /** Upstream `BalanceTone`: empty is danger, [BALANCE_WARNING_PERCENT] spent or more a warning. */
    val tone: BalanceTone
        get() = when {
            credits <= 0 -> BalanceTone.DANGER
            usedPercent != null && usedPercent >= BALANCE_WARNING_PERCENT -> BalanceTone.WARNING
            else -> BalanceTone.NORMAL
        }

    /**
     * Under [fraction] of the allotment is left, or nothing at all. Without an allotment it is
     * measured against [DEFAULT_START_BALANCE].
     */
    fun isRunningLow(fraction: Double): Boolean {
        if (credits <= 0) return true
        return credits < (allotment ?: DEFAULT_START_BALANCE) * fraction
    }
}

/** Upstream `balanceSchema`'s `startBalance` default: what a deployment grants when it names no amount. */
const val DEFAULT_START_BALANCE = 20_000.0

enum class BalanceTone { NORMAL, WARNING, DANGER }

/** Upstream `BALANCE_WARNING_PERCENT`: the share spent at which the balance reads as running low. */
const val BALANCE_WARNING_PERCENT = 90

fun Balance.summarize(
    display: BalanceDisplay,
    startBalance: Double?,
    timeZone: TimeZone = TimeZone.currentSystemDefault(),
): BalanceSummary {
    val credits = tokenCredits.takeIf { it.isFinite() } ?: 0.0
    val allotment = allotment(startBalance)
    return BalanceSummary(
        display = display,
        credits = credits,
        allotment = allotment,
        usedPercent = usedPercent(credits, allotment),
        reset = refillMode == "reset",
        nextRefill = nextRefill(timeZone),
        anchored = autoRefillEnabled && parseRefillAnchor(refillAnchor) != null,
    )
}

/** What [UsageFigure.amount] counts (upstream `UsageUnit`). */
enum class UsageUnit { USED, CREDITS_USED, REMAINING }

/**
 * The balance's one figure: [percent] used under [BalanceDisplay.PERCENT], else [amount] credits in
 * the deployment's unit, counted by [unit].
 */
data class UsageFigure(val unit: UsageUnit, val amount: Double = 0.0, val percent: Int? = null)

/**
 * Upstream `usageFigure` (`client/src/utils/balance.ts`): what has been used, measured against the
 * allowance. Without an allowance, or above it, an amount reads what remains; a percent without an
 * allowance has nothing to read and is null.
 */
fun BalanceSummary.usageFigure(): UsageFigure? {
    if (display == BalanceDisplay.PERCENT) {
        return usedPercent?.let { UsageFigure(UsageUnit.USED, percent = it) }
    }
    val whole = allotment
    if (whole == null || credits > whole) return UsageFigure(UsageUnit.REMAINING, amount = credits)
    val used = minOf(whole - credits, whole)
    return UsageFigure(if (display == BalanceDisplay.CREDITS) UsageUnit.CREDITS_USED else UsageUnit.USED, amount = used)
}
