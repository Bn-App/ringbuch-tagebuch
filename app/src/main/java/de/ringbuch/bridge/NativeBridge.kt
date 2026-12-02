package de.ringbuch.bridge

import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import de.ringbuch.BuildConfig
import de.ringbuch.store.LocalStore
import de.ringbuch.update.AppUpdater
import de.ringbuch.update.UpdateInfo
import de.ringbuch.update.UpdateResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * `window.RingbuchNative`: asynchrone Aufrufe über Promise-IDs (docs/SPEC.md 3.3).
 * JS: `RingbuchNative.call(id, method, jsonArgs)`; Antwort per `window.__nativeResolve(id, ok, jsonText)`.
 */
class NativeBridge(
    private val webView: WebView,
    private val store: LocalStore,
    private val updater: AppUpdater,
    private val host: Host,
) {
    /** Funktionen, die nur die Activity kann (Fingerabdruck, Fenster-Flags). */
    interface Host {
        fun unlock(onResult: (String) -> Unit)
        fun setLock(enabled: Boolean)
        /** Erinnerung planen; [onResult] = Benachrichtigungen erlaubt? */
        fun setReminder(enabled: Boolean, hour: Int, minute: Int, ask: Boolean, onResult: (Boolean) -> Unit)
    }

    // Ein einzelner Thread hält die Schreibreihenfolge ein.
    private val io = Executors.newSingleThreadExecutor()
    // Netzwerk (Update) läuft getrennt, damit es Speicherzugriffe nicht blockiert.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var pendingUpdate: UpdateInfo? = null

    @JavascriptInterface
    fun call(id: String, method: String, argsJson: String) {
        if (method == "checkForUpdate" || method == "installUpdate") {
            scope.launch {
                try {
                    resolve(id, true, if (method == "checkForUpdate") checkForUpdate() else installUpdate())
                } catch (e: Exception) {
                    resolve(id, false, JSONObject.quote(e.message ?: e.javaClass.simpleName))
                }
            }
            return
        }
        if (method == "ytTitle") { // Titel für YouTube-Karten (Netzwerk, getrennt von den Speicherzugriffen)
            scope.launch {
                val title = runCatching { YoutubeTitle.fetch(JSONObject(argsJson).getString("url")) }.getOrNull()
                resolve(id, true, JSONObject.quote(title ?: ""))
            }
            return
        }
        if (method == "setReminder") {
            try {
                val a = JSONObject(argsJson)
                host.setReminder(a.optBoolean("enabled", false), a.optInt("hour", 20), a.optInt("minute", 0), a.optBoolean("ask", false)) { granted ->
                    resolve(id, true, JSONObject().put("granted", granted).toString())
                }
            } catch (e: Exception) {
                resolve(id, false, JSONObject.quote(e.message ?: e.javaClass.simpleName))
            }
            return
        }
        if (method == "unlock") { // Fingerabdruck: Ergebnis kommt asynchron vom Hauptthread
            host.unlock { result -> resolve(id, true, JSONObject.quote(result)) }
            return
        }
        io.execute {
            try {
                resolve(id, true, dispatch(method, JSONObject(argsJson)))
            } catch (e: Exception) {
                resolve(id, false, JSONObject.quote(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    /** Ergebnis als JSON-Text. */
    private fun dispatch(method: String, a: JSONObject): String = when (method) {
        "getAppInfo" -> JSONObject()
            .put("versionName", BuildConfig.VERSION_NAME)
            .put("versionCode", BuildConfig.VERSION_CODE)
            .toString()
        "db.get" -> store.readDoc(a.getString("path")) ?: "null"
        "db.set" -> { store.writeDoc(a.getString("path"), a.getString("json")); "true" }
        "db.delete" -> { store.deleteDoc(a.getString("path")); "true" }
        "db.list" -> {
            val out = org.json.JSONArray()
            store.listCollection(a.getString("path")).forEach { (docId, json) ->
                out.put(JSONObject().put("id", docId).put("json", json))
            }
            out.toString()
        }
        "assets.put" -> {
            val bytes = Base64.decode(a.getString("base64"), Base64.DEFAULT)
            JSONObject().put("id", store.putAsset(bytes, a.optString("ext", "png"))).toString()
        }
        "setLock" -> { host.setLock(a.optBoolean("enabled", false)); "true" }
        "assets.delete" -> { store.deleteAsset(a.getString("id")); "true" }
        else -> throw IllegalArgumentException("Unbekannte Methode: $method")
    }

    private suspend fun checkForUpdate(): String = when (val r = updater.check()) {
        is UpdateResult.UpToDate -> JSONObject().put("status", "uptodate").toString()
        is UpdateResult.Error -> JSONObject().put("status", "error").put("message", r.message).toString()
        is UpdateResult.Available -> {
            pendingUpdate = r.info
            JSONObject().put("status", "available").put("version", r.info.version)
                .put("installed", BuildConfig.VERSION_NAME).put("notes", r.info.notes)
                .put("sizeBytes", r.info.sizeBytes).toString()
        }
    }

    private suspend fun installUpdate(): String {
        val info = pendingUpdate ?: return JSONObject().put("status", "error").put("message", "Bitte zuerst nach Updates suchen").toString()
        if (!updater.ensureInstallPermission()) return JSONObject().put("status", "needs_permission").toString()
        return try {
            updater.downloadAndInstall(info) { pct -> evalJs("window.Ringbuch&&window.Ringbuch.onUpdateProgress&&window.Ringbuch.onUpdateProgress($pct)") }
            JSONObject().put("status", "started").toString()
        } catch (e: Exception) {
            JSONObject().put("status", "error").put("message", e.message ?: "Update fehlgeschlagen").toString()
        }
    }

    /** Fehler vom Installer an die Seite weiterreichen. */
    fun pushUpdateError(message: String) =
        evalJs("window.Ringbuch&&window.Ringbuch.onUpdateError&&window.Ringbuch.onUpdateError(${JSONObject.quote(message)})")

    private fun evalJs(js: String) { webView.post { webView.evaluateJavascript(js, null) } }

    private fun resolve(id: String, ok: Boolean, resultJson: String) {
        val js = "window.__nativeResolve(${JSONObject.quote(id)}, $ok, ${JSONObject.quote(resultJson)})"
        webView.post { webView.evaluateJavascript(js, null) }
    }

    fun shutdown() { io.shutdown(); scope.cancel() }
}
