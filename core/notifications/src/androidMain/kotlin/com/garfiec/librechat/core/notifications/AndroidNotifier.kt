package com.garfiec.librechat.core.notifications

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.garfiec.librechat.core.common.extensions.serverHostLabel
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.data.datastore.AccountEntry
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.model.preferences.DEFAULT_LANGUAGE
import com.garfiec.librechat.core.notifications.resources.Res
import com.garfiec.librechat.core.notifications.resources.channel_replies
import com.garfiec.librechat.core.notifications.resources.channel_replies_description
import com.garfiec.librechat.core.notifications.resources.channel_scheduled
import com.garfiec.librechat.core.notifications.resources.channel_scheduled_description
import com.garfiec.librechat.core.notifications.resources.reply_public_body
import com.garfiec.librechat.core.notifications.resources.scheduled_action_approve
import com.garfiec.librechat.core.notifications.resources.scheduled_action_reject
import com.garfiec.librechat.core.notifications.resources.scheduled_attention_body
import com.garfiec.librechat.core.notifications.resources.scheduled_attention_title
import com.garfiec.librechat.core.notifications.resources.scheduled_public_body
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import java.util.Locale

private const val REPLIES_CHANNEL_ID = "replies"
private const val SCHEDULED_CHANNEL_ID = "scheduled"
private const val NOTIFICATION_ID = 1
private const val LARGE_ICON_PX = 256
private const val LARGE_ICON_TIMEOUT_MS = 1_000L

/** Outside every channel's tag prefix so topic/conversation cancels leave it alone; `cancelAll(null)` clears it on logout. */
private const val ATTENTION_TAG = "attention"

/** Each topic's channel and tag prefix. A posted notification is `notify(<prefix><key>, 1)`. */
private enum class Channel(
    val topic: NotificationTopic,
    val id: String,
    val tagPrefix: String,
    val nameRes: StringResource,
    val descriptionRes: StringResource,
    val publicBodyRes: StringResource,
) {
    Replies(
        NotificationTopic.Replies, REPLIES_CHANNEL_ID, "reply:",
        Res.string.channel_replies, Res.string.channel_replies_description, Res.string.reply_public_body,
    ),
    Scheduled(
        NotificationTopic.ScheduledChats, SCHEDULED_CHANNEL_ID, "scheduled:",
        Res.string.channel_scheduled, Res.string.channel_scheduled_description, Res.string.scheduled_public_body,
    ),
}

internal val NotificationTopic.channelId: String
    get() = Channel.entries.first { it.topic == this }.id

class AndroidNotifier(
    private val context: Context,
    private val settingsDataStore: SettingsDataStore,
    private val accountRoster: AccountRoster,
) : PlatformNotifier {

    private val manager = NotificationManagerCompat.from(context)

    override suspend fun post(notification: ReplyNotification, link: String, silent: Boolean) =
        post(Channel.Replies, notification.conversationId, notification, link, silent)

    override suspend fun post(notification: ScheduledRunNotification, link: String, silent: Boolean) =
        post(Channel.Scheduled, notification.key, notification, link, silent)

    override suspend fun retitle(notification: ReplyNotification, link: String) {
        val tag = Channel.Replies.tagPrefix + notification.conversationId
        if (manager.activeNotifications.none { it.tag == tag }) return
        post(Channel.Replies, notification.conversationId, notification, link, silent = true)
    }

    // Checks areNotificationsEnabled first; on 13+ that is false without POST_NOTIFICATIONS.
    @SuppressLint("MissingPermission")
    private suspend fun post(channel: Channel, key: String, notification: AppNotification, link: String, silent: Boolean) {
        ensureChannel(channel)
        if (!manager.areNotificationsEnabled()) return
        val body = notification.bodyText()
        val account = rosterEntry(notification.accountId)
        // Explicit to this app; the data differs per link, so each gets its own PendingIntent.
        val open = Intent(Intent.ACTION_VIEW, link.toUri()).setPackage(context.packageName)
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            open,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // What a locked screen shows when the user hides sensitive content: no title, no text.
        val publicVersion = NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_stat_reply)
            .setContentText(getString(channel.publicBodyRes))
            .build()
        val built = NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_stat_reply)
            .setContentTitle(notification.titleText())
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setSilent(silent)
            .setSubText(account?.serverUrl?.serverHostLabel())
            .apply { largeIconFor(account)?.let(::setLargeIcon) }
            .apply { (notification as? ScheduledRunNotification)?.let { addQuickDecisions(it) } }
            .build()
        manager.notify(channel.tagPrefix + key, NOTIFICATION_ID, built)
    }

    /**
     * Approve and Reject on a fixed-chat run's short, safe pause. Android 12+ only, where an action can
     * require the device to be unlocked; older versions open the review instead.
     */
    private suspend fun NotificationCompat.Builder.addQuickDecisions(notification: ScheduledRunNotification) {
        val target = notification.quickDecisionTarget ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val canReject = notification.quickApproval?.canReject == true
        addAction(quickDecisionAction(target, approve = true, getString(Res.string.scheduled_action_approve)))
        if (canReject) addAction(quickDecisionAction(target, approve = false, getString(Res.string.scheduled_action_reject)))
    }

    private fun quickDecisionAction(target: QuickDecisionTarget, approve: Boolean, label: String): NotificationCompat.Action {
        val intent = Intent(context, FixedRunDecisionReceiver::class.java)
            .setAction(if (approve) FixedRunDecisionReceiver.ACTION_APPROVE else FixedRunDecisionReceiver.ACTION_REJECT)
            .putExtra(FixedRunDecisionReceiver.EXTRA_TARGET, target.encode())
        val pending = PendingIntent.getBroadcast(
            context,
            (target.runId + approve).hashCode(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(null, label, pending)
            .setAuthenticationRequired(true)
            .setSemanticAction(
                if (approve) NotificationCompat.Action.SEMANTIC_ACTION_NONE else NotificationCompat.Action.SEMANTIC_ACTION_DELETE,
            )
            .build()
    }

    private suspend fun rosterEntry(accountId: AccountId): AccountEntry? =
        accountRoster.snapshot().entries.firstOrNull { it.accountId == accountId.value }

    /**
     * The account's server icon (`interface.logo.iconUrl`), read from the image cache only:
     * `DeploymentIconSync` warmed it, and a post never waits on the network. None when it isn't cached.
     */
    @Suppress("TooGenericExceptionCaught") // a missing icon must never stop the notification
    private suspend fun largeIconFor(account: AccountEntry?): Bitmap? {
        val url = account?.serverIconUrl ?: return null
        return try {
            withTimeoutOrNull(LARGE_ICON_TIMEOUT_MS) {
                val request = ImageRequest.Builder(context)
                    .data(url)
                    .networkCachePolicy(CachePolicy.DISABLED)
                    .allowHardware(false)
                    .size(LARGE_ICON_PX)
                    .build()
                (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    // Checks areNotificationsEnabled first; on 13+ that is false without POST_NOTIFICATIONS.
    @SuppressLint("MissingPermission")
    override suspend fun showAttention(accountId: AccountId, count: Int, link: String) {
        if (count <= 0) {
            manager.cancel(ATTENTION_TAG, NOTIFICATION_ID)
            return
        }
        val channel = Channel.Scheduled
        ensureChannel(channel)
        if (!manager.areNotificationsEnabled()) return
        val open = Intent(Intent.ACTION_VIEW, link.toUri()).setPackage(context.packageName)
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            open,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = getPluralString(Res.plurals.scheduled_attention_title, count, count)
        val publicVersion = NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_stat_reply)
            .setContentText(title)
            .build()
        // Silent and alerting once: it restates what the run notifications already said, for the
        // launcher's dot and count.
        val built = NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_stat_reply)
            .setContentTitle(title)
            .setContentText(getString(Res.string.scheduled_attention_body))
            .setContentIntent(contentIntent)
            .setNumber(count)
            .setSubText(rosterEntry(accountId)?.serverUrl?.serverHostLabel())
            .setAutoCancel(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .build()
        manager.notify(ATTENTION_TAG, NOTIFICATION_ID, built)
    }

    override fun cancel(conversationId: String) {
        Channel.entries.forEach { manager.cancel(it.tagPrefix + conversationId, NOTIFICATION_ID) }
    }

    override fun cancelAll(topic: NotificationTopic?) {
        val prefixes = Channel.entries.filter { topic == null || it.topic == topic }.map { it.tagPrefix }
        manager.activeNotifications
            .filter { posted -> prefixes.any { posted.tag?.startsWith(it) == true } }
            .forEach { manager.cancel(it.tag, it.id) }
        if (topic == null) manager.cancel(ATTENTION_TAG, NOTIFICATION_ID)
    }

    /**
     * Creates the channel, or renames it: an existing channel keeps the user's settings and takes
     * only the new name, so calling this before each post follows a change of app language. A
     * channel appears only once something posts to it.
     */
    private suspend fun ensureChannel(channel: Channel) {
        applyAppLanguage(settingsDataStore)
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(channel.id, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(getString(channel.nameRes))
                .setDescription(getString(channel.descriptionRes))
                .build(),
        )
    }
}

/**
 * Strings here resolve outside composition, from the process default locale. A process the OS
 * started for a background job never composed, so `LocalAppLocale` never set it to the in-app
 * language; set it the same way.
 */
internal suspend fun applyAppLanguage(settingsDataStore: SettingsDataStore) {
    val tag = settingsDataStore.selectedLanguage.first()
    if (tag != DEFAULT_LANGUAGE) Locale.setDefault(Locale.forLanguageTag(tag))
}
