package com.garfiec.librechat.feature.settings.model

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.model.Balance
import com.garfiec.librechat.core.model.balance.RefillIntervalUnit
import com.garfiec.librechat.core.model.balance.nextRefill
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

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
    // An anchored schedule with an interval no boundary can be built from has no next refill.
    val next = nextRefill(timeZone) ?: return AutoRefillInfo.Unavailable
    return AutoRefillInfo.On(
        reset = refillMode == "reset",
        lastRefill = last,
        refillAmount = amount,
        intervalValue = value,
        intervalUnit = unit,
        nextRefill = next,
    )
}
