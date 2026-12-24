package io.github.blackwellcode.streamvault.live

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import io.github.blackwellcode.streamvault.StreamVaultApp
import io.github.blackwellcode.streamvault.data.TwitchParsing

/** “Do not alert again” on the alert: turns off the channel without opening the app. Not exported. */
class LiveAlertMuteReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val login = intent.data?.schemeSpecificPart?.takeIf(TwitchParsing::isLogin) ?: return
        val app = context.applicationContext as StreamVaultApp
        // Also removes the persistent alert.
        val upload = app.liveAlerts.setChannel(login, own = intent.getBooleanExtra(OWN, false), on = false) ?: return
        // Keeps the process awake for the transfer; what does not go through, the next check catches up.
        val pending = goAsync()
        app.appScope.launch {
            withTimeoutOrNull(UPLOAD_MS) { upload.join() }
            pending.finish()
        }
    }

    companion object {
        private const val OWN = "own"
        private const val UPLOAD_MS = 8_000L

        fun intent(context: Context, login: String, own: Boolean): PendingIntent {
            // Own address per channel: otherwise all alerts would share the same PendingIntent.
            val intent = Intent(context, LiveAlertMuteReceiver::class.java)
                .setData("streamvault-mute:$login".toUri())
                .putExtra(OWN, own)
            return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
    }
}
