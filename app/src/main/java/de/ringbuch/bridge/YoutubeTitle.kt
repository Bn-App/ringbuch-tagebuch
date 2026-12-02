package de.ringbuch.bridge

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI

/** Holt den Titel eines YouTube-Videos über oEmbed (ohne Anmeldung). Nur YouTube-Adressen werden abgefragt. */
object YoutubeTitle {
    private val http = OkHttpClient()

    fun isAllowed(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (uri.scheme != "https" && uri.scheme != "http") return false
        val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return false
        return host == "youtube.com" || host == "youtu.be"
    }

    /** Titel oder `null` (kein Netz, privates Video, keine YouTube-Adresse). */
    fun fetch(url: String): String? {
        if (!isAllowed(url)) return null
        return runCatching {
            val oembed = "https://www.youtube.com/oembed".toHttpUrl().newBuilder()
                .addQueryParameter("url", url).addQueryParameter("format", "json").build()
            http.newCall(Request.Builder().url(oembed).build()).execute().use { res ->
                if (!res.isSuccessful) null else JSONObject(res.body!!.string()).optString("title").ifBlank { null }
            }
        }.getOrNull()
    }
}
