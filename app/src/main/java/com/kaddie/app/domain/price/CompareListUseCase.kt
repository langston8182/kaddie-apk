package com.kaddie.app.domain.price

import com.kaddie.app.data.remote.RemoteError
import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.model.MeasureUnit
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicBoolean

/** Seam vers l'API Komparo (comparateur de prix). Les listes de courses ne dépendent jamais d'elle. */
interface PriceRemoteDataSource {
    suspend fun findStores(latitude: Double, longitude: Double, radiusKm: Double): RemoteResult<StoreSearchResult>
    suspend fun compare(query: String, storeIds: List<String>, forceRefresh: Boolean = false): RemoteResult<PriceComparison>
}

/** Un produit de la liste à comparer. */
data class ListPriceItem(val id: String, val name: String, val quantity: Double, val unit: MeasureUnit)

sealed interface ItemPriceOutcome {
    data class Done(val comparison: PriceComparison) : ItemPriceOutcome
    data class Failed(val error: RemoteError) : ItemPriceOutcome

    /** Non interrogé : l'authentification a échoué sur un autre produit, inutile d'insister. */
    data object Skipped : ItemPriceOutcome
}

/**
 * Compare chaque produit d'une liste dans les magasins choisis. Un appel par produit (l'API compare un produit à
 * la fois), avec un parallélisme limité pour respecter le débit de l'API. L'échec d'un produit n'arrête pas les
 * autres ; seule une erreur d'authentification interrompt le reste (inutile de la répéter).
 */
class CompareListUseCase(
    private val remote: PriceRemoteDataSource,
    private val parallelism: Int = 3,
) {
    suspend fun run(
        items: List<ListPriceItem>,
        storeIds: List<String>,
        forceRefresh: Boolean = false,
        onResult: (ListPriceItem, ItemPriceOutcome) -> Unit,
    ) = coroutineScope {
        val gate = Semaphore(parallelism)
        val unauthorized = AtomicBoolean(false)
        items.map { item ->
            launch {
                gate.withPermit {
                    if (unauthorized.get()) {
                        onResult(item, ItemPriceOutcome.Skipped)
                        return@withPermit
                    }
                    when (val result = remote.compare(item.name, storeIds, forceRefresh)) {
                        is RemoteResult.Success -> onResult(item, ItemPriceOutcome.Done(result.value))
                        is RemoteResult.Failure -> {
                            if (result.error == RemoteError.Unauthorized) unauthorized.set(true)
                            onResult(item, ItemPriceOutcome.Failed(result.error))
                        }
                    }
                }
            }
        }.joinAll()
    }

    companion object {
        /** Borne le nombre d'appels : au-delà, l'utilisateur est invité à comparer par produit. */
        const val MAX_ITEMS = 30
    }
}
