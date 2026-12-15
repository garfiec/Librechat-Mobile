package com.garfiec.librechat.core.notifications

import android.content.Context
import android.text.format.DateFormat
import org.koin.mp.KoinPlatform

// The user's 12/24-hour switch lives in Settings.System, which needs a Context; before Koin starts
// there is none, and the locale's own clock is the closest answer.
internal actual fun systemUses24HourClock(): Boolean {
    val context = KoinPlatform.getKoinOrNull()?.getOrNull<Context>()
    if (context != null) return DateFormat.is24HourFormat(context)
    val pattern = (java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT) as? java.text.SimpleDateFormat)?.toPattern()
    return pattern != null && pattern.none { it == 'h' || it == 'K' }
}
