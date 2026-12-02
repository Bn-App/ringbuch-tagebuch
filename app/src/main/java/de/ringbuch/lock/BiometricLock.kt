package de.ringbuch.lock

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/** Fingerabdruck-Abfrage. Ergebnis: "ok", "cancel" oder "unavailable". Nur auf dem Hauptthread aufrufen. */
class BiometricLock(private val activity: FragmentActivity) {

    fun prompt(onResult: (String) -> Unit) {
        if (BiometricManager.from(activity).canAuthenticate(AUTH) != BiometricManager.BIOMETRIC_SUCCESS) {
            onResult("unavailable")
            return
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult("ok")

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onResult(
                        when (errorCode) {
                            BiometricPrompt.ERROR_HW_NOT_PRESENT,
                            BiometricPrompt.ERROR_HW_UNAVAILABLE,
                            BiometricPrompt.ERROR_NO_BIOMETRICS -> "unavailable"
                            else -> "cancel" // Knopf „PIN verwenden“, Abbruch, Sperre nach Fehlversuchen
                        },
                    )
                }
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Ringbuch entsperren")
                .setNegativeButtonText("PIN verwenden")
                .setAllowedAuthenticators(AUTH)
                .build(),
        )
    }

    private companion object {
        const val AUTH = BIOMETRIC_STRONG or BIOMETRIC_WEAK
    }
}
