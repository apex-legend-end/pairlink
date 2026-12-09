package app.pairlink.android

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Android lets an app you approve read the phone's notifications. This is what makes your phone's
 * notifications show up on the Mac, and lets you reply to chats from there.
 */
class PairlinkNotificationListener : NotificationListenerService() {

    companion object {
        @Volatile
        var instance: PairlinkNotificationListener? = null

        private class Reply(val pending: PendingIntent, val input: RemoteInput)

        private val replies = ConcurrentHashMap<String, Reply>()

        fun dismiss(id: String) {
            instance?.cancelNotification(id)
        }

        /** Sends [text] as a reply to the notification with this id. Returns false if that is not possible. */
        fun reply(context: Context, id: String, text: String): Boolean {
            val entry = replies[id] ?: return false
            val intent = Intent()
            val results = Bundle()
            results.putCharSequence(entry.input.resultKey, text)
            RemoteInput.addResultsToIntent(arrayOf(entry.input), intent, results)
            return try {
                entry.pending.send(context, 0, intent)
                true
            } catch (e: PendingIntent.CanceledException) {
                false
            }
        }
    }

    override fun onListenerConnected() {
        instance = this
        Link.service?.pushInitial()
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!Prefs(this).mirrorNotifications) return
        val json = toJson(sbn) ?: return
        Link.send(json)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        replies.remove(sbn.key)
        Link.send(JSONObject().put("t", "notif_gone").put("id", sbn.key))
    }

    /** Every notification currently showing, for when the Mac connects. */
    fun snapshot(): List<JSONObject> {
        if (!Prefs(this).mirrorNotifications) return emptyList()
        val active = try {
            activeNotifications
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        val out = ArrayList<JSONObject>()
        for (sbn in active) {
            val json = toJson(sbn)
            if (json != null) {
                // Already showing on the phone: the Mac shows these quietly, without a banner.
                json.put("initial", true)
                out.add(json)
            }
        }
        return out
    }

    private fun toJson(sbn: StatusBarNotification): JSONObject? {
        val n = sbn.notification ?: return null
        if (sbn.packageName == packageName) return null
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return null
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        when (n.category) {
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_SYSTEM,
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_NAVIGATION -> return null
        }

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val plain = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val text = big ?: plain ?: ""
        if (title.isEmpty() && text.isEmpty()) return null

        var appName = sbn.packageName
        try {
            val info = packageManager.getApplicationInfo(sbn.packageName, 0)
            appName = packageManager.getApplicationLabel(info).toString()
        } catch (e: Exception) {
            // keep the package name
        }

        var canReply = false
        val actions = n.actions
        if (actions != null) {
            for (action in actions) {
                val inputs = action.remoteInputs ?: continue
                val free = inputs.firstOrNull { it.allowFreeFormInput } ?: continue
                val pending = action.actionIntent ?: continue
                replies[sbn.key] = Reply(pending, free)
                canReply = true
                break
            }
        }

        val convo = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString() ?: ""
        return JSONObject()
            .put("t", "notif")
            .put("id", sbn.key)
            .put("pkg", sbn.packageName)
            .put("app", appName)
            .put("title", title)
            .put("text", text)
            .put("convo", convo)
            .put("ts", sbn.postTime)
            .put("reply", canReply)
    }
}
