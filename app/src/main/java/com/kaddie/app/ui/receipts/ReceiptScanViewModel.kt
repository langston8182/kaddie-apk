package com.kaddie.app.ui.receipts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaddie.app.data.price.SelectedStoresRepository
import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.price.PriceStore
import com.kaddie.app.domain.receipt.ReceiptDocumentResult
import com.kaddie.app.domain.receipt.ReceiptDocumentSource
import com.kaddie.app.domain.receipt.ReceiptRemoteDataSource
import com.kaddie.app.domain.receipt.suggestStore
import com.kaddie.app.ui.prices.PriceError
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ScanState {
    /** Rien n'est encore choisi : photographier ou importer. */
    data object Idle : ScanState
    data class Working(val message: String) : ScanState
    data class Failed(val error: PriceError) : ScanState

    /** Lecture terminée : l'utilisateur vérifie et corrige avant d'enregistrer. */
    data class Review(val value: ReviewState) : ScanState
    data object Saved : ScanState
}

/** Photographier ou importer un ticket, le faire lire par l'API, le vérifier, puis l'enregistrer (privé). */
class ReceiptScanViewModel(
    private val remote: ReceiptRemoteDataSource,
    private val documents: ReceiptDocumentSource,
    private val selected: SelectedStoresRepository,
) : ViewModel() {
    private val _state = MutableStateFlow<ScanState>(ScanState.Idle)
    val state: StateFlow<ScanState> = _state.asStateFlow()

    val stores: StateFlow<List<PriceStore>> = selected.stores

    private var job: Job? = null
    private var nextLineId = 0
    private var lastUri: String? = null

    /** [uri] : photo prise ou fichier choisi ; null si l'utilisateur a annulé. */
    fun onDocumentChosen(uri: String?) {
        if (uri == null || _state.value is ScanState.Working) return
        lastUri = uri
        job?.cancel()
        job = viewModelScope.launch {
            _state.value = ScanState.Working("Préparation du document…")
            val document = when (val result = documents.read(uri)) {
                is ReceiptDocumentResult.Ready -> result.document
                is ReceiptDocumentResult.Rejected -> {
                    _state.value = ScanState.Failed(PriceError(result.message))
                    return@launch
                }
            }
            _state.value = ScanState.Working("Lecture du ticket… (jusqu'à 30 secondes)")
            _state.value = when (val result = remote.analyze(document.mimeType, document.bytes)) {
                is RemoteResult.Success -> {
                    val analysis = result.value
                    nextLineId = analysis.lines.size
                    ScanState.Review(reviewFrom(analysis, suggestStore(analysis.merchant, selected.stores.value)?.id, document.info))
                }
                is RemoteResult.Failure -> ScanState.Failed(describeReceiptError(result.error))
            }
        }
    }

    /** Relit le dernier document choisi (ex. après une connexion) ; sans document, revient au choix. */
    fun retry() {
        val uri = lastUri
        if (uri == null) reset() else onDocumentChosen(uri)
    }

    fun reset() {
        job?.cancel()
        lastUri = null
        _state.value = ScanState.Idle
    }

    private fun edit(change: (ReviewState) -> ReviewState) = _state.update { current ->
        if (current is ScanState.Review && !current.value.saving) ScanState.Review(change(current.value).copy(formError = null)) else current
    }

    private fun editLine(id: Int, change: (EditableLine) -> EditableLine) =
        edit { review -> review.copy(lines = review.lines.map { if (it.id == id) change(it) else it }) }

    fun setStore(storeId: String?) = edit { it.copy(storeId = storeId) }
    fun setDate(value: String) = edit { it.copy(date = value.take(10)) }
    fun setTicketTotal(value: String) = edit { it.copy(ticketTotal = value.take(10)) }
    fun setLabel(id: Int, value: String) = editLine(id) { it.copy(label = value.take(120)) }
    fun setQuantity(id: Int, value: String) = editLine(id) { it.copy(quantity = value.take(2)) }
    fun setWeight(id: Int, value: String) = editLine(id) { it.copy(weight = value.take(8)) }
    fun setLineTotal(id: Int, value: String) = editLine(id) { it.copy(total = value.take(8)) }
    fun setIncluded(id: Int, included: Boolean) = editLine(id) { it.copy(included = included) }

    /** Ajoute une ligne vide et renvoie son identifiant, ou null si la limite est atteinte. */
    fun addLine(): Int? {
        val review = (_state.value as? ScanState.Review)?.value ?: return null
        if (review.saving || review.lines.size >= MAX_LINES) return null
        val id = nextLineId++
        edit { it.copy(lines = it.lines + EditableLine(id, label = "", quantity = "1", weight = "", total = "")) }
        return id
    }

    fun removeLine(id: Int) = edit { review -> review.copy(lines = review.lines.filterNot { it.id == id }) }

    fun save() {
        val current = _state.value as? ScanState.Review ?: return
        if (current.value.saving) return
        when (val result = buildDraft(current.value)) {
            is DraftResult.Invalid -> _state.value = ScanState.Review(current.value.copy(formError = result.message))
            is DraftResult.Valid -> {
                _state.value = ScanState.Review(current.value.copy(saving = true, formError = null))
                job = viewModelScope.launch {
                    _state.value = when (val saved = remote.save(result.draft)) {
                        is RemoteResult.Success -> ScanState.Saved
                        is RemoteResult.Failure -> ScanState.Review(current.value.copy(saving = false, formError = describeReceiptError(saved.error).message))
                    }
                }
            }
        }
    }

    companion object {
        const val MAX_LINES = 200
    }
}
