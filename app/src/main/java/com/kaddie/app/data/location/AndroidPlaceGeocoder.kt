package com.kaddie.app.data.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import com.kaddie.app.domain.price.GeoPlace
import com.kaddie.app.domain.price.PlaceGeocoder
import com.kaddie.app.domain.price.PlaceSearchResult
import com.kaddie.app.domain.price.placeLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Géocodeur de la plateforme (aucune clé d'API ; nécessite le réseau et, sur la plupart des appareils, les services Google).
 * Les enseignes recherchées sont françaises : les résultats sont limités à la France.
 */
class AndroidPlaceGeocoder(context: Context) : PlaceGeocoder {
    private val context = context.applicationContext

    override suspend fun find(query: String): PlaceSearchResult {
        val text = query.trim()
        if (text.isEmpty() || !Geocoder.isPresent()) return PlaceSearchResult.Unavailable
        val geocoder = Geocoder(context, Locale.FRANCE)
        val request = if (text.contains("france", ignoreCase = true)) text else "$text, France"
        val addresses = withTimeoutOrNull(TIMEOUT_MS) {
            try {
                lookup(geocoder, request)
            } catch (e: IOException) {
                null
            }
        } ?: return PlaceSearchResult.Unavailable
        val places = addresses
            .filter { it.countryCode == null || it.countryCode == "FR" }
            .mapNotNull { address ->
                val label = placeLabel(address.locality ?: address.featureName, address.postalCode, address.subAdminArea, address.adminArea)
                label?.let { GeoPlace(it, address.latitude, address.longitude) }
            }
            .distinctBy { it.label }
        return if (places.isEmpty()) PlaceSearchResult.NotFound else PlaceSearchResult.Found(places)
    }

    @Suppress("DEPRECATION")
    private suspend fun lookup(geocoder: Geocoder, request: String): List<Address>? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { continuation ->
                geocoder.getFromLocationName(request, MAX_RESULTS, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) = continuation.resume(addresses)
                    override fun onError(errorMessage: String?) = continuation.resume(null)
                })
            }
        } else {
            withContext(Dispatchers.IO) { geocoder.getFromLocationName(request, MAX_RESULTS).orEmpty() }
        }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val MAX_RESULTS = 6
    }
}
