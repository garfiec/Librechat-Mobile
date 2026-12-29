package com.garfiec.librechat.core.model.preferences

/**
 * How the steps of an opened activity group hang from its header: a trunk with a [CURVED] branch
 * to each step (the default, as on web), or one [THREAD] through the steps' icons.
 */
enum class StepLineStyle {
    CURVED, THREAD;

    companion object {
        fun fromString(value: String?): StepLineStyle = if (value == "thread") THREAD else CURVED
    }

    fun toStorageString(): String = when (this) {
        CURVED -> "curved"
        THREAD -> "thread"
    }
}
