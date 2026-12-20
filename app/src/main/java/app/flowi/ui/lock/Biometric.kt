package app.flowi.ui.lock

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import app.flowi.data.security.LockManager
import javax.crypto.Cipher

enum class BiometricAvailability { AVAILABLE, NONE_ENROLLED, UNAVAILABLE }

/** Only strong (class 3) fingerprint/face sensors can unlock a Keystore key. */
fun biometricAvailability(context: Context): BiometricAvailability =
    when (BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG)) {
        BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.AVAILABLE
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricAvailability.NONE_ENROLLED
        else -> BiometricAvailability.UNAVAILABLE
    }

tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

/** Errors that mean the user chose not to use the sensor: no message needed. */
fun isBiometricCancel(code: Int) = code == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
    code == BiometricPrompt.ERROR_USER_CANCELED || code == BiometricPrompt.ERROR_CANCELED

/**
 * Shows the system fingerprint/face prompt bound to [cipher]. The lock timer
 * is paused while it is up. [onSuccess] gets the unlocked cipher.
 */
fun showBiometricPrompt(
    activity: FragmentActivity,
    lock: LockManager,
    cipher: Cipher,
    title: String,
    usePin: String,
    onSuccess: (Cipher) -> Unit,
    onError: (code: Int, message: String) -> Unit,
) {
    lock.pause()
    val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                lock.resume()
                val c = result.cryptoObject?.cipher
                if (c != null) onSuccess(c) else onError(-1, "")
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                lock.resume()
                onError(errorCode, errString.toString())
            }
            // onAuthenticationFailed: one unrecognised finger, the prompt stays open
        })
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setNegativeButtonText(usePin)
        .setAllowedAuthenticators(BIOMETRIC_STRONG)
        .setConfirmationRequired(false)
        .build()
    try {
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    } catch (e: Exception) {
        lock.resume()
        onError(-1, e.message.orEmpty())
    }
}

/** A drawn fingerprint (no icon library needed). */
@Composable
fun FingerprintIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(30.dp)) {
        val stroke = Stroke(width = size.minDimension * 0.07f, cap = StrokeCap.Round)
        val c = Offset(size.width / 2, size.height * 0.58f)
        listOf(0.12f, 0.24f, 0.36f, 0.48f).forEachIndexed { i, r ->
            val rad = size.minDimension * r
            drawArc(
                color, startAngle = 200f - i * 4, sweepAngle = 140f + i * 8, useCenter = false,
                topLeft = Offset(c.x - rad, c.y - rad), size = Size(rad * 2, rad * 2), style = stroke
            )
        }
        drawLine(color, Offset(c.x, c.y - size.minDimension * 0.05f), Offset(c.x, c.y + size.minDimension * 0.3f),
                 strokeWidth = stroke.width, cap = StrokeCap.Round)
    }
}
