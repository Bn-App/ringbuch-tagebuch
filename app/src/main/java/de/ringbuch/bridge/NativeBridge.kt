package de.ringbuch.bridge

import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import de.ringbuch.BuildConfig
import de.ringbuch.drive.DriveAuth
import de.ringbuch.drive.DriveBackup
import de.ringbuch.drive.DriveBackupWorker
import de.ringbuch.health.StepsReader
import de.ringbuch.photos.DayPhotos
import de.ringbuch.usage.ScreenTime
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
    private val drive: DriveBackup,
    private val appContext: android.content.Context,
    private val host: Host,
) {
    /** Funktionen, die nur die Activity kann (Fingerabdruck, Fenster-Flags). */
    interface Host {
        fun unlock(onResult: (String) -> Unit)
        fun setLock(enabled: Boolean, secure: Boolean)
        /** Erinnerung planen; [onResult] = Benachrichtigungen erlaubt? */
        /** Google-Freigabe für Drive (zeigt bei Bedarf die Kontoauswahl); null = abgebrochen/fehlgeschlagen. */
        fun driveAuthorize(onResult: (String?) -> Unit)
        fun setReminder(enabled: Boolean, hour: Int, minute: Int, ask: Boolean, onResult: (Boolean) -> Unit)
        /** Health-Connect-Berechtigungen erfragen; [onResult] nach dem Dialog. */
        fun requestHealth(permissions: Set<String>, onResult: () -> Unit)
        /** Galerie-Berechtigungen erfragen; [onResult] nach dem Dialog. */
        fun requestPhotos(onResult: () -> Unit)
        /** "full" | "partial" | "none" */
        fun photoAccess(): String
    }

    private val steps = StepsReader(appContext)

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
        if (method.startsWith("drive")) { driveCall(id, method); return }
        if (method.startsWith("steps")) { stepsCall(id, method, argsJson); return }
        if (method.startsWith("photos")) { photosCall(id, method, argsJson); return }
        if (method.startsWith("screen")) { screenCall(id, method, argsJson); return }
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
        "setLock" -> { host.setLock(a.optBoolean("enabled", false), a.optBoolean("secure", false)); "true" }
        "assets.delete" -> { store.deleteAsset(a.getString("id")); "true" }
        else -> throw IllegalArgumentException("Unbekannte Methode: $method")
    }

    private fun driveCall(id: String, method: String) {
        fun fail(e: Exception) = resolve(id, true, drive.status(mapOf("error" to (e.message ?: e.javaClass.simpleName))))
        when (method) {
            "driveStatus" -> resolve(id, true, drive.status())
            "driveDisconnect" -> { drive.disconnect(); DriveBackupWorker.schedule(appContext, false); resolve(id, true, drive.status()) }
            "driveConnect" -> host.driveAuthorize { token ->
                if (token == null) { resolve(id, true, drive.status(mapOf("error" to "Anmeldung abgebrochen"))); return@driveAuthorize }
                scope.launch {
                    try { drive.enabled = true; drive.backup(token); DriveBackupWorker.schedule(appContext, true); resolve(id, true, drive.status()) }
                    catch (e: Exception) { fail(e) }
                }
            }
            "driveBackupNow", "driveRestore" -> scope.launch {
                try {
                    val token = drive.silentToken()
                    if (token == null) { resolve(id, true, drive.status()); return@launch }
                    if (method == "driveBackupNow") { drive.backup(token); resolve(id, true, drive.status()) }
                    else resolve(id, true, drive.status(mapOf("restored" to drive.restore(token))))
                } catch (e: Exception) { fail(e) }
            }
            else -> resolve(id, false, JSONObject.quote("Unbekannte Methode: $method"))
        }
    }

    /** Schritte aus Health Connect: stepsStatus, stepsConnect (Berechtigung erfragen), stepsDaily {from, to}. */
    private fun stepsCall(id: String, method: String, argsJson: String) {
        scope.launch {
            try {
                when (method) {
                    "stepsStatus" -> resolve(id, true, steps.status().toString())
                    "stepsConnect" -> {
                        val st = steps.status()
                        if (!st.getBoolean("available")) {
                            if (st.getBoolean("needsUpdate")) openHealthConnectStore()
                            resolve(id, true, st.toString()); return@launch
                        }
                        host.requestHealth(steps.permissions()) {
                            scope.launch { resolve(id, true, runCatching { steps.status() }.getOrElse { st }.toString()) }
                        }
                    }
                    "stepsDaily" -> {
                        val a = JSONObject(argsJson)
                        resolve(id, true, steps.daily(java.time.LocalDate.parse(a.getString("from")), java.time.LocalDate.parse(a.getString("to"))).toString())
                    }
                    else -> resolve(id, false, JSONObject.quote("Unbekannte Methode: $method"))
                }
            } catch (e: Exception) {
                resolve(id, false, JSONObject.quote(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private val photos = DayPhotos(appContext)

    /** Fotos des Tages: photosStatus, photosConnect, photosCounts {from,to}, photosDay {day}, photosPlaces {day}. */
    private fun photosCall(id: String, method: String, argsJson: String) {
        fun status() = JSONObject().put("access", host.photoAccess()).toString()
        scope.launch {
            try {
                val a = JSONObject(argsJson)
                fun date(k: String) = java.time.LocalDate.parse(a.getString(k))
                when (method) {
                    "photosStatus" -> resolve(id, true, status())
                    "photosConnect" -> host.requestPhotos { resolve(id, true, status()) }
                    "photosCounts" -> resolve(id, true, if (host.photoAccess() == "none") "{}" else photos.counts(date("from"), date("to")).toString())
                    "photosDay" -> resolve(id, true, if (host.photoAccess() == "none") "[]" else photos.list(date("day")).toString())
                    "photosPlaces" -> resolve(id, true, if (host.photoAccess() == "none") "[]" else photos.places(date("day")).toString())
                    else -> resolve(id, false, JSONObject.quote("Unbekannte Methode: $method"))
                }
            } catch (e: Exception) {
                resolve(id, false, JSONObject.quote(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private val screen = ScreenTime(appContext)

    /** Bildschirmzeit: screenStatus, screenOpenSettings, screenDaily {from,to}. */
    private fun screenCall(id: String, method: String, argsJson: String) {
        scope.launch {
            try {
                val a = JSONObject(argsJson)
                when (method) {
                    "screenStatus" -> resolve(id, true, JSONObject().put("granted", screen.granted()).toString())
                    "screenOpenSettings" -> { screen.openSettings(); resolve(id, true, "true") }
                    "screenDaily" -> resolve(id, true, screen.daily(java.time.LocalDate.parse(a.getString("from")), java.time.LocalDate.parse(a.getString("to"))).toString())
                    else -> resolve(id, false, JSONObject.quote("Unbekannte Methode: $method"))
                }
            } catch (e: Exception) {
                resolve(id, false, JSONObject.quote(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    /** Bild für /_photo/<id>/t (Vorschau) oder /_photo/<id>/f (groß); null ohne Berechtigung. */
    fun photoBytes(path: String): ByteArray? {
        if (host.photoAccess() == "none") return null
        val parts = path.trim('/').split('/')
        val pid = parts.getOrNull(0)?.toLongOrNull() ?: return null
        return if (parts.getOrNull(1) == "f") photos.full(pid) else photos.thumb(pid)
    }

    /** Health Connect muss erst aktualisiert werden: Play Store öffnen. */
    private fun openHealthConnectStore() {
        val uri = android.net.Uri.parse("market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding")
        runCatching {
            appContext.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri).setPackage("com.android.vending").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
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
