package com.garfiec.librechat.core.model

import kotlinx.serialization.Serializable

/**
 * `GET /api/balance`. Every amount is a plain JS number upstream: spends are multiplied by
 * fractional rates and never rounded, so [tokenCredits] is fractional after ordinary use.
 *
 * The refill fields are present only when auto-refill is enabled for the user.
 */
@Serializable
data class Balance(
    val tokenCredits: Double = 0.0,
    val autoRefillEnabled: Boolean = false,
    val refillIntervalValue: Double? = null,
    /** Upstream `RefillIntervalUnit` (`seconds` … `months`), kept raw so a new unit still decodes. */
    val refillIntervalUnit: String? = null,
    /** ISO-8601 date of the last refill (or the period start), sent by every server from 0.8.9. */
    val lastRefill: String? = null,
    val refillAmount: Double? = null,
    /**
     * Upstream `BalanceRefillMode` (v0.8.9-rc1): `add` (absent on older servers) tops the balance up
     * when it runs out; `reset` replaces it with the allowance once the interval has passed.
     */
    val refillMode: String? = null,
    /**
     * ISO-8601 timestamp with an explicit offset that refill periods are aligned to (0.8.10-rc1); null
     * or absent for periods that run from the last refill.
     */
    val refillAnchor: String? = null,
    /** The credits the current period was granted (0.8.9), valid only from [allottedAt] on. */
    val allotment: Double? = null,
    /** ISO-8601 date [allotment] was granted. */
    val allottedAt: String? = null,
)
