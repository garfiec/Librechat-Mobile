package com.garfiec.librechat.core.notifications

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.notifications.resources.Res
import com.garfiec.librechat.core.notifications.resources.channel_live_replies
import com.garfiec.librechat.core.notifications.resources.channel_live_replies_description
import com.garfiec.librechat.core.notifications.resources.live_reply_fallback_title
import com.garfiec.librechat.core.notifications.resources.live_reply_open
import com.garfiec.librechat.core.notifications.resources.live_reply_public
import com.garfiec.librechat.core.notifications.resources.live_reply_starting
import com.garfiec.librechat.core.notifications.resources.live_reply_step
import com.garfiec.librechat.core.notifications.resources.live_reply_stop
import com.garfiec.librechat.core.notifications.resources.live_reply_thinking
import com.garfiec.librechat.core.notifications.resources.live_reply_title
import com.garfiec.librechat.core.notifications.resources.live_reply_using_tools
import com.garfiec.librechat.core.notifications.resources.live_reply_waiting
import com.garfiec.librechat.core.notifications.resources.live_reply_writing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private const val LIVE_CHANNEL_ID = "live_replies"
private const val LIVE_NOTIFICATION_ID = 2
private const val PLACEHOLDER_TITLE = "New Chat"

/**
 * Android 16+: a foreground service, so a reply the user left keeps streaming, with its progress as
 * a promoted Live Update. Older versions detach the reply and the reply watcher announces it.
 */
class AndroidLiveReplyKeepAlive(private val context: Context) : LiveReplyKeepAlive {
    private val manager = NotificationManagerCompat.from(context)

    override fun available(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA || !manager.areNotificationsEnabled()) return false
        // A channel the user turned off would hide the progress while the service still ran.
        return manager.getNotificationChannelCompat(LIVE_CHANNEL_ID)?.importance != NotificationManagerCompat.IMPORTANCE_NONE
    }

    override fun start(): Boolean = try {
        ContextCompat.startForegroundService(context, Intent(context, LiveReplyService::class.java))
        true
    } catch (e: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException: the app was no longer visible enough to start one.
        Logger.w(e) { "Live reply service refused" }
        false
    } catch (e: SecurityException) {
        Logger.w(e) { "Live reply service refused" }
        false
    }
}

/**
 * Holds the process in the foreground while [LiveReplies.current] is set, showing it, and stops when
 * it clears. Every start calls `startForeground`, as each `startForegroundService` requires.
 */
class LiveReplyService : Service(), KoinComponent {
    private val liveReplies: LiveReplies by inject()
    private val settingsDataStore: SettingsDataStore by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            intent.getStringExtra(EXTRA_CONVERSATION)?.let(liveReplies::requestStop)
            return START_NOT_STICKY
        }
        scope.launch {
            val reply = liveReplies.current.value
            ServiceCompat.startForeground(
                this@LiveReplyService,
                LIVE_NOTIFICATION_ID,
                build(reply),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
            if (reply == null) finish() else watch()
        }
        return START_NOT_STICKY
    }

    private fun watch() {
        if (watching != null) return
        watching = scope.launch {
            liveReplies.current.collect { reply ->
                if (reply == null) finish() else notify(build(reply))
            }
        }
    }

    // The service posts only while foreground; on 13+ a missing permission hides it, nothing more.
    @SuppressLint("MissingPermission")
    private fun notify(notification: Notification) {
        NotificationManagerCompat.from(this).notify(LIVE_NOTIFICATION_ID, notification)
    }

    private fun finish() {
        watching?.cancel()
        watching = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Android 15+ caps a data-sync service's time; the reply watcher still announces the reply. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        finish()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun build(reply: LiveReply?): Notification {
        applyAppLanguage(settingsDataStore)
        ensureChannel()
        val publicVersion = NotificationCompat.Builder(this, LIVE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_reply)
            .setContentText(getString(Res.string.live_reply_public))
            .build()
        val waiting = reply?.activity == LiveReplyActivity.WaitingForYou
        val builder = NotificationCompat.Builder(this, LIVE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_reply)
            .setContentTitle(reply?.let { titleOf(it) } ?: getString(Res.string.live_reply_fallback_title))
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setRequestPromotedOngoing(true)
            .setStyle(NotificationCompat.ProgressStyle().setProgressIndeterminate(!waiting))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
        if (reply != null) {
            val open = openIntent(reply)
            builder
                .setContentText(getString(Res.string.live_reply_step, reply.step, getString(reply.activity.label)))
                .setWhen(reply.startedAtEpochMs)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setContentIntent(open)
                .addAction(0, getString(Res.string.live_reply_stop), stopIntent(reply))
                .addAction(0, getString(Res.string.live_reply_open), open)
        }
        return builder.build()
    }

    private suspend fun titleOf(reply: LiveReply): String {
        val title = reply.title?.takeIf { it.isNotBlank() && it != PLACEHOLDER_TITLE }
        val sender = reply.sender?.takeIf { it.isNotBlank() }
        return when {
            title != null && sender != null -> getString(Res.string.live_reply_title, title, sender)
            else -> title ?: sender ?: getString(Res.string.live_reply_fallback_title)
        }
    }

    private fun openIntent(reply: LiveReply): PendingIntent {
        val open = Intent(Intent.ACTION_VIEW, conversationLink(reply.conversationId, reply.accountId).toUri())
            .setPackage(packageName)
        return PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun stopIntent(reply: LiveReply): PendingIntent {
        val stop = Intent(this, LiveReplyService::class.java)
            .setAction(ACTION_STOP)
            .putExtra(EXTRA_CONVERSATION, reply.conversationId)
        return PendingIntent.getService(this, 0, stop, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** Low importance: a live progress never sounds, and Live Updates refuse only a minimal channel. */
    private suspend fun ensureChannel() {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(LIVE_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(Res.string.channel_live_replies))
                .setDescription(getString(Res.string.channel_live_replies_description))
                .build(),
        )
    }

    private companion object {
        const val ACTION_STOP = "com.garfiec.librechat.action.STOP_LIVE_REPLY"
        const val EXTRA_CONVERSATION = "conversation"
    }
}

private val LiveReplyActivity.label: StringResource
    get() = when (this) {
        LiveReplyActivity.Starting -> Res.string.live_reply_starting
        LiveReplyActivity.Thinking -> Res.string.live_reply_thinking
        LiveReplyActivity.UsingTools -> Res.string.live_reply_using_tools
        LiveReplyActivity.Writing -> Res.string.live_reply_writing
        LiveReplyActivity.WaitingForYou -> Res.string.live_reply_waiting
    }
