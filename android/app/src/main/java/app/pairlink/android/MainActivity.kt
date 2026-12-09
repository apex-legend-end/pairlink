package app.pairlink.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/** The one screen of the phone app: pairing, permissions, and a few handy buttons. */
class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var statusView: TextView
    private lateinit var checksView: TextView
    private lateinit var codeField: EditText
    private lateinit var hostField: EditText
    private lateinit var runButton: Button

    private val pickFilesRequest = 7

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        setContentView(buildScreen())
    }

    override fun onResume() {
        super.onResume()
        Link.onChange = { runOnUiThread { refresh() } }
        refresh()
    }

    override fun onPause() {
        Link.onChange = null
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pickFilesRequest || resultCode != RESULT_OK || data == null) return
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) Files.sendUri(this, clip.getItemAt(i).uri)
        } else {
            val single = data.data
            if (single != null) Files.sendUri(this, single)
        }
    }

    // ------------------------------------------------------------------ status

    private fun listenerEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        return enabled.contains(packageName)
    }

    private fun granted(permission: String): Boolean =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        statusView.text = Link.status
        val sb = StringBuilder()
        sb.append(if (prefs.secret.isNotEmpty()) "✅ Pairing code saved\n" else "❌ Pairing code: not entered (step 1)\n")
        sb.append(if (listenerEnabled()) "✅ Notification access: on\n" else "❌ Notification access: off (step 2)\n")
        sb.append(
            if (granted(Manifest.permission.READ_SMS) && granted(Manifest.permission.SEND_SMS)) "✅ Texts: allowed\n"
            else "⚠ Texts: not allowed (step 3, only for the Messages window)\n"
        )
        checksView.text = sb.toString().trimEnd()
        runButton.text = if (prefs.enabled) "Stop Pairlink" else "Start Pairlink"
    }

    // ------------------------------------------------------------------ screen building

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun heading(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 18f
        t.setTypeface(t.typeface, android.graphics.Typeface.BOLD)
        t.setPadding(0, dp(22), 0, dp(6))
        return t
    }

    private fun body(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 15f
        t.setPadding(0, dp(2), 0, dp(6))
        return t
    }

    private fun button(text: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.isAllCaps = false
        b.setOnClickListener { onClick() }
        return b
    }

    private fun field(hint: String): EditText {
        val e = EditText(this)
        e.hint = hint
        e.inputType = InputType.TYPE_CLASS_TEXT
        return e
    }

    private fun buildScreen(): View {
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(dp(18), dp(24), dp(18), dp(40))

        val title = TextView(this)
        title.text = "Pairlink"
        title.textSize = 26f
        title.setTypeface(title.typeface, android.graphics.Typeface.BOLD)
        column.addView(title)
        column.addView(body("Connects this phone to your Mac over your home Wi-Fi: notifications, texts, shared clipboard, files and links. Nothing goes through the internet, and everything is encrypted."))

        statusView = TextView(this)
        statusView.textSize = 17f
        statusView.setPadding(0, dp(12), 0, dp(4))
        column.addView(statusView)
        checksView = body("")
        column.addView(checksView)

        column.addView(heading("1. Pair with your Mac"))
        column.addView(body("On the Mac, click the Pairlink icon in the menu bar and choose \"Show pairing code\". Type it here."))
        codeField = field("Pairing code, like ABCD-EFGH-IJKL-MNOP")
        codeField.setText(prefs.secret)
        column.addView(codeField)
        hostField = field("Mac address (optional, like 192.168.1.20)")
        hostField.setText(prefs.host)
        column.addView(hostField)
        column.addView(button("Save and connect") { saveAndConnect() })

        column.addView(heading("2. Show notifications on the Mac"))
        column.addView(button("2. Allow notification access") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        column.addView(body("If the switch is greyed out and says \"Restricted setting\": tap App info below, then the three dots at the top right, choose \"Allow restricted settings\", and try again."))
        column.addView(button("Open App info") {
            val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            i.data = Uri.parse("package:$packageName")
            startActivity(i)
        })

        column.addView(heading("3. Texts (optional)"))
        column.addView(body("Lets the Mac's Messages window read and send plain text messages (SMS)."))
        column.addView(button("3. Allow texts and contacts") {
            requestPermissions(
                arrayOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS), 1
            )
        })

        column.addView(heading("4. Keep it running"))
        if (Build.VERSION.SDK_INT >= 33) {
            column.addView(button("Allow Pairlink's own notices") {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            })
        }
        column.addView(button("Let Pairlink run in the background") {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                Toast.makeText(this, "Already allowed.", Toast.LENGTH_SHORT).show()
            } else {
                val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                i.data = Uri.parse("package:$packageName")
                startActivity(i)
            }
        })

        column.addView(heading("Options"))
        val mirror = Switch(this)
        mirror.text = "Show my phone's notifications on the Mac"
        mirror.textSize = 16f
        mirror.isChecked = prefs.mirrorNotifications
        mirror.setOnCheckedChangeListener { _, checked -> prefs.mirrorNotifications = checked }
        column.addView(mirror)
        val macClip = Switch(this)
        macClip.text = "Use text I copy on the Mac"
        macClip.textSize = 16f
        macClip.isChecked = prefs.useMacClipboard
        macClip.setOnCheckedChangeListener { _, checked -> prefs.useMacClipboard = checked }
        column.addView(macClip)

        column.addView(heading("Handy buttons"))
        column.addView(body("Android only lets the app on screen read the clipboard, so sending your phone's clipboard to the Mac takes a tap. The Pairlink notification has a \"Send clipboard\" button too. You can also use \"Send to Mac\" in any Share menu."))
        column.addView(button("Send my clipboard to the Mac") { sendClipboardNow() })
        column.addView(button("Send files to the Mac...") {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type = "*/*"
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            @Suppress("DEPRECATION")
            startActivityForResult(i, pickFilesRequest)
        })
        runButton = button("Start Pairlink") { toggleRunning() }
        column.addView(runButton)

        val scroll = ScrollView(this)
        scroll.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        scroll.addView(column)
        return scroll
    }

    // ------------------------------------------------------------------ actions

    private fun saveAndConnect() {
        val code = Crypto.normalizeCode(codeField.text.toString())
        if (Crypto.decodeCode(code) == null) {
            Toast.makeText(this, "That pairing code isn't right. It has 16 letters and digits.", Toast.LENGTH_LONG).show()
            return
        }
        prefs.secret = code
        prefs.host = hostField.text.toString()
        // Restart so the new code is used straight away.
        LinkService.stop(this)
        LinkService.start(this)
        refresh()
    }

    private fun toggleRunning() {
        if (prefs.enabled) {
            LinkService.stop(this)
        } else {
            if (Crypto.decodeCode(prefs.secret) == null) {
                Toast.makeText(this, "Enter the pairing code first (step 1).", Toast.LENGTH_LONG).show()
                return
            }
            LinkService.start(this)
        }
        refresh()
    }

    private fun sendClipboardNow() {
        val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = manager.primaryClip
        var text = ""
        if (clip != null && clip.itemCount > 0) {
            text = clip.getItemAt(0).coerceToText(this)?.toString() ?: ""
        }
        if (text.isBlank()) {
            Toast.makeText(this, "Nothing copied to send.", Toast.LENGTH_SHORT).show()
        } else if (Link.send(JSONObject().put("t", "clip").put("text", text))) {
            Toast.makeText(this, "Sent your clipboard to the Mac.", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Not connected to your Mac.", Toast.LENGTH_SHORT).show()
        }
    }
}
