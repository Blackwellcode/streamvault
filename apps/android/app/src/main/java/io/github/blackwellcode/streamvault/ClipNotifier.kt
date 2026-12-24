package io.github.blackwellcode.streamvault

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import io.github.blackwellcode.streamvault.data.ClipFiles
import io.github.blackwellcode.streamvault.live.StreamerPictures
import io.github.blackwellcode.streamvault.player.ClipController
import io.github.blackwellcode.streamvault.player.ClipUiState

/**
 * Posts an Android notification for completed or failed clips when the app is not in the
 * foreground (background, picture-in-picture, clip from a tile or media notification).
 * In the foreground, the UI shows the message itself.
 */
class ClipNotifier(private val app: Application, private val picture: suspend (streamer: String) -> Bitmap?) {
    private var resumed = 0

    /** Call early (Application.onCreate) so the foreground count stays accurate. */
    fun register() {
        createChannel()
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { resumed++ }
            override fun onActivityPaused(activity: Activity) { resumed = (resumed - 1).coerceAtLeast(0) }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** Observes clip progress; call once as soon as [ClipController] exists. */
    fun watch(clips: ClipController, scope: CoroutineScope) {
        scope.launch {
            clips.state.collect { state ->
                if (resumed > 0) return@collect
                when (state) {
                    is ClipUiState.Saved -> notifySaved(state, largeIcon(clips.streamer))
                    is ClipUiState.Failed -> notifyFailed(state.message, largeIcon(clips.streamer))
                    else -> Unit
                }
            }
        }
    }

    private suspend fun largeIcon(streamer: String?): Bitmap? {
        if (streamer.isNullOrBlank()) return null
        return StreamerPictures.round(withTimeoutOrNull(StreamerPictures.TIMEOUT_MS) { picture(streamer) }, streamer)
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Clips", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Notifies about finished clips while the app is in the background"
        }
        app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    private fun notifySaved(state: ClipUiState.Saved, icon: Bitmap?) {
        val uri = Uri.parse(state.galleryUri)
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, VIDEO_MP4)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val send = Intent(Intent.ACTION_SEND)
            .setType(VIDEO_MP4)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val share = Intent.createChooser(send, "Share clip").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val title = if (state.trimmed) "Trimmed clip saved" else "Clip saved"
        val text = state.job.clipFilename ?: "In your gallery under ${ClipFiles.RELATIVE_DIR}"
        val builder = baseBuilder(title, text, icon)
            .setContentIntent(activityIntent(REQUEST_VIEW, view))
            .addAction(0, "View", activityIntent(REQUEST_VIEW, view))
            .addAction(0, "Share", activityIntent(REQUEST_SHARE, share))
        post(builder)
    }

    private fun notifyFailed(message: String, icon: Bitmap?) {
        val open = Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        post(baseBuilder("Clip failed", message, icon).setContentIntent(activityIntent(REQUEST_OPEN, open)))
    }

    /** Removes the message about the last clip. */
    fun clear() = NotificationManagerCompat.from(app).cancel(NOTIFICATION_ID)

    private fun baseBuilder(title: String, text: String, icon: Bitmap?): NotificationCompat.Builder =
        NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_clip)
            .setLargeIcon(icon)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)

    private fun activityIntent(requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(
            app,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun post(builder: NotificationCompat.Builder) {
        if (!canPost(app)) return
        try {
            NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, builder.build())
        } catch (e: SecurityException) {
            Log.e(TAG, "Clip notification denied", e)
        }
    }

    companion object {
        private const val TAG = "ClipNotifier"
        private const val CHANNEL_ID = "clips"
        private const val NOTIFICATION_ID = 4711
        private const val REQUEST_VIEW = 1
        private const val REQUEST_SHARE = 2
        private const val REQUEST_OPEN = 3
        private const val VIDEO_MP4 = "video/mp4"

        /** Starting with Android 13, every notification requires runtime permission. */
        fun needsPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED

        private fun canPost(context: Context): Boolean =
            !needsPermission(context) && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }
}
