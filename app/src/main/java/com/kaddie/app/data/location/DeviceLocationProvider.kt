package com.kaddie.app.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

sealed interface LocationResult {
    data class Found(val latitude: Double, val longitude: Double) : LocationResult
    data object NoPermission : LocationResult

    /** Localisation désactivée sur l'appareil ou aucune position obtenue à temps. */
    data object Unavailable : LocationResult
}

/** Position approximative de l'appareil, lue ponctuellement (jamais de suivi en arrière-plan). */
interface DeviceLocationProvider {
    suspend fun currentLocation(): LocationResult
}

class AndroidLocationProvider(context: Context) : DeviceLocationProvider {
    private val context = context.applicationContext
    private val manager = this.context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    @SuppressLint("MissingPermission")
    override suspend fun currentLocation(): LocationResult {
        if (!hasPermission()) return LocationResult.NoPermission
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return LocationResult.Unavailable

        // Une position récente suffit (magasins à plusieurs kilomètres) : évite d'attendre un nouveau relevé.
        val recent = providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time <= RECENT_MS }
            .maxByOrNull { it.time }
        if (recent != null) return LocationResult.Found(recent.latitude, recent.longitude)

        val provider = providers.firstOrNull { it != LocationManager.PASSIVE_PROVIDER } ?: providers.first()
        val fresh = withTimeoutOrNull(FIX_TIMEOUT_MS) { requestFix(provider) }
        return fresh?.let { LocationResult.Found(it.latitude, it.longitude) } ?: LocationResult.Unavailable
    }

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun requestFix(provider: String): Location? = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cancel = android.os.CancellationSignal()
            cont.invokeOnCancellation { cancel.cancel() }
            manager.getCurrentLocation(provider, cancel, ContextCompat.getMainExecutor(context)) { location ->
                if (cont.isActive) cont.resume(location)
            }
        } else {
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    if (cont.isActive) cont.resume(location)
                }

                @Deprecated("Required before API 29")
                override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) {
                    if (cont.isActive) cont.resume(null)
                }
            }
            cont.invokeOnCancellation { manager.removeUpdates(listener) }
            manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
        }
    }

    private companion object {
        const val RECENT_MS = 60 * 60_000L
        const val FIX_TIMEOUT_MS = 12_000L
    }
}
