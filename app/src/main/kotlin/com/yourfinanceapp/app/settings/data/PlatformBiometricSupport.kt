package com.yourfinanceapp.app.settings.data

import android.content.Context
import androidx.biometric.BiometricManager
import com.yourfinanceapp.app.settings.domain.BiometricSupport

/** Strong biometrics, as the system prompt of ADR-0011 accepts them. */
class PlatformBiometricSupport(private val context: Context) : BiometricSupport {
    override fun available(): Boolean =
        BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
}
