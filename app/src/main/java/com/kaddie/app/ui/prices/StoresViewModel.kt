package com.kaddie.app.ui.prices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaddie.app.data.location.DeviceLocationProvider
import com.kaddie.app.data.location.LocationResult
import com.kaddie.app.data.price.SelectedStoresRepository
import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.price.GeoPlace
import com.kaddie.app.domain.price.PlaceGeocoder
import com.kaddie.app.domain.price.PlaceSearchResult
import com.kaddie.app.domain.price.PriceRemoteDataSource
import com.kaddie.app.domain.price.PriceStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

sealed interface StoreSearchState {
    data object Idle : StoreSearchState
    data object Locating : StoreSearchState
    data object Searching : StoreSearchState
    /** [around] : la commune choisie, ou null pour une recherche autour de la position de l'appareil. */
    data class Found(val stores: List<PriceStore>, val truncated: Boolean, val warnings: List<String>, val around: String? = null) : StoreSearchState
    data class Failed(val error: PriceError) : StoreSearchState
}

/** Recherche d'une commune par son nom ou son code postal. */
sealed interface PlaceSearchState {
    data object Idle : PlaceSearchState
    data object Searching : PlaceSearchState

    /** Plusieurs communes portent ce nom : l'utilisateur choisit. */
    data class Choose(val places: List<GeoPlace>) : PlaceSearchState
    data class Failed(val message: String) : PlaceSearchState
}

class StoresViewModel(
    private val selected: SelectedStoresRepository,
    private val remote: PriceRemoteDataSource,
    private val location: DeviceLocationProvider,
    private val geocoder: PlaceGeocoder,
) : ViewModel() {
    val selectedStores: StateFlow<List<PriceStore>> = selected.stores

    private val _search = MutableStateFlow<StoreSearchState>(StoreSearchState.Idle)
    val search: StateFlow<StoreSearchState> = _search.asStateFlow()

    private val _place = MutableStateFlow<PlaceSearchState>(PlaceSearchState.Idle)
    val place: StateFlow<PlaceSearchState> = _place.asStateFlow()

    private val _radiusKm = MutableStateFlow(DEFAULT_RADIUS_KM)
    val radiusKm: StateFlow<Int> = _radiusKm.asStateFlow()

    private val messages = Channel<String>(Channel.BUFFERED)
    val messageFlow = messages.receiveAsFlow()

    private var job: Job? = null

    fun setRadius(km: Int) {
        _radiusKm.value = km
    }

    /** Position approximative de l'appareil -> magasins Leclerc, Carrefour et Super U dans le rayon choisi. */
    fun searchAround() {
        job?.cancel()
        job = viewModelScope.launch {
            _place.value = PlaceSearchState.Idle
            _search.value = StoreSearchState.Locating
            val fix = when (val result = location.currentLocation()) {
                is LocationResult.Found -> result
                LocationResult.NoPermission -> {
                    _search.value = StoreSearchState.Failed(PriceError("Autorisez la position pour chercher les magasins proches"))
                    return@launch
                }
                LocationResult.Unavailable -> {
                    _search.value = StoreSearchState.Failed(PriceError("Position introuvable : activez la localisation de l'appareil"))
                    return@launch
                }
            }
            findStores(fix.latitude, fix.longitude, around = null)
        }
    }

    private suspend fun findStores(latitude: Double, longitude: Double, around: String?) {
        _search.value = StoreSearchState.Searching
        _search.value = when (val result = remote.findStores(latitude, longitude, _radiusKm.value.toDouble())) {
            is RemoteResult.Success -> StoreSearchState.Found(result.value.stores, result.value.truncated, result.value.warnings, around)
            is RemoteResult.Failure -> StoreSearchState.Failed(describePriceError(result.error))
        }
    }

    /** « Sainte-Eulalie » ou « 33560 » -> la ou les communes correspondantes ; une seule est utilisée directement. */
    fun searchCity(text: String) {
        val query = text.trim()
        if (query.length < MIN_CITY_QUERY) {
            _place.value = PlaceSearchState.Failed("Saisissez une ville ou un code postal")
            return
        }
        job?.cancel()
        job = viewModelScope.launch {
            _place.value = PlaceSearchState.Searching
            _search.value = StoreSearchState.Idle
            when (val result = geocoder.find(query)) {
                is PlaceSearchResult.Found -> {
                    if (result.places.size == 1) {
                        _place.value = PlaceSearchState.Idle
                        findStores(result.places[0].latitude, result.places[0].longitude, result.places[0].label)
                    } else {
                        _place.value = PlaceSearchState.Choose(result.places)
                    }
                }
                PlaceSearchResult.NotFound -> _place.value = PlaceSearchState.Failed("Aucune commune trouvée pour « $query »")
                PlaceSearchResult.Unavailable -> _place.value =
                    PlaceSearchState.Failed("Recherche de commune indisponible : vérifiez la connexion, ou utilisez « Chercher autour de moi »")
            }
        }
    }

    fun choosePlace(place: GeoPlace) {
        job?.cancel()
        job = viewModelScope.launch {
            _place.value = PlaceSearchState.Idle
            findStores(place.latitude, place.longitude, place.label)
        }
    }

    fun onPermissionDenied() {
        _search.value = StoreSearchState.Failed(PriceError("Sans la position, impossible de trouver les magasins proches"))
    }

    fun toggle(store: PriceStore) {
        if (!selected.toggle(store)) messages.trySend("${SelectedStoresRepository.MAX_STORES} magasins au maximum")
    }

    fun remove(id: String) = selected.remove(id)

    companion object {
        const val DEFAULT_RADIUS_KM = 5
        const val MIN_CITY_QUERY = 2
        val RADIUS_CHOICES_KM = listOf(2, 5, 10, 20)
    }
}
