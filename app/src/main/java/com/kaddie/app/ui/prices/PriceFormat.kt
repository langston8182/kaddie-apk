package com.kaddie.app.ui.prices

import com.kaddie.app.data.remote.RemoteError
import com.kaddie.app.domain.price.NormalizedPrice
import com.kaddie.app.domain.model.MeasureUnit
import com.kaddie.app.domain.price.PriceEstimator
import com.kaddie.app.domain.price.PriceOffer
import com.kaddie.app.ui.components.formatQuantity
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val euros = DecimalFormat("0.00", DecimalFormatSymbols(Locale.FRANCE))
private val dayMonthYear = DateTimeFormatter.ofPattern("dd/MM/yyyy")

fun formatPrice(value: Double): String = "${euros.format(value)} €"

fun formatNormalized(price: NormalizedPrice): String = "${euros.format(price.value)} ${price.measure.suffix}"

/** AAAA-MM-JJ (ou horodatage ISO) -> JJ/MM/AAAA ; null si illisible. */
fun formatDay(iso: String?): String? =
    iso?.takeIf { it.length >= 10 }?.let { runCatching { LocalDate.parse(it.take(10)).format(dayMonthYear) }.getOrNull() }

/**
 * Contenu du conditionnement : `225 g`, `1,5 kg`, `75 cl`… et, pour un lot, le nombre d'éléments : `lot de 3 pièces`,
 * `lot de 4 · 500 g`. Null si la quantité est inconnue.
 */
fun formatOfferQuantity(offer: PriceOffer): String? {
    val quantity = offer.quantity?.takeIf { it > 0.0 } ?: return null
    val count = offer.packCount?.takeIf { it > 1 }
    val amount = when (offer.quantityUnit) {
        "g" -> if (quantity >= 1000.0) "${formatQuantity(quantity / 1000.0)} kg" else "${formatQuantity(quantity)} g"
        "ml" -> if (quantity >= 1000.0) "${formatQuantity(quantity / 1000.0)} L" else "${formatQuantity(quantity)} mL"
        "unit" -> "${formatQuantity(quantity)} ${if (quantity > 1.0) "pièces" else "pièce"}"
        else -> return null
    }
    return when {
        count == null -> amount
        offer.quantityUnit == "unit" -> "lot de $amount"
        else -> "lot de $count · $amount"
    }
}

/** D'où vient le prix et jusqu'à quand il est valable : la source doit toujours être identifiable. */
fun sourceLine(offer: PriceOffer): String {
    val until = formatDay(offer.validTo)
    val seen = formatDay(offer.observedAt)
    return buildString {
        append(offer.sourceName.ifBlank { "Source inconnue" })
        when {
            until != null -> append(" · valable jusqu'au $until")
            seen != null && offer.isOwnReceipt -> append(" · payé le $seen")
            seen != null -> append(" · relevé du $seen")
        }
        if (offer.isStale) append(" (ancien)")
    }
}

/** Message affiché à l'utilisateur et indication « reconnexion nécessaire ». */
data class PriceError(val message: String, val needsSignIn: Boolean = false)

fun describePriceError(error: RemoteError): PriceError = when (error) {
    RemoteError.Unauthorized -> PriceError("Connectez-vous pour comparer les prix", needsSignIn = true)
    is RemoteError.Network -> PriceError("Connexion requise pour comparer les prix")
    RemoteError.NotFound -> PriceError("Magasin inconnu : rechoisissez vos magasins")
    is RemoteError.Invalid -> PriceError(error.message)
    else -> PriceError("Le comparateur de prix est momentanément indisponible")
}

/**
 * Coût de la quantité voulue : « 1 lot de 3 pièces à acheter : 1,65 € » pour un lot indivisible, sinon « ≈ 6,42 € pour 500 g ».
 * Null si l'unité de la liste n'est pas compatible avec le prix.
 */
fun estimateLabel(offer: PriceOffer, quantity: Double, unit: MeasureUnit, wanted: String): String? {
    val cost = PriceEstimator.estimate(offer, quantity, unit) ?: return null
    val lots = PriceEstimator.lotsNeeded(offer, quantity, unit)
    val size = offer.packCount
    return if (lots != null && size != null) {
        "$lots ${if (lots > 1) "lots" else "lot"} de $size pièces à acheter : ${formatPrice(cost)}"
    } else {
        "≈ ${formatPrice(cost)} pour $wanted"
    }
}
