package app.pairlink.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts the connection again after the phone restarts. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = Prefs(context)
        if (prefs.enabled && prefs.secret.isNotEmpty()) {
            LinkService.start(context)
        }
    }
}
