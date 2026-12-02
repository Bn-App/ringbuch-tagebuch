package de.ringbuch.drive

import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Google-Anmeldung/-Freigabe für Drive. Jeder Nutzer wählt sein eigenes Google-Konto. */
object DriveAuth {
    private const val SCOPE = "https://www.googleapis.com/auth/drive.file"

    private fun request() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    /** Ohne Oberfläche: liefert ein Token oder [AuthorizationResult.hasResolution] = Freigabe nötig. */
    suspend fun authorize(context: Context): AuthorizationResult = suspendCancellableCoroutine { c ->
        Identity.getAuthorizationClient(context).authorize(request())
            .addOnSuccessListener { c.resume(it) }
            .addOnFailureListener { c.resumeWithException(it) }
    }

    fun resultFromIntent(context: Context, data: android.content.Intent?): AuthorizationResult =
        Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
}
