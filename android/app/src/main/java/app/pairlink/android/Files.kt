package app.pairlink.android

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import android.widget.Toast
import org.json.JSONObject
import java.io.OutputStream
import java.util.UUID
import kotlin.concurrent.thread

/** Files going to and from the Mac. Received files land in Downloads/Pairlink. */
object Files {
    private class Incoming(val name: String, val uri: Uri, val out: OutputStream)

    private val incoming = HashMap<String, Incoming>()
    private const val CHUNK = 192 * 1024

    fun toast(context: Context, text: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show()
        }
    }

    private fun safeName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim()
        return if (cleaned.isEmpty()) "file" else cleaned
    }

    // ------------------------------------------------------------------ receiving

    @Synchronized
    fun begin(context: Context, id: String, rawName: String) {
        val name = safeName(rawName)
        val extension = name.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
        val values = ContentValues()
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime)
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Pairlink")
        values.put(MediaStore.MediaColumns.IS_PENDING, 1)
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        val stream = resolver.openOutputStream(uri) ?: return
        incoming[id] = Incoming(name, uri, stream)
    }

    @Synchronized
    fun chunk(id: String, data: String) {
        val file = incoming[id] ?: return
        file.out.write(Base64.decode(data, Base64.NO_WRAP))
    }

    /** Returns the saved file's name, or null if something went wrong. */
    @Synchronized
    fun end(context: Context, id: String): String? {
        val file = incoming.remove(id) ?: return null
        return try {
            file.out.close()
            val values = ContentValues()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            context.contentResolver.update(file.uri, values, null, null)
            file.name
        } catch (e: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------ sending

    /**
     * Sends a file to the Mac. The file is opened right away (while Android still lets us read it
     * after a share), and the copying then continues in the background.
     */
    fun sendUri(context: Context, uri: Uri) {
        val app = context.applicationContext
        val resolver = app.contentResolver
        var name = "file"
        var size = -1L
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0) ?: name
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        } catch (e: Exception) {
            // use defaults
        }
        val stream = try {
            resolver.openInputStream(uri)
        } catch (e: Exception) {
            null
        }
        if (stream == null) {
            toast(app, "Could not open that file.")
            return
        }
        val fileName = name
        val fileSize = size
        thread(name = "pairlink-send") {
            val id = UUID.randomUUID().toString()
            val ok = Link.send(JSONObject().put("t", "file_begin").put("id", id).put("name", fileName).put("size", fileSize))
            if (!ok) {
                stream.close()
                toast(app, "Not connected to your Mac.")
                return@thread
            }
            try {
                val buffer = ByteArray(CHUNK)
                var seq = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count <= 0) break
                    while ((Link.service?.queued() ?: 0L) > 4_000_000L) {
                        if (!Link.connected) {
                            toast(app, "Connection to the Mac was lost.")
                            return@thread
                        }
                        Thread.sleep(50L)
                    }
                    Link.send(
                        JSONObject().put("t", "file_chunk").put("id", id).put("seq", seq)
                            .put("data", Base64.encodeToString(buffer, 0, count, Base64.NO_WRAP))
                    )
                    seq++
                }
                Link.send(JSONObject().put("t", "file_end").put("id", id))
                toast(app, "Sent $fileName to your Mac.")
            } catch (e: Exception) {
                toast(app, "Sending failed: " + (e.message ?: "unknown reason"))
            } finally {
                try {
                    stream.close()
                } catch (e: Exception) {
                    // already closed
                }
            }
        }
    }
}
