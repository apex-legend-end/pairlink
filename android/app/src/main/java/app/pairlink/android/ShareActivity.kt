package app.pairlink.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import org.json.JSONObject

/** The "Send to Mac" choice in the phone's Share menu. Has no screen of its own. */
class ShareActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
        finish()
    }

    @Suppress("DEPRECATION")
    private fun handle(intent: Intent?) {
        if (intent == null) return
        if (!Link.connected) {
            Files.toast(this, "Not connected to your Mac yet. Open Pairlink to check.")
            return
        }
        val uris = ArrayList<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val stream: Uri? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (stream != null) {
                    uris.add(stream)
                } else {
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                    if (!text.isNullOrBlank()) {
                        sendText(text.trim())
                        return
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (list != null) uris.addAll(list)
            }
        }
        for (uri in uris) Files.sendUri(this, uri)
        if (uris.isNotEmpty()) Files.toast(this, "Sending to your Mac...")
    }

    private fun sendText(text: String) {
        val isLink = (text.startsWith("http://") || text.startsWith("https://")) &&
            !text.contains(' ') && !text.contains('\n')
        val message = if (isLink) {
            JSONObject().put("t", "link").put("url", text)
        } else {
            JSONObject().put("t", "clip").put("text", text).put("note", true)
        }
        if (Link.send(message)) Files.toast(this, "Sent to your Mac.") else Files.toast(this, "Could not send. Check the connection.")
    }
}
