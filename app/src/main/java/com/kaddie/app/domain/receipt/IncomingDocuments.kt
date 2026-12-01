package com.kaddie.app.domain.receipt

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/** Document reçu d'une autre application (bouton « Partager ») en attente d'être lu par l'écran d'ajout de ticket. */
class IncomingDocuments {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun offer(uri: String) {
        _pending.value = uri
    }

    /** Renvoie le document en attente et le retire : il n'est traité qu'une fois. */
    fun take(): String? = _pending.getAndUpdate { null }
}

/** Le partage est pris en charge pour un PDF ou une image ; tout autre type est ignoré. */
fun isShareableReceiptType(mimeType: String?): Boolean =
    mimeType != null && (mimeType == "application/pdf" || mimeType.startsWith("image/"))
