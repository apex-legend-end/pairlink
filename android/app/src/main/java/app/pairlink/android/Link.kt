package app.pairlink.android

import org.json.JSONObject

/** Shared status that the screen and the background parts both read. */
object Link {
    @Volatile
    var status: String = "Not running"

    @Volatile
    var connected: Boolean = false

    @Volatile
    var service: LinkService? = null

    @Volatile
    var onChange: (() -> Unit)? = null

    fun update(text: String, isConnected: Boolean) {
        status = text
        connected = isConnected
        onChange?.invoke()
    }

    /** Sends a message to the Mac if connected. Returns false if it could not be sent. */
    fun send(message: JSONObject): Boolean {
        val svc = service ?: return false
        return svc.send(message)
    }
}
