package com.kaddie.app.data.price

import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.price.MatchLevel
import com.kaddie.app.domain.price.NormalizedPrice
import com.kaddie.app.domain.price.OfferPromotion
import com.kaddie.app.domain.price.PriceComparison
import com.kaddie.app.domain.price.PriceMeasure
import com.kaddie.app.domain.price.PriceOffer
import com.kaddie.app.domain.price.PriceRemoteDataSource
import com.kaddie.app.domain.price.PriceStore
import com.kaddie.app.domain.price.PromotionReason
import com.kaddie.app.domain.price.QualityFlag
import com.kaddie.app.domain.price.SourceReport
import com.kaddie.app.domain.price.SourceStatus
import com.kaddie.app.domain.price.StoreSearchResult
import kotlinx.serialization.json.Json
import retrofit2.Response
import kotlin.math.round

class RetrofitPriceRemoteDataSource(
    private val api: KomparoApi,
    private val json: Json,
) : PriceRemoteDataSource {

    override suspend fun findStores(latitude: Double, longitude: Double, radiusKm: Double): RemoteResult<StoreSearchResult> =
        call({ api.stores(coarse(latitude), coarse(longitude), radiusKm) }) { body ->
            val dto = requireNotNull(body)
            StoreSearchResult(dto.stores.map { it.toDomain() }, dto.truncated, dto.warnings)
        }

    override suspend fun compare(query: String, storeIds: List<String>, forceRefresh: Boolean): RemoteResult<PriceComparison> =
        call({ api.compare(CompareRequestDto(query = query.trim(), storeIds = storeIds, forceRefresh = forceRefresh)) }) {
            requireNotNull(it).toDomain()
        }

    /** La position envoyée est arrondie à ~100 m : largement suffisant pour trouver les magasins proches. */
    private fun coarse(degrees: Double): Double = round(degrees * 1000.0) / 1000.0

    private suspend fun <D, T> call(block: suspend () -> Response<D>, map: (D?) -> T): RemoteResult<T> = komparoCall(json, block, map)
}

internal fun StoreDto.toDomain() = PriceStore(
    id = storeId,
    chainLabel = chainLabel.ifBlank { chain },
    name = name,
    city = address?.city,
    distanceKm = distanceKm,
)

internal fun CompareResponseDto.toDomain() = PriceComparison(
    searchId = searchId,
    query = query.raw,
    categoryLabel = query.category?.label?.takeIf { it.isNotBlank() },
    offers = results.map { it.toDomain() },
    cheapestOfferId = cheapest?.resultId,
    cheapestExplanation = cheapest?.explanation,
    sources = sources.map { SourceReport(it.storeId, it.collector, SourceStatus.fromCode(it.status), it.message) },
    partial = partial,
)

internal fun OfferDto.toDomain(): PriceOffer {
    val measure = price.normalized?.let { PriceMeasure.fromCode(it.measure) }
    val flags = quality.flags.mapNotNull(QualityFlag::fromCode).toMutableSet()
    if (source.stale) flags += QualityFlag.STALE_PRICE
    return PriceOffer(
        id = resultId,
        storeId = storeId,
        name = name,
        brand = brand?.takeIf { it.isNotBlank() },
        quantity = quantity,
        quantityUnit = unit,
        regularPrice = price.regular,
        effectivePrice = price.effective,
        normalized = if (measure != null) NormalizedPrice(price.normalized!!.value, measure) else null,
        match = MatchLevel.fromCode(match.level),
        matchReason = match.reason,
        promotions = promotions.map { OfferPromotion(it.label, it.applied, PromotionReason.fromCode(it.notAppliedReason)) },
        sourceName = source.name,
        sourceUrl = source.url,
        observedAt = source.observedAt,
        validTo = source.validTo,
        flags = flags,
        packCount = packCount?.takeIf { it > 1 },
        isOwnReceipt = source.kind == "PERSONAL_RECEIPT",
    )
}
