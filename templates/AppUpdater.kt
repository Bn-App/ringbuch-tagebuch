package de.ringbuch.update

// Vorlage: Update auf Knopfdruck aus GitHub Releases.
// Abhängigkeiten: okhttp, kotlinx-serialization-json, kotlinx-coroutines-android.
// BuildConfig.UPDATE_REPO = "owner/repo" (siehe docs/SPEC.md, Abschnitt 8).

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import de.ringbuch.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

data class UpdateInfo(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val sha256Url: String?,
    val sizeBytes: Long,
)

sealed interface UpdateResult {
    data object UpToDate : UpdateResult
    data class Available(val info: UpdateInfo) : UpdateResult
    data class Error(val message: String) : UpdateResult
}

class AppUpdater(private val context: Context) {

    private val http = OkHttpClient()
    private val json = Json { ignoreUnknownKeys = true }

    /** Schritt 1–3: neueste Version bei GitHub abfragen. */
    suspend fun check(): UpdateResult = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching UpdateResult.Error("GitHub antwortet mit ${res.code}")
                val root = json.parseToJsonElement(res.body!!.string()).jsonObject
                val tag = root["tag_name"]!!.jsonPrimitive.content
                val version = tag.removePrefix("v")
                if (!isNewer(version, BuildConfig.VERSION_NAME)) return@runCatching UpdateResult.UpToDate

                val assets = root["assets"]!!.jsonArray.map { it.jsonObject }
                val apk = assets.firstOrNull { it["name"]!!.jsonPrimitive.content.endsWith(".apk") }
                    ?: return@runCatching UpdateResult.Error("Release $tag enthält keine APK")
                val apkName = apk["name"]!!.jsonPrimitive.content
                val sha = assets.firstOrNull { it["name"]!!.jsonPrimitive.content == "$apkName.sha256" }

                UpdateResult.Available(
                    UpdateInfo(
                        version = version,
                        notes = root["body"]?.jsonPrimitive?.content.orEmpty(),
                        apkUrl = apk["browser_download_url"]!!.jsonPrimitive.content,
                        sha256Url = sha?.get("browser_download_url")?.jsonPrimitive?.content,
                        sizeBytes = apk["size"]!!.jsonPrimitive.content.toLong(),
                    )
                )
            }
        }.getOrElse { UpdateResult.Error(it.message ?: "Netzwerkfehler") }
    }

    /** Schritt 4: Darf die App Pakete installieren? Falls nicht, Einstellungsseite öffnen. */
    fun ensureInstallPermission(): Boolean {
        if (context.packageManager.canRequestPackageInstalls()) return true
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return false
    }

    /** Schritt 5–7: laden, prüfen, an PackageInstaller übergeben. */
    suspend fun downloadAndInstall(info: UpdateInfo, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val apk = File(dir, "update.apk")

        http.newCall(Request.Builder().url(info.apkUrl).build()).execute().use { res ->
            check(res.isSuccessful) { "Download fehlgeschlagen (${res.code})" }
            val body = res.body!!
            val total = body.contentLength().takeIf { it > 0 } ?: info.sizeBytes
            body.byteStream().use { input ->
                apk.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        onProgress(((done * 100) / total).toInt().coerceIn(0, 100))
                    }
                }
            }
        }

        info.sha256Url?.let { url ->
            val expected = http.newCall(Request.Builder().url(url).build()).execute()
                .use { it.body!!.string().trim().substringBefore(' ').lowercase() }
            check(sha256(apk) == expected) { "Prüfsumme stimmt nicht" }
        }
        check(sameSigner(apk)) { "Update ist mit einem anderen Schlüssel signiert" }

        install(apk)
    }

    private fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("ringbuch.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallResultReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
            session.commit(pending.intentSender)
        }
    }

    private fun sameSigner(apk: File): Boolean {
        val pm = context.packageManager
        val flag = PackageManager.GET_SIGNING_CERTIFICATES
        val archive = pm.getPackageArchiveInfo(apk.path, flag) ?: return false
        if (archive.packageName != context.packageName) return false
        val installed = pm.getPackageInfo(context.packageName, flag)
        val a = archive.signingInfo?.apkContentsSigners?.map { it.toByteArray().contentHashCode() }?.toSet()
        val b = installed.signingInfo?.apkContentsSigners?.map { it.toByteArray().contentHashCode() }?.toSet()
        return a != null && a == b
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** "1.10.0" ist neuer als "1.9.3". */
        fun isNewer(remote: String, local: String): Boolean {
            val r = remote.split(".").map { it.toIntOrNull() ?: 0 }
            val l = local.split(".").map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(r.size, l.size)) {
                val d = r.getOrElse(i) { 0 } - l.getOrElse(i) { 0 }
                if (d != 0) return d > 0
            }
            return false
        }
    }
}

/** Schritt 8: Ergebnis der Installation. Im Manifest: <receiver android:name=".update.InstallResultReceiver" android:exported="false" /> */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // App wird ersetzt und neu gestartet
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Installation fehlgeschlagen"
                UpdateEvents.emitError(msg) // z. B. SharedFlow, den MainActivity an die WebView weiterreicht
            }
        }
    }
}
