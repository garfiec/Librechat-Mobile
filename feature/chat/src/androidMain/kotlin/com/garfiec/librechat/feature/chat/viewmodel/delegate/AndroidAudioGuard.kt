package com.garfiec.librechat.feature.chat.viewmodel.delegate

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * [PlatformAudioGuard] over audio focus, the phone's audio mode and what else is playing.
 *
 * [recognizerTakesFocus]: the system recognizer requests transient focus for itself, so while it
 * listens a transient loss says nothing about anybody else. The mode and playback listeners cover
 * calls, alarms and navigation prompts then.
 */
class AndroidAudioGuard(
    private val appContext: Context,
    private val recognizerTakesFocus: () -> Boolean,
) : PlatformAudioGuard {

    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var onLost: (() -> Unit)? = null
    private var focusRequest: AudioFocusRequest? = null
    private var modeWatch: ModeWatch? = null

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            if (configs.interrupt()) lose()
        }
    }

    override fun acquire(onLost: () -> Unit): Boolean {
        if (this.onLost != null) return true
        val permitted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!permitted || audioManager.mode != AudioManager.MODE_NORMAL) return false
        // An alarm gives up its focus when asked, but goes on sounding.
        if (audioManager.activePlaybackConfigurations.interrupt()) return false
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener(::onFocusChange, mainHandler)
            .build()
        if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        this.onLost = onLost
        focusRequest = request
        audioManager.registerAudioPlaybackCallback(playbackCallback, mainHandler)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) modeWatch = ModeWatch()
        return true
    }

    override fun release() {
        if (onLost == null) return
        onLost = null
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
        audioManager.unregisterAudioPlaybackCallback(playbackCallback)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) modeWatch?.stop()
        modeWatch = null
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> lose()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                if (!recognizerTakesFocus()) lose()
        }
    }

    private fun List<AudioPlaybackConfiguration>.interrupt(): Boolean = any { it.audioAttributes.usage in INTERRUPTING_USAGES }

    private fun lose() {
        val callback = onLost ?: return
        release()
        callback()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private inner class ModeWatch {
        private val listener = AudioManager.OnModeChangedListener { mode ->
            if (mode != AudioManager.MODE_NORMAL) lose()
        }

        init {
            audioManager.addOnModeChangedListener(ContextCompat.getMainExecutor(appContext), listener)
        }

        fun stop() = audioManager.removeOnModeChangedListener(listener)
    }

    private companion object {
        val INTERRUPTING_USAGES = setOf(
            AudioAttributes.USAGE_ALARM,
            AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
            AudioAttributes.USAGE_VOICE_COMMUNICATION,
            AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE,
        )
    }
}
