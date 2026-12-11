package com.garfiec.librechat.core.common.locale

/**
 * The languages the device reads, most preferred first, as BCP-47 tags. Never the in-app language:
 * callers put that first themselves (see `localeCandidates`).
 */
expect fun deviceLocaleTags(): List<String>
