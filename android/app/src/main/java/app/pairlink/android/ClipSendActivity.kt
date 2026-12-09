package app.pairlink.android

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import org.json.JSONObject

/**
 * Android only lets the app on screen read the clipboard. This invisible screen opens for a
 * split second, reads what you copied, sends it to the Mac, and closes again.
 */
class ClipSendActivity : Activity() {
    private var handled = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true
        val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = manager.primaryClip
        var text = ""
        if (clip != null && clip.itemCount > 0) {
            text = clip.getItemAt(0).coerceToText(this)?.toString() ?: ""
        }
        if (text.isBlank()) {
            Files.toast(this, "Nothing copied to send.")
        } else if (Link.send(JSONObject().put("t", "clip").put("text", text))) {
            Files.toast(this, "Sent your clipboard to the Mac.")
        } else {
            Files.toast(this, "Not connected to your Mac.")
        }
        finish()
    }
}
