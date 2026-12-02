package de.ringbuch.drive

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class DriveHttpException(val code: Int, message: String) : IOException(message)

/** Drive REST v3 mit Scope drive.file: die App sieht nur ihre eigene Sicherungsdatei. */
class DriveClient(
    private val http: OkHttpClient = OkHttpClient.Builder().callTimeout(120, TimeUnit.SECONDS).build(),
) {
    private val json = "application/json; charset=utf-8".toMediaType()

    /** id der Sicherungsdatei dieser App, falls vorhanden (neueste zuerst). */
    fun find(token: String): String? {
        val url = "https://www.googleapis.com/drive/v3/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", "name = '$FILE_NAME' and trashed = false")
            .addQueryParameter("fields", "files(id)").addQueryParameter("orderBy", "modifiedTime desc")
            .addQueryParameter("pageSize", "1").build()
        val files = JSONObject(execute(Request.Builder().url(url).get(), token)).optJSONArray("files")
        return if (files != null && files.length() > 0) files.getJSONObject(0).getString("id") else null
    }

    /** Überschreibt die vorhandene Datei ([fileId]) oder legt sie neu an. Liefert die Datei-id. */
    fun upload(token: String, fileId: String?, bytes: ByteArray): String {
        if (fileId != null) {
            try {
                val req = Request.Builder().url("https://www.googleapis.com/upload/drive/v3/files/$fileId?uploadType=media&fields=id")
                    .patch(bytes.toRequestBody(json))
                return JSONObject(execute(req, token)).getString("id")
            } catch (e: DriveHttpException) {
                if (e.code != 404) throw e // Datei wurde in Drive gelöscht: neu anlegen
            }
        }
        val meta = JSONObject().put("name", FILE_NAME).put("mimeType", "application/json").toString().toRequestBody(json)
        val body = MultipartBody.Builder().setType("multipart/related".toMediaType())
            .addPart(meta).addPart(bytes.toRequestBody(json)).build()
        val req = Request.Builder().url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id").post(body)
        return JSONObject(execute(req, token)).getString("id")
    }

    fun download(token: String, fileId: String): String =
        execute(Request.Builder().url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media").get(), token)

    private fun execute(builder: Request.Builder, token: String): String {
        http.newCall(builder.header("Authorization", "Bearer $token").build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw DriveHttpException(r.code, "Google Drive: HTTP ${r.code}")
            return text
        }
    }

    companion object { const val FILE_NAME = "ringbuch-backup.json" }
}
