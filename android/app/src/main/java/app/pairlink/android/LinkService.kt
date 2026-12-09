package app.pairlink.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Keeps the private connection to the Mac open in the background (shown as a small
 * "Pairlink" notification) and passes messages between the phone's features and the Mac.
 */
class LinkService : Service() {

    companion object {
        const val PORT = 48620
        const val ACTION_STOP = "app.pairlink.android.STOP"
        private const val CHANNEL_STATUS = "pairlink_status"
        private const val CHANNEL_EVENTS = "pairlink_events"
        private const val STATUS_ID = 1

        fun start(context: Context) {
            context.startForegroundService(Intent(context, LinkService::class.java))
        }

        fun stop(context: Context) {
            Prefs(context).enabled = false
            context.stopService(Intent(context, LinkService::class.java))
        }
    }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var key: ByteArray? = null

    @Volatile
    private var running = false

    @Volatile
    private var forceDiscover = false

    /** Set when the Mac says the pairing code is different, so the clear message stays on screen. */
    @Volatile
    private var badCode = false

    private var lastBattery = -1
    private lateinit var prefs: Prefs

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (Link.connected) sendBattery()
        }
    }

    // ------------------------------------------------------------------ service lifecycle

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        Link.service = this
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, "Pairlink connection", NotificationManager.IMPORTANCE_LOW)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_EVENTS, "From your Mac", NotificationManager.IMPORTANCE_DEFAULT)
        )
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.enabled = false
            running = false
            socket?.cancel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        prefs.enabled = true
        val notification = statusNotification(Link.status)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(STATUS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(STATUS_ID, notification)
        }
        if (!running) {
            running = true
            thread(name = "pairlink-link") { loop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        socket?.cancel()
        try {
            unregisterReceiver(batteryReceiver)
        } catch (e: Exception) {
            // not registered
        }
        Link.service = null
        Link.update("Not running", false)
        super.onDestroy()
    }

    // ------------------------------------------------------------------ status notification

    private fun statusNotification(text: String): Notification {
        val clipIntent = Intent(this, ClipSendActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val clipPending = PendingIntent.getActivity(this, 1, clipIntent, PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = Intent(this, LinkService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(this, 2, stopIntent, PendingIntent.FLAG_IMMUTABLE)
        val openPending = PendingIntent.getActivity(
            this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val icon = Icon.createWithResource(this, R.drawable.ic_launcher)
        return Notification.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Pairlink")
            .setContentText(text)
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(icon, "Send clipboard", clipPending).build())
            .addAction(Notification.Action.Builder(icon, "Stop", stopPending).build())
            .build()
    }

    private fun setStatus(text: String, connected: Boolean) {
        Link.update(text, connected)
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(STATUS_ID, statusNotification(text))
    }

    /** A normal notification for something that arrived from the Mac. */
    private fun showEvent(id: Int, title: String, text: String, tap: Intent?) {
        val builder = Notification.Builder(this, CHANNEL_EVENTS)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
        if (tap != null) {
            builder.setContentIntent(
                PendingIntent.getActivity(this, id, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(id, builder.build())
    }

    // ------------------------------------------------------------------ connecting

    private fun pause(ms: Long) {
        var left = ms
        while (running && left > 0L) {
            Thread.sleep(200L)
            left -= 200L
        }
    }

    private fun loop() {
        while (running) {
            val secret = Crypto.decodeCode(prefs.secret)
            if (secret == null) {
                setStatus("Type the pairing code from your Mac", false)
                pause(3000L)
                continue
            }
            val target = findMac()
            if (target == null) {
                setStatus("Looking for your Mac on this Wi-Fi...", false)
                pause(3000L)
                continue
            }
            val opened = connectOnce(target.first, target.second, secret)
            if (!opened) forceDiscover = true
            if (running) pause(if (badCode) 10000L else 3000L)
        }
    }

    private fun findMac(): Pair<String, Int>? {
        val saved = prefs.host
        if (!forceDiscover && saved.isNotEmpty()) return Pair(saved, PORT)
        setStatus("Looking for your Mac...", false)
        val found = NsdFinder.find(this, 6000L)
        if (found != null) {
            prefs.host = found.first
            forceDiscover = false
            return found
        }
        if (saved.isNotEmpty()) return Pair(saved, PORT)
        return null
    }

    /** Opens one connection and waits until it ends. Returns true if it managed to open. */
    private fun connectOnce(host: String, port: Int, secret: ByteArray): Boolean {
        if (!badCode) setStatus("Connecting to $host...", false)
        val finished = CountDownLatch(1)
        val opened = AtomicBoolean(false)
        val clientNonce = Crypto.randomBytes(16)
        val request = Request.Builder().url("ws://$host:$port/").build()

        val ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.set(true)
                socket = webSocket
                val hello = JSONObject()
                    .put("t", "hello")
                    .put("v", 1)
                    .put("cn", Base64.encodeToString(clientNonce, Base64.NO_WRAP))
                webSocket.send(hello.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val json = JSONObject(text)
                    val type = json.optString("t")
                    if (type == "hello" && json.has("sn")) {
                        val serverNonce = Base64.decode(json.getString("sn"), Base64.NO_WRAP)
                        key = Crypto.sessionKey(secret, clientNonce, serverNonce)
                        val ready = JSONObject()
                            .put("t", "ready")
                            .put("device", Build.MODEL)
                        sendOn(webSocket, ready)
                    } else if (type == "error" && json.optString("reason") == "bad_code") {
                        reportBadCode()
                        webSocket.cancel()
                    }
                } catch (e: Exception) {
                    webSocket.cancel()
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val sessionKey = key ?: return
                val plain = Crypto.open(sessionKey, bytes.toByteArray(), Crypto.MAC_TO_PHONE)
                if (plain == null) {
                    reportBadCode()
                    webSocket.cancel()
                    return
                }
                try {
                    handle(JSONObject(String(plain, Charsets.UTF_8)))
                } catch (e: Exception) {
                    // ignore a message we can't understand
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                finished.countDown()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                finished.countDown()
            }
        })

        while (running && !finished.await(1, TimeUnit.SECONDS)) {
            // keep waiting while the connection lives
        }
        ws.cancel()
        socket = null
        key = null
        if (running && !badCode) setStatus("Disconnected. Reconnecting...", false)
        return opened.get()
    }

    private fun reportBadCode() {
        badCode = true
        setStatus("The pairing code does not match your Mac. Check it (step 1) and try again.", false)
    }

    // ------------------------------------------------------------------ sending

    fun queued(): Long = socket?.queueSize() ?: 0L

    fun send(message: JSONObject): Boolean {
        val ws = socket ?: return false
        return sendOn(ws, message)
    }

    private fun sendOn(ws: WebSocket, message: JSONObject): Boolean {
        val sessionKey = key ?: return false
        val frame = Crypto.seal(sessionKey, message.toString().toByteArray(Charsets.UTF_8), Crypto.PHONE_TO_MAC)
        return ws.send(ByteString.of(*frame))
    }

    private fun sendBattery() {
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        if (level < 0 || scale <= 0) return
        val percent = level * 100 / scale
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        if (percent == lastBattery && !charging) return
        lastBattery = percent
        send(JSONObject().put("t", "battery").put("level", percent).put("charging", charging))
    }

    fun pushInitial() {
        sendBattery()
        val listener = PairlinkNotificationListener.instance
        if (listener != null) {
            for (item in listener.snapshot()) send(item)
        }
    }

    // ------------------------------------------------------------------ messages from the Mac

    private fun handle(json: JSONObject) {
        when (json.optString("t")) {
            "ready_ack" -> {
                val name = json.optString("name", "your Mac")
                prefs.macName = name
                badCode = false
                setStatus("Connected to $name", true)
                pushInitial()
            }
            "notif_dismiss" -> PairlinkNotificationListener.dismiss(json.optString("id"))
            "notif_reply" -> {
                val ok = PairlinkNotificationListener.reply(this, json.optString("id"), json.optString("text"))
                if (!ok) {
                    send(
                        JSONObject().put("t", "notice")
                            .put("text", "That reply could not be sent. The chat may have been cleared on the phone.")
                    )
                }
            }
            "sms_threads_req" -> send(Sms.threads(this))
            "sms_thread_req" -> send(Sms.thread(this, json.optString("id")))
            "sms_send" -> send(Sms.send(this, json.optString("to"), json.optString("body")))
            "clip" -> if (prefs.useMacClipboard) setClipboard(json.optString("text"))
            "link" -> showLink(json.optString("url"))
            "file_begin" -> Files.begin(this, json.optString("id"), json.optString("name"))
            "file_chunk" -> Files.chunk(json.optString("id"), json.optString("data"))
            "file_end" -> {
                val saved = Files.end(this, json.optString("id"))
                if (saved != null) showEvent(3000 + (System.currentTimeMillis() % 1000).toInt(), "File from your Mac", "Saved in Downloads/Pairlink: $saved", null)
            }
        }
    }

    private fun setClipboard(text: String) {
        if (text.isEmpty()) return
        mainHandler.post {
            val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            manager.setPrimaryClip(ClipData.newPlainText("From Mac", text))
        }
    }

    private fun showLink(url: String) {
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return
        val open = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        showEvent(2000, "Link from your Mac", url, open)
    }
}
