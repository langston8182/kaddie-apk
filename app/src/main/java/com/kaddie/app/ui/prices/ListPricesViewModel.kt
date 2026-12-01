package com.kaddie.app.ui.prices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaddie.app.data.price.SelectedStoresRepository
import com.kaddie.app.data.remote.RemoteError
import com.kaddie.app.domain.price.CompareListUseCase
import com.kaddie.app.domain.price.ItemPriceOutcome
import com.kaddie.app.domain.price.ListPriceItem
import com.kaddie.app.domain.price.PriceStore
import com.kaddie.app.domain.repository.ShoppingListRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** [outcome] est null tant que le produit n'a pas été interrogé. */
data class ListPriceRow(val item: ListPriceItem, val outcome: ItemPriceOutcome? = null)

data class ListPricesState(
    val loadingItems: Boolean = true,
    val noStores: Boolean = false,
    val rows: List<ListPriceRow> = emptyList(),
    val running: Boolean = false,
    /** Produits de la liste non comparés car au-delà de [CompareListUseCase.MAX_ITEMS]. */
    val notCompared: Int = 0,
) {
    val needsSignIn: Boolean
        get() = rows.any { (it.outcome as? ItemPriceOutcome.Failed)?.error == RemoteError.Unauthorized }
    val finished: Boolean get() = !loadingItems && !running && rows.isNotEmpty() && rows.all { it.outcome != null }
}

/** « Comparer ma liste » : le moins cher de chaque produit restant à acheter, dans chacun des magasins choisis. */
class ListPricesViewModel(
    private val listId: String,
    private val repository: ShoppingListRepository,
    private val stores: SelectedStoresRepository,
    private val compare: CompareListUseCase,
) : ViewModel() {
    val selectedStores: StateFlow<List<PriceStore>> = stores.stores

    private val _state = MutableStateFlow(ListPricesState())
    val state: StateFlow<ListPricesState> = _state.asStateFlow()

    private var job: Job? = null

    init {
        start()
    }

    fun start(force: Boolean = false) {
        job?.cancel()
        job = viewModelScope.launch {
            val storeIds = stores.stores.value.map { it.id }
            if (storeIds.isEmpty()) {
                _state.value = ListPricesState(loadingItems = false, noStores = true)
                return@launch
            }
            _state.value = ListPricesState()
            val toBuy = repository.observeItems(listId).first().filter { !it.isPurchased }
            val items = toBuy.take(CompareListUseCase.MAX_ITEMS)
                .map { ListPriceItem(it.id, it.name, it.remainingQuantity, it.unit) }
            _state.value = ListPricesState(
                loadingItems = false,
                rows = items.map { ListPriceRow(it) },
                running = items.isNotEmpty(),
                notCompared = toBuy.size - items.size,
            )
            compare.run(items, storeIds, force) { item, outcome ->
                _state.update { s -> s.copy(rows = s.rows.map { if (it.item.id == item.id) it.copy(outcome = outcome) else it }) }
            }
            _state.update { it.copy(running = false) }
        }
    }
}
