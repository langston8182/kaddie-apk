package com.kaddie.app.data.price

import kotlinx.serialization.Serializable
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

// Contrat de l'API Komparo (komparo-api/docs/openapi.yaml). Les champs inconnus sont ignorés (voir KaddieApiFactory.json).

@Serializable
data class AddressDto(val street: String? = null, val postcode: String? = null, val city: String? = null)

@Serializable
data class StoreDto(
    val storeId: String,
    val chain: String = "",
    val chainLabel: String = "",
    val name: String = "",
    val address: AddressDto? = null,
    val distanceKm: Double? = null,
)

@Serializable
data class StoresResponseDto(
    val stores: List<StoreDto> = emptyList(),
    val truncated: Boolean = false,
    val warnings: List<String> = emptyList(),
)

@Serializable
data class CompareRequestDto(
    val query: String,
    val storeIds: List<String>,
    val sortBy: String = "NORMALIZED_PRICE",
    val forceRefresh: Boolean = false,
    val includeNotComparable: Boolean = false,
)

@Serializable
data class NormalizedDto(val value: Double, val measure: String, val label: String? = null)

@Serializable
data class OfferPriceDto(
    val regular: Double,
    val effective: Double,
    val currency: String = "EUR",
    val normalized: NormalizedDto? = null,
)

@Serializable
data class OfferPromotionDto(
    val type: String = "",
    val label: String = "",
    val applied: Boolean = false,
    val notAppliedReason: String? = null,
)

@Serializable
data class MatchDto(val level: String, val score: Double = 0.0, val reason: String? = null)

@Serializable
data class OfferSourceDto(
    val name: String = "",
    val kind: String? = null,
    val url: String? = null,
    val observedAt: String? = null,
    val validTo: String? = null,
    val stale: Boolean = false,
)

@Serializable
data class QualityDto(val flags: List<String> = emptyList())

@Serializable
data class OfferDto(
    val resultId: String,
    val storeId: String,
    val name: String,
    val brand: String? = null,
    val quantity: Double? = null,
    val unit: String? = null,
    /** Nombre d'éléments d'un lot (« lot de 3 », « 4 x 125 g »). */
    val packCount: Int? = null,
    val price: OfferPriceDto,
    val promotions: List<OfferPromotionDto> = emptyList(),
    val match: MatchDto,
    val source: OfferSourceDto = OfferSourceDto(),
    val quality: QualityDto = QualityDto(),
)

@Serializable
data class CheapestDto(val resultId: String, val explanation: String? = null)

@Serializable
data class SourceReportDto(
    val storeId: String,
    val collector: String,
    val status: String,
    val message: String? = null,
)

@Serializable
data class CategoryDto(val id: String = "", val label: String = "")

@Serializable
data class QueryInfoDto(val raw: String = "", val category: CategoryDto? = null)

@Serializable
data class CompareResponseDto(
    val searchId: String = "",
    val query: QueryInfoDto = QueryInfoDto(),
    val results: List<OfferDto> = emptyList(),
    val cheapest: CheapestDto? = null,
    val sources: List<SourceReportDto> = emptyList(),
    val partial: Boolean = false,
)

/** Définition Retrofit de l'API Komparo ; toutes les routes exigent un jeton d'accès Cognito. */
interface KomparoApi {
    @GET("stores")
    suspend fun stores(
        @Query("latitude") latitude: Double,
        @Query("longitude") longitude: Double,
        @Query("radiusKm") radiusKm: Double,
        @Query("chains") chains: String? = null,
    ): Response<StoresResponseDto>

    @POST("products/compare")
    suspend fun compare(@Body body: CompareRequestDto): Response<CompareResponseDto>

    @POST("receipts/analyze")
    suspend fun analyzeReceipt(@Body body: ReceiptAnalyzeRequestDto): Response<ReceiptAnalysisDto>

    @POST("receipts")
    suspend fun createReceipt(@Body body: ReceiptInputDto): Response<ReceiptDto>

    @GET("receipts")
    suspend fun receipts(@Query("limit") limit: Int = 50): Response<ReceiptsResponseDto>

    @DELETE("receipts/{id}")
    suspend fun deleteReceipt(@Path("id") id: String): Response<Unit>
}

@Serializable
data class ReceiptLineDto(
    val label: String,
    val quantity: Double = 1.0,
    val weightKg: Double? = null,
    val total: Double,
)

@Serializable
data class ReceiptAnalyzeRequestDto(val mimeType: String, val data: String)

@Serializable
data class ReceiptAnalysisDto(
    val merchant: String? = null,
    val purchasedOn: String? = null,
    val total: Double? = null,
    val lines: List<ReceiptLineDto> = emptyList(),
    val warnings: List<String> = emptyList(),
)

@Serializable
data class ReceiptInputDto(
    val storeId: String? = null,
    val merchant: String? = null,
    val purchasedOn: String,
    val total: Double? = null,
    val lines: List<ReceiptLineDto>,
)

@Serializable
data class ReceiptDto(
    val id: String,
    val storeId: String? = null,
    val merchant: String? = null,
    val purchasedOn: String,
    val total: Double? = null,
    val lines: List<ReceiptLineDto> = emptyList(),
)

@Serializable
data class ReceiptsResponseDto(val receipts: List<ReceiptDto> = emptyList())
