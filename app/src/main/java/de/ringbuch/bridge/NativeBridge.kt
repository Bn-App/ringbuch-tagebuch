package de.ringbuch.bridge

import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import de.ringbuch.BuildConfig
import de.ringbuch.store.LocalStore
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * `window.RingbuchNative`: asynchrone Aufrufe über Promise-IDs (docs/SPEC.md 3.3).
 * JS: `RingbuchNative.call(id, method, jsonArgs)`; Antwort per `window.__nativeResolve(id, ok, jsonText)`.
 */
class NativeBridge(
    private val webView: WebView,
    private val store: LocalStore,
) {
    // Ein einzelner Thread hält die Schreibreihenfolge ein.
    private val io = Executors.newSingleThreadExecutor()

    @JavascriptInterface
    fun call(id: String, method: String, argsJson: String) {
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
        "assets.delete" -> { store.deleteAsset(a.getString("id")); "true" }
        else -> throw IllegalArgumentException("Unbekannte Methode: $method")
    }

    private fun resolve(id: String, ok: Boolean, resultJson: String) {
        val js = "window.__nativeResolve(${JSONObject.quote(id)}, $ok, ${JSONObject.quote(resultJson)})"
        webView.post { webView.evaluateJavascript(js, null) }
    }

    fun shutdown() = io.shutdown()
}
