package com.kaddie.app.data.price

import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.receipt.ReceiptAnalysis
import com.kaddie.app.domain.receipt.ReceiptDraft
import com.kaddie.app.domain.receipt.ReceiptLine
import com.kaddie.app.domain.receipt.ReceiptRemoteDataSource
import com.kaddie.app.domain.receipt.SavedReceipt
import kotlinx.serialization.json.Json
import java.util.Base64
import kotlin.math.roundToInt

class RetrofitReceiptRemoteDataSource(
    private val api: KomparoApi,
    private val json: Json,
) : ReceiptRemoteDataSource {

    override suspend fun analyze(mimeType: String, bytes: ByteArray): RemoteResult<ReceiptAnalysis> =
        komparoCall(json, { api.analyzeReceipt(ReceiptAnalyzeRequestDto(mimeType, Base64.getEncoder().encodeToString(bytes))) }) {
            requireNotNull(it).toDomain()
        }

    override suspend fun save(draft: ReceiptDraft): RemoteResult<SavedReceipt> =
        komparoCall(json, { api.createReceipt(draft.toDto()) }) { requireNotNull(it).toDomain() }

    override suspend fun list(): RemoteResult<List<SavedReceipt>> =
        komparoCall(json, { api.receipts() }) { requireNotNull(it).receipts.map(ReceiptDto::toDomain) }

    override suspend fun delete(id: String): RemoteResult<Unit> = komparoCall(json, { api.deleteReceipt(id) }) { }
}

internal fun ReceiptLineDto.toDomain() = ReceiptLine(
    label = label,
    quantity = quantity.roundToInt().coerceAtLeast(1),
    weightKg = weightKg?.takeIf { it > 0.0 },
    total = total,
)

internal fun ReceiptAnalysisDto.toDomain() = ReceiptAnalysis(
    merchant = merchant?.takeIf { it.isNotBlank() },
    purchasedOn = purchasedOn,
    total = total,
    lines = lines.map(ReceiptLineDto::toDomain),
    warnings = warnings,
)

internal fun ReceiptDto.toDomain() = SavedReceipt(
    id = id,
    storeId = storeId,
    merchant = merchant,
    purchasedOn = purchasedOn,
    total = total,
    lines = lines.map(ReceiptLineDto::toDomain),
)

internal fun ReceiptDraft.toDto() = ReceiptInputDto(
    storeId = storeId,
    merchant = merchant,
    purchasedOn = purchasedOn,
    total = total,
    lines = lines.map { ReceiptLineDto(it.label, it.quantity.toDouble(), it.weightKg, it.total) },
)
