package app.pairlink.android

import android.content.Context

/** The few settings Pairlink keeps. They stay on this phone. */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("pairlink", Context.MODE_PRIVATE)

    /** The pairing code shown on the Mac (16 letters and digits, no dashes). Empty until paired. */
    var secret: String
        get() = sp.getString("secret", "") ?: ""
        set(value) {
            sp.edit().putString("secret", value).apply()
        }

    /** Last address that worked for the Mac, or one typed in by hand. */
    var host: String
        get() = sp.getString("host", "") ?: ""
        set(value) {
            sp.edit().putString("host", value.trim()).apply()
        }

    var macName: String
        get() = sp.getString("mac_name", "") ?: ""
        set(value) {
            sp.edit().putString("mac_name", value).apply()
        }

    /** True when the connection should be running (also after a reboot). */
    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        set(value) {
            sp.edit().putBoolean("enabled", value).apply()
        }

    var mirrorNotifications: Boolean
        get() = sp.getBoolean("mirror", true)
        set(value) {
            sp.edit().putBoolean("mirror", value).apply()
        }

    /** When on, text copied on the Mac is placed on this phone's clipboard. */
    var useMacClipboard: Boolean
        get() = sp.getBoolean("mac_clip", true)
        set(value) {
            sp.edit().putBoolean("mac_clip", value).apply()
        }
}
