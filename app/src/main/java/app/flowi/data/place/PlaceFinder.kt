package app.flowi.data.place

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

sealed interface PlaceResult {
    data class Found(val text: String) : PlaceResult
    /** Location is switched off, or no position came in time. */
    data object NoFix : PlaceResult
    /** A position, but no name for it (no geocoder on the phone, or offline). */
    data object NoName : PlaceResult
}

/** Turns the parts of an address into a short text: "Hlavná, Košice". */
fun placeText(street: String?, name: String?, city: String?, region: String?): String? {
    val first = street?.takeIf { it.isNotBlank() } ?: name?.takeIf { n -> n.isNotBlank() && n.any(Char::isLetter) }
    val second = city?.takeIf { it.isNotBlank() } ?: region?.takeIf { it.isNotBlank() }
    return listOfNotNull(first?.trim(), second?.trim()).distinct().joinToString(", ").ifBlank { null }
}

/**
 * "Add place": one approximate position, only when the user asks for it, and
 * a name for it from the phone's own geocoder. The coordinates are dropped at
 * once; only the text is handed back. Nothing runs in the background.
 */
class PlaceFinder(private val context: Context) {

    fun allowed(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    suspend fun find(language: String): PlaceResult {
        if (!allowed()) return PlaceResult.NoFix
        val fix = withTimeoutOrNull(FIX_TIMEOUT_MS) { currentFix() } ?: return PlaceResult.NoFix
        val address = runCatching { withTimeoutOrNull(NAME_TIMEOUT_MS) { nameOf(fix, Locale.forLanguageTag(language)) } }
            .onFailure { Log.w("Flowi", "Geocoder failed", it) }.getOrNull()
        val text = address?.let { placeText(it.thoroughfare, it.featureName, it.locality ?: it.subAdminArea, it.adminArea) }
        return if (text != null) PlaceResult.Found(text) else PlaceResult.NoName
    }

    @SuppressLint("MissingPermission")      // checked in find()
    private suspend fun currentFix(): Location? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        // with approximate permission the GPS provider can only be used from Android 12 on
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.GPS_PROVIDER)
        }
        val provider = wanted.firstOrNull { p -> runCatching { p in lm.allProviders && lm.isProviderEnabled(p) }.getOrDefault(false) } ?: return null
        return suspendCancellableCoroutine { cont ->
            val cancel = CancellationSignal()
            cont.invokeOnCancellation { cancel.cancel() }
            // getCurrentLocation from Android 11 on, a single update before
            runCatching {
                LocationManagerCompat.getCurrentLocation(lm, provider, cancel, ContextCompat.getMainExecutor(context)) { l ->
                    if (cont.isActive) cont.resume(l)
                }
            }.onFailure { if (cont.isActive) cont.resume(null) }
        }
    }

    private suspend fun nameOf(l: Location, locale: Locale): Address? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, locale)
        if (Build.VERSION.SDK_INT >= 33) return suspendCancellableCoroutine { cont ->
            geocoder.getFromLocation(l.latitude, l.longitude, 1, object : Geocoder.GeocodeListener {
                override fun onGeocode(addresses: MutableList<Address>) { if (cont.isActive) cont.resume(addresses.firstOrNull()) }
                override fun onError(errorMessage: String?) { if (cont.isActive) cont.resume(null) }
            })
        }
        @Suppress("DEPRECATION")            // the only way before Android 13
        return withContext(Dispatchers.IO) { geocoder.getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull() }
    }

    companion object {
        private const val FIX_TIMEOUT_MS = 20_000L
        private const val NAME_TIMEOUT_MS = 10_000L
    }
}
