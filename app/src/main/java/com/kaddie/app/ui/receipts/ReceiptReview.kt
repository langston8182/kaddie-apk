package com.kaddie.app.ui.receipts

import com.kaddie.app.data.remote.RemoteError
import com.kaddie.app.domain.receipt.ReceiptAnalysis
import com.kaddie.app.domain.receipt.ReceiptDraft
import com.kaddie.app.domain.receipt.ReceiptLine
import com.kaddie.app.ui.prices.PriceError
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Une ligne en cours de vérification : les champs restent du texte pour permettre une saisie libre (virgule ou point). */
data class EditableLine(
    val id: Int,
    val label: String,
    val quantity: String,
    val weight: String,
    val total: String,
    val included: Boolean = true,
)

data class ReviewState(
    val storeId: String?,
    val merchant: String?,
    /** JJ/MM/AAAA */
    val date: String,
    val ticketTotal: String,
    val lines: List<EditableLine>,
    val warnings: List<String>,
    val formError: String? = null,
    val saving: Boolean = false,
    /** Document réellement envoyé (type, dimensions, poids). */
    val documentInfo: String = "",
)

private val dayFormat = DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT)
private val decimal = DecimalFormat("0.##", DecimalFormatSymbols(Locale.FRANCE))
private val decimal3 = DecimalFormat("0.###", DecimalFormatSymbols(Locale.FRANCE))

fun formatDecimal(value: Double): String = decimal.format(value)
fun formatWeight(value: Double): String = decimal3.format(value)

/** « 1,65 » ou « 1.65 » -> 1.65 ; null si ce n'est pas un nombre. */
fun parseDecimal(text: String): Double? = text.trim().replace(',', '.').takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.takeIf { it.isFinite() }

/** AAAA-MM-JJ -> JJ/MM/AAAA ; chaîne vide si absent ou invalide. */
fun isoToInputDate(iso: String?): String =
    iso?.let { runCatching { LocalDate.parse(it).format(dayFormat) }.getOrNull() }.orEmpty()

fun parseInputDate(text: String): LocalDate? = runCatching { LocalDate.parse(text.trim(), dayFormat) }.getOrNull()

fun reviewFrom(analysis: ReceiptAnalysis, storeId: String?, documentInfo: String = ""): ReviewState = ReviewState(
    storeId = storeId,
    merchant = analysis.merchant,
    date = isoToInputDate(analysis.purchasedOn),
    ticketTotal = analysis.total?.let(::formatDecimal).orEmpty(),
    lines = analysis.lines.mapIndexed { i, line -> line.toEditable(i) },
    warnings = analysis.warnings,
    documentInfo = documentInfo,
)

private fun ReceiptLine.toEditable(id: Int) = EditableLine(
    id = id,
    label = label,
    quantity = quantity.toString(),
    weight = weightKg?.let(::formatWeight).orEmpty(),
    total = formatDecimal(total),
)

/** Somme des lignes cochées (celles dont le montant est lisible) : à comparer au total du ticket. */
fun sumOfIncluded(lines: List<EditableLine>): Double =
    lines.filter { it.included }.sumOf { parseDecimal(it.total) ?: 0.0 }

/** Résumé affiché dans la liste : détail (quantité ou poids) et montant payé, null si le montant est illisible. */
data class LineSummary(val detail: String?, val price: Double?)

fun lineSummary(line: EditableLine): LineSummary {
    val weight = parseDecimal(line.weight)
    val quantity = line.quantity.trim().toIntOrNull()
    val detail = when {
        weight != null -> "${formatWeight(weight)} kg"
        quantity != null && quantity > 1 -> "Quantité : $quantity"
        else -> null
    }
    return LineSummary(detail, parseDecimal(line.total)?.takeIf { it > 0.0 })
}

sealed interface DraftResult {
    data class Valid(val draft: ReceiptDraft) : DraftResult
    data class Invalid(val message: String) : DraftResult
}

/** Contrôle ce que l'utilisateur a validé avant envoi ; l'API refait les mêmes contrôles. */
fun buildDraft(review: ReviewState, today: LocalDate = LocalDate.now()): DraftResult {
    val date = parseInputDate(review.date) ?: return DraftResult.Invalid("Date du ticket invalide (JJ/MM/AAAA)")
    if (date.isAfter(today)) return DraftResult.Invalid("La date du ticket ne peut pas être dans le futur")
    if (date.isBefore(today.minusYears(5))) return DraftResult.Invalid("Ticket trop ancien (5 ans maximum)")

    val included = review.lines.filter { it.included }
    if (included.isEmpty()) return DraftResult.Invalid("Cochez au moins une ligne")

    val lines = included.mapIndexed { index, line ->
        val where = "Ligne ${index + 1}"
        val label = line.label.trim()
        if (label.length < 2) return DraftResult.Invalid("$where : libellé trop court")
        val total = parseDecimal(line.total)?.takeIf { it > 0.0 && it <= 500.0 } ?: return DraftResult.Invalid("$where : montant invalide")
        val quantity = if (line.quantity.isBlank()) 1 else line.quantity.trim().toIntOrNull()?.takeIf { it in 1..99 }
            ?: return DraftResult.Invalid("$where : quantité invalide (1 à 99)")
        val weight = if (line.weight.isBlank()) null else parseDecimal(line.weight)?.takeIf { it > 0.0 && it <= 50.0 }
            ?: return DraftResult.Invalid("$where : poids invalide")
        ReceiptLine(label = label.take(120), quantity = if (weight != null) 1 else quantity, weightKg = weight, total = total)
    }
    val ticketTotal = review.ticketTotal.takeIf { it.isNotBlank() }?.let {
        parseDecimal(it)?.takeIf { value -> value >= 0.0 } ?: return DraftResult.Invalid("Total du ticket invalide")
    }
    return DraftResult.Valid(ReceiptDraft(review.storeId, review.merchant?.take(80), date.toString(), ticketTotal, lines))
}

fun describeReceiptError(error: RemoteError): PriceError = when {
    error == RemoteError.Unauthorized -> PriceError("Connectez-vous pour utiliser les tickets de caisse", needsSignIn = true)
    error is RemoteError.Network -> PriceError("Connexion requise pour lire et enregistrer un ticket")
    error is RemoteError.Server && error.status == 429 -> PriceError("Limite quotidienne de lectures atteinte : réessayez demain")
    error is RemoteError.Server && error.status == 502 -> PriceError("Lecture du ticket impossible pour le moment : réessayez dans un instant")
    error is RemoteError.Invalid -> PriceError(error.message)
    error is RemoteError.Conflict -> PriceError(error.message)
    else -> PriceError("Le service est momentanément indisponible")
}
