package com.kaddie.app.domain.price

import com.kaddie.app.domain.model.MeasureUnit
import com.kaddie.app.domain.model.UnitDimension

/**
 * Coût estimé pour la quantité demandée (prix normalisé × quantité), uniquement quand l'unité de la liste est
 * compatible avec la mesure du prix : kg/g avec €/kg, L/mL avec €/L, pièces avec €/unité.
 * Sinon `null` : on n'invente pas de conversion (un « paquet » n'a pas de poids connu, par exemple).
 */
object PriceEstimator {
    /** Nombre de lots entiers à acheter pour [quantity] pièces quand le produit est vendu en lot de pièces ; sinon null. */
    fun lotsNeeded(offer: PriceOffer, quantity: Double, unit: MeasureUnit): Int? {
        val lotSize = offer.packCount?.takeIf { it > 1 } ?: return null
        if (offer.normalized?.measure != PriceMeasure.PER_UNIT || unit.dimension != UnitDimension.PIECE) return null
        if (!(quantity > 0.0) || !quantity.isFinite()) return null
        return kotlin.math.ceil(quantity / lotSize).toInt()
    }

    fun estimate(offer: PriceOffer, quantity: Double, unit: MeasureUnit): Double? {
        val normalized = offer.normalized ?: return null
        if (!(quantity > 0.0) || !quantity.isFinite()) return null
        // Un lot de pièces ne se divise pas : on paie des lots entiers (3 kiwis voulus 1 -> 1 lot, 4 -> 2 lots).
        lotsNeeded(offer, quantity, unit)?.let { return Math.round(it * offer.effectivePrice * 100.0) / 100.0 }
        val amount = when (normalized.measure) {
            PriceMeasure.PER_KG -> if (unit.dimension == UnitDimension.MASS) quantity * unit.factor / 1000.0 else return null
            PriceMeasure.PER_L -> if (unit.dimension == UnitDimension.VOLUME) quantity * unit.factor / 1000.0 else return null
            PriceMeasure.PER_UNIT -> if (unit.dimension == UnitDimension.PIECE) quantity else return null
        }
        return Math.round(normalized.value * amount * 100.0) / 100.0
    }
}

/** Choix des meilleures offres : mêmes règles que l'API (équivalents seulement, une seule mesure, données douteuses écartées). */
object OfferSelection {
    private val measureOrder = listOf(PriceMeasure.PER_KG, PriceMeasure.PER_L, PriceMeasure.PER_UNIT)

    private fun candidates(offers: List<PriceOffer>) =
        offers.filter { it.match.isComparable && it.normalized != null && !it.isDoubtful }

    /** Mesure la plus représentée parmi les offres comparables (égalité : kg, puis L, puis unité). */
    fun dominantMeasure(offers: List<PriceOffer>): PriceMeasure? {
        val counts = candidates(offers).groupingBy { it.normalized!!.measure }.eachCount()
        return measureOrder.maxByOrNull { counts[it] ?: 0 }?.takeIf { (counts[it] ?: 0) > 0 }
    }

    private val cheapestFirst: Comparator<PriceOffer> = compareBy<PriceOffer> { it.normalized!!.value }
        .thenBy { it.effectivePrice }
        .thenBy { it.id }

    /** L'offre au plus bas prix normalisé parmi les offres comparables de la mesure dominante. */
    fun cheapest(offers: List<PriceOffer>): PriceOffer? {
        val measure = dominantMeasure(offers) ?: return null
        return candidates(offers).filter { it.normalized!!.measure == measure }.minWithOrNull(cheapestFirst)
    }

    /** Pour chaque magasin, sa meilleure offre comparable dans la mesure dominante de l'ensemble des magasins. */
    fun cheapestByStore(offers: List<PriceOffer>): Map<String, PriceOffer> {
        val measure = dominantMeasure(offers) ?: return emptyMap()
        return candidates(offers)
            .filter { it.normalized!!.measure == measure }
            .groupBy { it.storeId }
            .mapValues { (_, list) -> list.minWith(cheapestFirst) }
    }

    /** Nombre d'offres proches mais non strictement équivalentes pour un magasin. */
    fun similarCount(offers: List<PriceOffer>, storeId: String): Int =
        offers.count { it.storeId == storeId && it.match == MatchLevel.SIMILAR }
}
