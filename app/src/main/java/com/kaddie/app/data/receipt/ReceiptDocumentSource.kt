package com.kaddie.app.data.receipt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.kaddie.app.domain.receipt.MAX_RECEIPT_BYTES
import com.kaddie.app.domain.receipt.ReceiptDocument
import com.kaddie.app.domain.receipt.ReceiptDocumentResult
import com.kaddie.app.domain.receipt.ReceiptDocumentSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Plus grand côté d'une photo envoyée : assez pour lire un ticket long sans dépasser la taille acceptée par l'API. */
internal const val MAX_IMAGE_SIDE = 6000

internal fun kb(bytes: Int): String = if (bytes >= 1_000_000) "%.1f Mo".format(java.util.Locale.FRANCE, bytes / 1_000_000.0) else "${(bytes + 500) / 1000} Ko"

/** Plus grand facteur de sous-échantillonnage (puissance de 2) qui garde le plus grand côté au moins égal à [maxSide]. */
internal fun sampleSizeFor(width: Int, height: Int, maxSide: Int): Int {
    var sample = 1
    while (maxOf(width, height) / (sample * 2) >= maxSide) sample *= 2
    return sample
}

/** Dimensions réduites pour que le plus grand côté ne dépasse pas [maxSide] (jamais agrandies). */
internal fun fitWithin(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
    val longest = maxOf(width, height)
    if (longest <= maxSide) return width to height
    val ratio = maxSide.toDouble() / longest
    return maxOf(1, (width * ratio).toInt()) to maxOf(1, (height * ratio).toInt())
}

/** Prépare la photo (réduction, rotation EXIF, JPEG) ou le PDF choisi. Rien n'est conservé sur l'appareil. */
class AndroidReceiptDocumentSource(
    private val context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ReceiptDocumentSource {

    override suspend fun read(uri: String): ReceiptDocumentResult = withContext(io) {
        runCatching { load(Uri.parse(uri)) }.getOrElse { ReceiptDocumentResult.Rejected("Impossible de lire ce fichier") }
    }

    private fun load(uri: Uri): ReceiptDocumentResult {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty().lowercase()
        return when {
            mime == "application/pdf" -> {
                val bytes = resolver.openInputStream(uri)?.use { it.readUpTo(MAX_RECEIPT_BYTES + 1) }
                    ?: return ReceiptDocumentResult.Rejected("Impossible de lire ce fichier")
                if (bytes.size > MAX_RECEIPT_BYTES) ReceiptDocumentResult.Rejected("Ce PDF dépasse 3,5 Mo : importez plutôt une photo du ticket")
                else ReceiptDocumentResult.Ready(ReceiptDocument("application/pdf", bytes, "PDF, ${kb(bytes.size)}"))
            }
            mime.startsWith("image/") -> loadImage(uri)
            else -> ReceiptDocumentResult.Rejected("Format non pris en charge : choisissez une photo ou un PDF")
        }
    }

    private fun loadImage(uri: Uri): ReceiptDocumentResult {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return ReceiptDocumentResult.Rejected("Image illisible")

        val options = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, MAX_IMAGE_SIDE) }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return ReceiptDocumentResult.Rejected("Image illisible")
        val oriented = decoded.rotatedLike(exifOrientation(uri))
        val original = "${bounds.outWidth}×${bounds.outHeight}"
        val (width, height) = fitWithin(oriented.width, oriented.height, MAX_IMAGE_SIDE)
        val scaled = if (width == oriented.width && height == oriented.height) oriented else Bitmap.createScaledBitmap(oriented, width, height, true)

        for (quality in intArrayOf(85, 75, 65, 55)) {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (out.size() <= MAX_RECEIPT_BYTES) {
                val sent = "${scaled.width}×${scaled.height}"
                val info = if (sent == original) "Image $sent, ${kb(out.size())}" else "Image $original envoyée en $sent, ${kb(out.size())}"
                return ReceiptDocumentResult.Ready(ReceiptDocument("image/jpeg", out.toByteArray(), info))
            }
        }
        return ReceiptDocumentResult.Rejected("Image trop volumineuse : recadrez le ticket ou reprenez la photo")
    }

    private fun exifOrientation(uri: Uri): Int =
        runCatching {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

    private fun Bitmap.rotatedLike(orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return this
        }
        return Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
    }

    /** Lit au plus [limit] octets : un fichier démesuré n'est jamais chargé en entier en mémoire. */
    private fun InputStream.readUpTo(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (out.size() < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
