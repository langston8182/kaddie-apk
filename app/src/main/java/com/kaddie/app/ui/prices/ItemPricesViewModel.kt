package com.kaddie.app.ui.prices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaddie.app.data.price.SelectedStoresRepository
import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.model.MeasureUnit
import com.kaddie.app.domain.price.PriceComparison
import com.kaddie.app.domain.price.PriceRemoteDataSource
import com.kaddie.app.domain.price.PriceStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface ItemPricesState {
    data object NoStores : ItemPricesState
    data object Loading : ItemPricesState
    data class Loaded(val comparison: PriceComparison) : ItemPricesState
    data class Failed(val error: PriceError) : ItemPricesState
}

/** Comparaison d'un produit dans les magasins choisis. [quantity] et [unit] servent à estimer le coût de la quantité demandée. */
class ItemPricesViewModel(
    initialQuery: String,
    val quantity: Double?,
    val unit: MeasureUnit?,
    private val stores: SelectedStoresRepository,
    private val remote: PriceRemoteDataSource,
) : ViewModel() {
    val selectedStores: StateFlow<List<PriceStore>> = stores.stores

    private val _query = MutableStateFlow(initialQuery)
    val query: StateFlow<String> = _query.asStateFlow()

    private val _state = MutableStateFlow<ItemPricesState>(ItemPricesState.Loading)
    val state: StateFlow<ItemPricesState> = _state.asStateFlow()

    private var job: Job? = null

    init {
        search()
    }

    fun onQueryChange(value: String) {
        _query.value = value.take(MAX_QUERY)
    }

    /** [force] contourne le cache de l'API (prix des dernières heures) pour relire les sources. */
    fun search(force: Boolean = false) {
        val text = _query.value.trim()
        val ids = stores.stores.value.map { it.id }
        job?.cancel()
        when {
            ids.isEmpty() -> _state.value = ItemPricesState.NoStores
            text.length < MIN_QUERY -> _state.value = ItemPricesState.Failed(PriceError("Saisissez au moins $MIN_QUERY caractères"))
            else -> job = viewModelScope.launch {
                _state.value = ItemPricesState.Loading
                _state.value = when (val result = remote.compare(text, ids, force)) {
                    is RemoteResult.Success -> ItemPricesState.Loaded(result.value)
                    is RemoteResult.Failure -> ItemPricesState.Failed(describePriceError(result.error))
                }
            }
        }
    }

    companion object {
        const val MIN_QUERY = 2
        const val MAX_QUERY = 120
    }
}
