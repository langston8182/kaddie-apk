package com.kaddie.app.domain.receipt

import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.price.PriceStore

/** Une ligne de ticket : `total` est le montant payé pour toute la ligne (quantité comprise). */
data class ReceiptLine(
    val label: String,
    val quantity: Int,
    /** Poids acheté pour un produit vendu au poids, sinon null. */
    val weightKg: Double?,
    val total: Double,
)

/** Lecture d'un ticket par l'API : à vérifier par l'utilisateur avant tout enregistrement. */
data class ReceiptAnalysis(
    val merchant: String?,
    /** AAAA-MM-JJ, null si illisible. */
    val purchasedOn: String?,
    val total: Double?,
    val lines: List<ReceiptLine>,
    val warnings: List<String>,
)

/** Ticket vérifié, prêt à être enregistré (privé : visible de l'utilisateur seul). */
data class ReceiptDraft(
    val storeId: String?,
    val merchant: String?,
    val purchasedOn: String,
    val total: Double?,
    val lines: List<ReceiptLine>,
)

data class SavedReceipt(
    val id: String,
    val storeId: String?,
    val merchant: String?,
    val purchasedOn: String,
    val total: Double?,
    val lines: List<ReceiptLine>,
)

/** Seam vers les routes `/receipts` de l'API Komparo. */
interface ReceiptRemoteDataSource {
    suspend fun analyze(mimeType: String, bytes: ByteArray): RemoteResult<ReceiptAnalysis>
    suspend fun save(draft: ReceiptDraft): RemoteResult<SavedReceipt>
    suspend fun list(): RemoteResult<List<SavedReceipt>>
    suspend fun delete(id: String): RemoteResult<Unit>
}

/** Document prêt à l'envoi : image JPEG réduite ou PDF tel quel. */
/** [info] décrit ce qui part réellement vers l'API (type, dimensions, poids), affiché à la vérification pour comprendre une mauvaise lecture. */
class ReceiptDocument(val mimeType: String, val bytes: ByteArray, val info: String = "")

sealed interface ReceiptDocumentResult {
    data class Ready(val document: ReceiptDocument) : ReceiptDocumentResult
    data class Rejected(val message: String) : ReceiptDocumentResult
}

/** Lit la photo ou le PDF choisi par l'utilisateur. Séparé de l'interface pour pouvoir tester sans Android. */
interface ReceiptDocumentSource {
    suspend fun read(uri: String): ReceiptDocumentResult
}

/** Taille maximale acceptée par l'API pour un document (3,5 Mo une fois décodé). */
const val MAX_RECEIPT_BYTES = 3_500_000

/**
 * Magasin choisi par défaut pour un ticket : celui dont l'enseigne apparaît sur le ticket ; si plusieurs magasins de
 * la même enseigne sont choisis, celui dont la commune est aussi sur le ticket. Null en cas de doute.
 */
fun suggestStore(merchant: String?, stores: List<PriceStore>): PriceStore? {
    val text = merchant?.let(::squash)?.takeIf { it.isNotEmpty() } ?: return null
    val sameChain = stores.filter { squash(it.chainLabel).let { chain -> chain.isNotEmpty() && text.contains(chain) } }
    if (sameChain.size <= 1) return sameChain.firstOrNull()
    return sameChain.singleOrNull { store -> store.city?.let(::squash)?.takeIf { it.isNotEmpty() }?.let(text::contains) == true }
}

private fun squash(value: String): String =
    java.text.Normalizer.normalize(value.lowercase(), java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "")
        .replace(Regex("[^a-z0-9]"), "")
