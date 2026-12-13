package de.ringbuch.health

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/** Von Health Connect aufgerufen („Warum braucht die App das?“): öffnet die Datenschutzerklärung. */
class HealthRationaleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_URL))) }
        finish()
    }

    companion object {
        const val PRIVACY_URL = "https://bn-app.github.io/ringbuch-tagebuch/datenschutz.html#schritte"
    }
}
