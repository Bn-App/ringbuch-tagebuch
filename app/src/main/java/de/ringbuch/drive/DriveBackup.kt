package de.ringbuch.drive

import android.content.Context
import de.ringbuch.store.LocalStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant

/** Sicherung in die eigene Drive: genau eine Datei, die bei jeder Sicherung überschrieben wird. */
class DriveBackup(private val context: Context, private val store: LocalStore, private val client: DriveClient = DriveClient()) {
    private val prefs = context.getSharedPreferences("drive", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }
    var needsConnect: Boolean
        get() = prefs.getBoolean("needsConnect", false)
        set(v) { prefs.edit().putBoolean("needsConnect", v).apply() }
    private var fileId: String?
        get() = prefs.getString("fileId", null)
        set(v) { prefs.edit().putString("fileId", v).apply() }
    private var lastMs: Long
        get() = prefs.getLong("lastMs", 0)
        set(v) { prefs.edit().putLong("lastMs", v).apply() }

    fun status(extra: Map<String, Any?> = emptyMap()): String {
        val o = JSONObject().put("enabled", enabled).put("last", lastMs).put("needsConnect", needsConnect)
        extra.forEach { (k, v) -> o.put(k, v) }
        return o.toString()
    }

    /** Token ohne Oberfläche; null = der Nutzer muss neu verbinden. */
    suspend fun silentToken(): String? {
        val r = DriveAuth.authorize(context)
        val t = if (r.hasResolution()) null else r.accessToken
        needsConnect = t == null && enabled
        return t
    }

    suspend fun backup(token: String) = withContext(Dispatchers.IO) {
        val text = BackupFormat.build(Instant.now().toString(), store.allDocs(), store.allAssets())
        val id = client.upload(token, fileId ?: client.find(token), text.toByteArray(Charsets.UTF_8))
        fileId = id; lastMs = System.currentTimeMillis(); needsConnect = false
    }

    /** Ersetzt den lokalen Stand durch die Sicherung. Liefert die Zahl der Dokumente. */
    suspend fun restore(token: String): Int = withContext(Dispatchers.IO) {
        val id = fileId ?: client.find(token) ?: throw IllegalStateException("In deinem Google Drive gibt es noch keine Sicherung.")
        val b = BackupFormat.parse(client.download(token, id))
        store.replaceAll(b.docs, b.assets)
        fileId = id
        b.docs.size
    }

    fun disconnect() { enabled = false; needsConnect = false; fileId = null; lastMs = 0 }
}
