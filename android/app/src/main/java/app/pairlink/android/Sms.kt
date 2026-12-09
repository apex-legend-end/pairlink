package app.pairlink.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import org.json.JSONArray
import org.json.JSONObject

/**
 * Plain text messages (SMS) stored on the phone. Chats that use RCS ("chat features") or apps
 * like WhatsApp are not stored here, so they only appear as notifications you can reply to.
 */
object Sms {
    private val names = HashMap<String, String>()

    private fun has(context: Context, permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun nameFor(context: Context, number: String): String {
        if (number.isEmpty()) return ""
        names[number]?.let { return it }
        var found = number
        if (has(context, Manifest.permission.READ_CONTACTS)) {
            try {
                val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
                context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) found = c.getString(0) ?: number
                }
            } catch (e: Exception) {
                // keep the number
            }
        }
        names[number] = found
        return found
    }

    fun threads(context: Context): JSONObject {
        val out = JSONObject().put("t", "sms_threads")
        if (!has(context, Manifest.permission.READ_SMS)) {
            return out.put("error", "Allow texts on the phone first: open Pairlink and tap step 3.")
        }
        val list = JSONArray()
        val seen = HashSet<Long>()
        try {
            val projection = arrayOf("thread_id", "address", "body", "date", "type")
            context.contentResolver.query(Telephony.Sms.CONTENT_URI, projection, null, null, "date DESC")?.use { c ->
                var scanned = 0
                while (c.moveToNext() && list.length() < 60 && scanned < 4000) {
                    scanned++
                    val threadId = c.getLong(0)
                    if (!seen.add(threadId)) continue
                    val address = c.getString(1) ?: ""
                    list.put(
                        JSONObject()
                            .put("id", threadId.toString())
                            .put("addr", address)
                            .put("name", nameFor(context, address))
                            .put("snippet", (c.getString(2) ?: "").take(120))
                            .put("ts", c.getLong(3))
                            .put("out", c.getInt(4) != 1)
                    )
                }
            }
        } catch (e: Exception) {
            return out.put("error", "Could not read texts: " + (e.message ?: "unknown reason"))
        }
        return out.put("threads", list)
    }

    fun thread(context: Context, id: String): JSONObject {
        val out = JSONObject().put("t", "sms_thread").put("id", id)
        if (!has(context, Manifest.permission.READ_SMS)) return out.put("error", "Texts are not allowed on the phone yet.")
        val threadId = id.toLongOrNull() ?: return out.put("error", "Unknown conversation.")
        val rows = ArrayList<JSONObject>()
        var address = ""
        try {
            val projection = arrayOf("_id", "address", "body", "date", "type")
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI, projection, "thread_id = ?", arrayOf(threadId.toString()), "date DESC"
            )?.use { c ->
                while (c.moveToNext() && rows.size < 150) {
                    if (address.isEmpty()) address = c.getString(1) ?: ""
                    rows.add(
                        JSONObject()
                            .put("id", c.getLong(0).toString())
                            .put("body", c.getString(2) ?: "")
                            .put("ts", c.getLong(3))
                            .put("out", c.getInt(4) != 1)
                    )
                }
            }
        } catch (e: Exception) {
            return out.put("error", "Could not read this conversation.")
        }
        rows.reverse()
        val msgs = JSONArray()
        for (row in rows) msgs.put(row)
        return out.put("addr", address).put("name", nameFor(context, address)).put("msgs", msgs)
    }

    fun send(context: Context, to: String, body: String): JSONObject {
        val out = JSONObject().put("t", "sms_sent").put("to", to)
        if (to.isBlank() || body.isBlank()) return out.put("ok", false).put("error", "Nothing to send.")
        if (!has(context, Manifest.permission.SEND_SMS)) {
            return out.put("ok", false).put("error", "Allow texts on the phone first: open Pairlink and tap step 3.")
        }
        return try {
            val manager: SmsManager = if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val parts = manager.divideMessage(body)
            manager.sendMultipartTextMessage(to, null, parts, null, null)
            out.put("ok", true)
        } catch (e: Exception) {
            out.put("ok", false).put("error", "The phone would not send it: " + (e.message ?: "unknown reason"))
        }
    }
}
