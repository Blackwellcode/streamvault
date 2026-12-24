package io.github.blackwellcode.streamvault.live

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import io.github.blackwellcode.streamvault.ClipNotifier
import io.github.blackwellcode.streamvault.MainActivity
import io.github.blackwellcode.streamvault.R
import io.github.blackwellcode.streamvault.data.Channel
import io.github.blackwellcode.streamvault.data.TwitchParsing

/** Shows a notification per channel; tapping opens its live player. */
class LiveAlertNotifier(private val app: Application) : LiveAlertSink {

    fun register() {
        val channel = NotificationChannel(CHANNEL_ID, "Live alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Notifies you when a channel goes live"
        }
        app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    override fun show(login: String, channel: Channel, own: Boolean, picture: Bitmap?) {
        if (!canPost(app)) return
        val text = liveAlertText(channel)
        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_live)
            .setLargeIcon(StreamerPictures.round(picture, channel.displayName))
            .setContentTitle(text.title)
            .setContentText(text.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.message))
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent(login))
            .addAction(0, "Don't alert again", LiveAlertMuteReceiver.intent(app, login, own))
            .build()
        try {
            NotificationManagerCompat.from(app).notify(login, NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            // The permission can be revoked between check and call.
            Log.e(TAG, "Live alert not allowed", e)
        }
    }

    /** Shows what an alert looks like; false when notifications are turned off for the app or the category. */
    fun showTest(): Boolean {
        if (!canPost(app)) return false
        val open = PendingIntent.getActivity(
            app, 0, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_live)
            .setLargeIcon(StreamerPictures.round(null, "StreamVault"))
            .setContentTitle("Test alert")
            .setContentText("This is what a live alert looks like.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        return try {
            NotificationManagerCompat.from(app).notify(TEST_ID, notification)
            true
        } catch (e: SecurityException) {
            Log.e(TAG, "Test alert not allowed", e)
            false
        }
    }

    override fun remove(login: String) = NotificationManagerCompat.from(app).cancel(login, NOTIFICATION_ID)

    override fun removeAll() {
        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        manager.activeNotifications.filter { it.id == NOTIFICATION_ID }.forEach { manager.cancel(it.tag, it.id) }
    }

    override fun showSignInNeeded() {
        if (!canPost(app)) return
        val open = PendingIntent.getActivity(
            app, 0, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        val text = "Your session has expired. Live alerts will resume after you sign in."
        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_live)
            .setContentTitle("Please sign in again")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            NotificationManagerCompat.from(app).notify(SIGN_IN_ID, notification)
        } catch (e: SecurityException) {
            Log.e(TAG, "Sign-in notification not allowed", e)
        }
    }

    override fun removeSignInNeeded() = NotificationManagerCompat.from(app).cancel(SIGN_IN_ID)

    private fun openIntent(login: String): PendingIntent {
        // Own address per channel: otherwise all alerts would share the same PendingIntent.
        val intent = Intent(app, MainActivity::class.java)
            .setAction(ACTION_OPEN_LIVE)
            .setData("$SCHEME:$login".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(app, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        private const val TAG = "LiveAlertNotifier"
        private const val CHANNEL_ID = "live"
        private const val NOTIFICATION_ID = 4720
        private const val SIGN_IN_ID = 4721
        private const val TEST_ID = 4722
        private const val ACTION_OPEN_LIVE = "io.github.blackwellcode.streamvault.OPEN_LIVE"
        private const val SCHEME = "streamvault-live"

        /** Notifications of this app and the “Live alerts” category are allowed in the system. */
        fun canPost(context: Context): Boolean {
            val manager = NotificationManagerCompat.from(context)
            return !ClipNotifier.needsPermission(context) && manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        /** Login from a tapped alert or a link `streamvault://live/<login>`. Any app can start the activity, so it is strictly checked. */
        fun loginFrom(intent: Intent?): String? {
            // The old intent may arrive again from the app overview: do not open again.
            if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
            if (intent.action == Intent.ACTION_VIEW) return liveLinkLogin(intent.dataString)
            if (intent.action != ACTION_OPEN_LIVE) return null
            val data = intent.data?.takeIf { it.scheme == SCHEME } ?: return null
            return data.schemeSpecificPart?.takeIf(TwitchParsing::isLogin)
        }
    }
}
