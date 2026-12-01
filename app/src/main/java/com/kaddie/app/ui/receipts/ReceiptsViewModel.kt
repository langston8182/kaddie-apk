package com.kaddie.app.ui.receipts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaddie.app.data.price.SelectedStoresRepository
import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.price.PriceStore
import com.kaddie.app.domain.receipt.ReceiptRemoteDataSource
import com.kaddie.app.domain.receipt.SavedReceipt
import com.kaddie.app.ui.prices.PriceError
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

sealed interface ReceiptsState {
    data object Loading : ReceiptsState
    data class Loaded(val receipts: List<SavedReceipt>) : ReceiptsState
    data class Failed(val error: PriceError) : ReceiptsState
}

/** Tickets enregistrés par l'utilisateur (privés), du plus récent au plus ancien. */
class ReceiptsViewModel(
    private val remote: ReceiptRemoteDataSource,
    selected: SelectedStoresRepository,
) : ViewModel() {
    private val _state = MutableStateFlow<ReceiptsState>(ReceiptsState.Loading)
    val state: StateFlow<ReceiptsState> = _state.asStateFlow()

    val stores: StateFlow<List<PriceStore>> = selected.stores

    private val messages = Channel<String>(Channel.BUFFERED)
    val messageFlow = messages.receiveAsFlow()

    fun refresh() {
        viewModelScope.launch {
            if (_state.value !is ReceiptsState.Loaded) _state.value = ReceiptsState.Loading
            _state.value = when (val result = remote.list()) {
                is RemoteResult.Success -> ReceiptsState.Loaded(result.value)
                is RemoteResult.Failure -> ReceiptsState.Failed(describeReceiptError(result.error))
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            when (val result = remote.delete(id)) {
                is RemoteResult.Success -> {
                    messages.trySend("Ticket supprimé")
                    refresh()
                }
                is RemoteResult.Failure -> messages.trySend(describeReceiptError(result.error).message)
            }
        }
    }
}
