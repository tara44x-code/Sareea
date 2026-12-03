package com.sdm.plus.extra

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.widget.Toast
import com.sdm.plus.App
import com.sdm.plus.R

/** Fingerprint / face / screen-lock check (Android's own prompt; nothing is stored by SDM+). */
object AppLock {
    /** After unlocking, stay open this long when you leave and come back (e.g. to pick a file). */
    private const val GRACE_MS = 30_000L

    private var unlockedUntil = 0L

    /** The phone has a screen lock (PIN, pattern, password or fingerprint). */
    fun deviceSecure(ctx: Context): Boolean =
        ctx.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    fun markLeft() {
        if (unlockedUntil > 0) unlockedUntil = SystemClock.elapsedRealtime() + GRACE_MS
    }

    fun appNeedsUnlock(ctx: Context): Boolean =
        App.instance.settings.lockApp && deviceSecure(ctx) && SystemClock.elapsedRealtime() > unlockedUntil

    fun authenticate(ctx: Context, title: String, onOk: () -> Unit, onFail: () -> Unit = {}) {
        val activity = ctx.findActivity()
        if (activity == null || !deviceSecure(ctx)) {
            onOk()
            return
        }
        val b = BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setSubtitle(ctx.getString(R.string.app_name))
        if (Build.VERSION.SDK_INT >= 30) {
            b.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            b.setDeviceCredentialAllowed(true)
        }
        try {
            b.build().authenticate(CancellationSignal(), activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    unlockedUntil = Long.MAX_VALUE
                    onOk()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    onFail()
                }
            })
        } catch (e: Exception) {
            Toast.makeText(ctx, e.message ?: "", Toast.LENGTH_SHORT).show()
            onFail()
        }
    }

    /** Opens the browser library, asking for the fingerprint first when that lock is on. */
    fun guardLibrary(ctx: Context, open: () -> Unit) {
        if (!App.instance.settings.lockLibrary) return open()
        authenticate(ctx, ctx.getString(R.string.lock_library_title), open)
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
