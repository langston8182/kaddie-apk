package com.kaddie.app.domain.price

/** Une commune trouvée à partir d'un nom de ville ou d'un code postal. */
data class GeoPlace(val label: String, val latitude: Double, val longitude: Double)

sealed interface PlaceSearchResult {
    data class Found(val places: List<GeoPlace>) : PlaceSearchResult
    data object NotFound : PlaceSearchResult

    /** Service de géocodage absent de l'appareil, hors connexion ou trop lent. */
    data object Unavailable : PlaceSearchResult
}

/** Transforme une ville ou un code postal en coordonnées (géocodeur de la plateforme, sans clé d'API). */
interface PlaceGeocoder {
    suspend fun find(query: String): PlaceSearchResult
}

/** « Sainte-Eulalie (33560) · Gironde » : de quoi distinguer deux communes de même nom. */
fun placeLabel(locality: String?, postalCode: String?, department: String?, region: String?): String? {
    val name = locality?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val code = postalCode?.trim()?.takeIf { it.isNotEmpty() }
    val area = (department ?: region)?.trim()?.takeIf { it.isNotEmpty() && !it.equals(name, ignoreCase = true) }
    return buildString {
        append(name)
        if (code != null) append(" ($code)")
        if (area != null) append(" · $area")
    }
}
