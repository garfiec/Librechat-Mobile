package com.garfiec.librechat.feature.chat.viewmodel.delegate

import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.darwin.NSObjectProtocol

/**
 * [PlatformAudioGuard] over the audio session's interruptions: iOS interrupts the session when a
 * call, an alarm, Siri or another app takes the audio. Recording takes the session itself, and
 * fails to start while a call holds it.
 */
class IosAudioGuard : PlatformAudioGuard {

    private var observer: NSObjectProtocol? = null

    override fun acquire(onLost: () -> Unit): Boolean {
        if (observer != null) return true
        observer = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVAudioSessionInterruptionNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val type = notification?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber
            if (observer != null && type?.unsignedLongValue == AVAudioSessionInterruptionTypeBegan) {
                release()
                onLost()
            }
        }
        return true
    }

    override fun release() {
        observer?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        observer = null
    }
}
