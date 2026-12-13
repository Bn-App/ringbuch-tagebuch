package de.ringbuch

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.WindowCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import de.ringbuch.bridge.NativeBridge
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import de.ringbuch.fold.FoldJson
import de.ringbuch.lock.BiometricLock
import de.ringbuch.lock.LockPolicy
import de.ringbuch.notify.MoodReminder
import de.ringbuch.drive.DriveAuth
import de.ringbuch.drive.DriveBackup
import de.ringbuch.drive.DriveBackupWorker
import androidx.health.connect.client.PermissionController
import org.json.JSONObject
import de.ringbuch.store.LocalStore
import de.ringbuch.update.AppUpdater
import de.ringbuch.update.UpdateEvents
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var bridge: NativeBridge
    private lateinit var store: LocalStore
    private lateinit var shimJs: String
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var insetsJs: String? = null

    // Sperre (docs/SPEC.md 4): Abdeckung, Zeit im Hintergrund, Sichtschutz
    private lateinit var cover: View
    private lateinit var biometric: BiometricLock
    private val prefs by lazy { getSharedPreferences("ringbuch", MODE_PRIVATE) }
    private var lockEnabled = false
    private var secureEnabled = false // Screenshots und Vorschau in „Letzte Apps“ sperren
    private var stoppedAt = 0L // 0 = war nicht im Hintergrund
    private var foldJs: String? = null // zuletzt gemeldete Faltkante (wird nach dem Laden der Seite erneut gesendet)
    private var skipLockOnce = false // z. B. nach der Fotoauswahl

    // Erinnerung: Benachrichtigungs-Berechtigung und „Tag öffnen“ aus der Benachrichtigung
    private var pendingPermission: ((Boolean) -> Unit)? = null
    private var pendingOpenDay: String? = null
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            pendingPermission?.invoke(granted)
            pendingPermission = null
        }

    private var pendingPhotos: (() -> Unit)? = null
    private val photoPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
            val cb = pendingPhotos; pendingPhotos = null
            cb?.invoke()
        }

    private var pendingHealth: (() -> Unit)? = null
    private val healthPermission =
        registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { _ ->
            val cb = pendingHealth; pendingHealth = null
            cb?.invoke()
        }

    private var pendingDrive: ((String?) -> Unit)? = null
    private val driveConsent =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
            val cb = pendingDrive; pendingDrive = null
            val token = runCatching { DriveAuth.resultFromIntent(this, res.data).accessToken }.getOrNull()
            cb?.invoke(token)
        }
    private var pendingPhoto: Uri? = null
    private val takePicture =
        registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val uri = pendingPhoto; pendingPhoto = null
            fileCallback?.onReceiveValue(if (ok && uri != null) arrayOf(uri) else null)
            fileCallback = null
        }
    private val pickMedia =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            fileCallback?.onReceiveValue(uri?.let { arrayOf(it) })
            fileCallback = null
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        store = LocalStore(filesDir)
        lockEnabled = prefs.getBoolean(PREF_LOCK, false)
        secureEnabled = prefs.getBoolean(PREF_SECURE, false)
        if (savedInstanceState == null) pendingOpenDay = intent?.getStringExtra(EXTRA_OPEN_DAY)
        applySecure()
        if (DriveBackup(applicationContext, store).enabled) DriveBackupWorker.schedule(applicationContext, true)
        biometric = BiometricLock(this)
        shimJs = assets.open("shim.js").bufferedReader(Charsets.UTF_8).use { it.readText() }

        val root = FrameLayout(this)
        webView = WebView(this).apply {
            setBackgroundColor(getColor(R.color.ringbuch_bg))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
        }
        root.addView(webView, FrameLayout.LayoutParams(-1, -1))
        cover = View(this).apply {
            setBackgroundColor(getColor(R.color.ringbuch_bg))
            visibility = View.GONE
            isClickable = true
        }
        root.addView(cover, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        bridge = NativeBridge(webView, store, AppUpdater(applicationContext), DriveBackup(applicationContext, store), applicationContext, object : NativeBridge.Host {
            override fun driveAuthorize(onResult: (String?) -> Unit) {
                lifecycleScope.launch {
                    try {
                        val r = DriveAuth.authorize(this@MainActivity)
                        if (!r.hasResolution()) { onResult(r.accessToken); return@launch }
                        skipLockOnce = true
                        pendingDrive = onResult
                        driveConsent.launch(androidx.activity.result.IntentSenderRequest.Builder(r.pendingIntent!!.intentSender).build())
                    } catch (e: Exception) { onResult(null) }
                }
            }
            override fun requestHealth(permissions: Set<String>, onResult: () -> Unit) {
                runOnUiThread {
                    pendingHealth?.invoke()
                    pendingHealth = onResult
                    skipLockOnce = true // der Dialog verlässt die App kurz
                    try { healthPermission.launch(permissions) } catch (e: Exception) { pendingHealth = null; onResult() }
                }
            }
            override fun requestPhotos(onResult: () -> Unit) {
                runOnUiThread {
                    pendingPhotos?.invoke()
                    pendingPhotos = onResult
                    skipLockOnce = true
                    val perms = when {
                        android.os.Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED, Manifest.permission.ACCESS_MEDIA_LOCATION)
                        android.os.Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.ACCESS_MEDIA_LOCATION)
                        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
                    }
                    try { photoPermission.launch(perms) } catch (e: Exception) { pendingPhotos = null; onResult() }
                }
            }
            override fun photoAccess(): String {
                fun has(p: String) = androidx.core.content.ContextCompat.checkSelfPermission(this@MainActivity, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
                return when {
                    android.os.Build.VERSION.SDK_INT >= 33 && has(Manifest.permission.READ_MEDIA_IMAGES) -> "full"
                    android.os.Build.VERSION.SDK_INT < 33 && has(Manifest.permission.READ_EXTERNAL_STORAGE) -> "full"
                    android.os.Build.VERSION.SDK_INT >= 34 && has(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> "partial"
                    else -> "none"
                }
            }
            override fun unlock(onResult: (String) -> Unit) { runOnUiThread { biometric.prompt(onResult) } }
            override fun setReminder(enabled: Boolean, hour: Int, minute: Int, ask: Boolean, onResult: (Boolean) -> Unit) {
                runOnUiThread {
                    MoodReminder.configure(applicationContext, enabled, hour, minute)
                    if (!enabled || MoodReminder.hasPermission(this@MainActivity)) { onResult(true); return@runOnUiThread }
                    if (!ask && MoodReminder.wasAsked(this@MainActivity)) { onResult(false); return@runOnUiThread }
                    MoodReminder.markAsked(this@MainActivity)
                    pendingPermission = onResult
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            override fun setLock(enabled: Boolean, secure: Boolean) {
                runOnUiThread {
                    lockEnabled = enabled
                    secureEnabled = secure
                    prefs.edit().putBoolean(PREF_LOCK, enabled).putBoolean(PREF_SECURE, secure).apply()
                    applySecure()
                }
            }
        })
        webView.addJavascriptInterface(bridge, "RingbuchNative")

        val assetLoader = WebViewAssetLoader.Builder()
            .setDomain(DOMAIN)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            // ringbuch.html zeigt Sticker-Bilder unter /_blob/<id> an.
            .addPathHandler("/_blob/") { path -> blobResponse(path) }
            // Fotos des Tages aus der Galerie: /_photo/<id>/t (Vorschau) und /_photo/<id>/f (groß)
            .addPathHandler("/_photo/") { path -> bridge.photoBytes(path)?.let { WebResourceResponse("image/jpeg", null, java.io.ByteArrayInputStream(it)) } }
            .build()

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, shimJs, setOf(ORIGIN))
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.scheme == "https" && uri.host == DOMAIN) return false
                if (uri.scheme == "http" || uri.scheme == "https") {
                    try { startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: Exception) {}
                }
                return true // nie in der WebView öffnen
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    view.evaluateJavascript(shimJs, null) // Notbehelf für sehr alte WebViews
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                insetsJs?.let { view.evaluateJavascript(it, null) }
                pendingOpenDay?.let { openDay(it); pendingOpenDay = null }
                foldJs?.let { view.evaluateJavascript(it, null) }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ): Boolean {
                skipLockOnce = true // Fotoauswahl verlässt die App kurz, nicht sperren
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                if (params.isCaptureEnabled) { // Seite will ein Foto aufnehmen (Sticker)
                    try {
                        val dir = java.io.File(cacheDir, "camera").apply { mkdirs() }
                        dir.listFiles()?.forEach { it.delete() } // alte Aufnahmen weg
                        val file = java.io.File(dir, "foto-${System.currentTimeMillis()}.jpg")
                        val uri = androidx.core.content.FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
                        pendingPhoto = uri
                        takePicture.launch(uri)
                        return true
                    } catch (e: Exception) {
                        pendingPhoto = null // keine Kamera-App: Galerie anbieten
                    }
                }
                pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                return true
            }
        }

        applyInsets(root)

        // Faltkante des Fold: bei jeder Änderung an die Seite melden (docs/SPEC.md 7)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WindowInfoTracker.getOrCreate(this@MainActivity).windowLayoutInfo(this@MainActivity).collect { info ->
                    val fold = info.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()
                    val json = if (fold == null) FoldJson.NONE else fold.bounds.let { b ->
                        FoldJson.of(
                            flat = fold.state == FoldingFeature.State.FLAT,
                            vertical = fold.orientation == FoldingFeature.Orientation.VERTICAL,
                            left = b.left, top = b.top, width = b.width(), height = b.height(),
                            density = resources.displayMetrics.density,
                        )
                    }
                    foldJs = "window.Ringbuch&&window.Ringbuch.onFold&&window.Ringbuch.onFold($json)"
                    webView.evaluateJavascript(foldJs!!, null)
                }
            }
        }

        // Installer-Fehler (kommen aus dem Receiver) an die Seite weitergeben.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                UpdateEvents.errors.collect { msg ->
                    bridge.pushUpdateError(msg)
                    UpdateEvents.consumed()
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(
                    "(function(){try{return !!(window.Ringbuch&&window.Ringbuch.onBack&&window.Ringbuch.onBack())}catch(e){return false}})()",
                ) { handled -> if (handled != "true") finish() }
            }
        })

        if (savedInstanceState == null) webView.loadUrl(START_URL) else webView.restoreState(savedInstanceState)
    }

    /** Systemleisten als CSS-Variablen (`--safe-top` usw., in CSS-Pixeln); Tastatur verkleinert die WebView. */
    private fun applyInsets(root: FrameLayout) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val d = resources.displayMetrics.density
            fun css(px: Int) = (px / d * 100).roundToInt() / 100.0
            val bottom = if (ime > 0) 0 else bars.bottom
            insetsJs = "(function(s){s.setProperty('--safe-top','${css(bars.top)}px');" +
                "s.setProperty('--safe-bottom','${css(bottom)}px');" +
                "s.setProperty('--safe-left','${css(bars.left)}px');" +
                "s.setProperty('--safe-right','${css(bars.right)}px');})(document.documentElement.style)"
            val lp = webView.layoutParams as FrameLayout.LayoutParams
            if (lp.bottomMargin != ime) { lp.bottomMargin = ime; webView.layoutParams = lp }
            webView.evaluateJavascript(insetsJs!!, null)
            insets
        }
    }

    private fun blobResponse(id: String): WebResourceResponse? {
        val file: File = store.assetFile(id) ?: return null
        val mime = when (file.extension) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> "application/octet-stream"
        }
        return WebResourceResponse(mime, null, file.inputStream())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_OPEN_DAY)?.let { openDay(it) }
    }

    /** Aus der Erinnerung: Seite für diesen Tag öffnen (die Seite fragt bei aktiver PIN selbst danach). */
    private fun openDay(day: String) {
        webView.evaluateJavascript("window.Ringbuch&&window.Ringbuch.openDay&&window.Ringbuch.openDay(${JSONObject.quote(day)})", null)
    }

    /** Nur wenn in den Einstellungen Screenshots nicht erlaubt sind: kein Inhalt in „Letzte Apps“ und keine Screenshots. */
    private fun applySecure() {
        if (secureEnabled) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onStart() {
        super.onStart()
        val away = if (stoppedAt == 0L) null else SystemClock.elapsedRealtime() - stoppedAt
        val skip = skipLockOnce
        skipLockOnce = false
        stoppedAt = 0L
        if (!skip && LockPolicy.shouldLock(lockEnabled, away)) {
            cover.visibility = View.VISIBLE
            webView.evaluateJavascript("window.Ringbuch&&window.Ringbuch.lock&&window.Ringbuch.lock()") {
                cover.postDelayed({ cover.visibility = View.GONE }, 150)
            }
        }
    }

    override fun onStop() {
        stoppedAt = SystemClock.elapsedRealtime()
        super.onStop()
    }

    /** Immer Vollbild: Status- und Navigationsleiste erst nach Wischen vom Rand (kurz eingeblendet). */
    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        webView.onResume()
        webView.evaluateJavascript("window.Ringbuch&&window.Ringbuch.onResume&&window.Ringbuch.onResume()", null)
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        bridge.shutdown()
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val PREF_LOCK = "lock_enabled"
        private const val PREF_SECURE = "secure_enabled"
        const val EXTRA_OPEN_DAY = "open_day"
        private const val DOMAIN = "appassets.androidplatform.net"
        private const val ORIGIN = "https://$DOMAIN"
        private const val START_URL = "$ORIGIN/assets/web/ringbuch.html"
    }
}
