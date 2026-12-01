package com.kaddie.app.domain.price

/** Un magasin physique proposé par l'API et pouvant être choisi par l'utilisateur. */
data class PriceStore(
    val id: String,
    val chainLabel: String,
    val name: String,
    val city: String?,
    val distanceKm: Double? = null,
) {
    val displayName: String get() = if (name.isBlank() || name == chainLabel) chainLabel else "$chainLabel · $name"
}

data class StoreSearchResult(val stores: List<PriceStore>, val truncated: Boolean, val warnings: List<String>)

/** Niveau de correspondance entre le produit cherché et une offre (calculé par l'API Komparo, jamais deviné ici). */
enum class MatchLevel(val label: String) {
    IDENTICAL("Identique"),
    EQUIVALENT("Équivalent"),
    SIMILAR("Similaire"),
    NOT_COMPARABLE("Non comparable");

    /** Seules les offres identiques ou équivalentes se comparent directement entre elles. */
    val isComparable: Boolean get() = this == IDENTICAL || this == EQUIVALENT

    companion object {
        fun fromCode(code: String): MatchLevel = entries.firstOrNull { it.name == code } ?: NOT_COMPARABLE
    }
}

/** Mesure d'un prix normalisé : deux prix de mesures différentes ne se comparent jamais. */
enum class PriceMeasure(val suffix: String) {
    PER_KG("€/kg"),
    PER_L("€/L"),
    PER_UNIT("€/unité");

    companion object {
        fun fromCode(code: String): PriceMeasure? = entries.firstOrNull { it.name == code }
    }
}

enum class QualityFlag {
    /** Prix unitaire invraisemblable pour la catégorie (donnée source probablement erronée). */
    IMPLAUSIBLE_UNIT_PRICE,
    UNKNOWN_QUANTITY,
    STALE_PRICE,
    ;

    companion object {
        fun fromCode(code: String): QualityFlag? = entries.firstOrNull { it.name == code }
    }
}

/** Pourquoi une promotion n'est pas incluse dans le prix affiché. */
enum class PromotionReason(val explanation: String) {
    CONDITIONAL("Offre soumise à condition (lot, quantité)"),
    LOYALTY_REQUIRED("Réservée aux détenteurs de la carte du magasin"),
    NOT_STARTED("Pas encore en vigueur"),
    EXPIRED("Terminée"),
    UNKNOWN_TERMS("Conditions non précisées"),
    INCONSISTENT("Données incohérentes"),
    NOT_CUMULATIVE("Non cumulable avec une meilleure offre"),
    VALIDITY_UNKNOWN("Période de validité inconnue"),
    ;

    companion object {
        fun fromCode(code: String?): PromotionReason? = entries.firstOrNull { it.name == code }
    }
}

data class OfferPromotion(
    val label: String,
    /** Vrai si la remise est déjà comprise dans [PriceOffer.effectivePrice]. */
    val applied: Boolean,
    val reason: PromotionReason?,
)

data class NormalizedPrice(val value: Double, val measure: PriceMeasure)

/** Un produit à un prix dans un magasin, avec sa source vérifiable. */
data class PriceOffer(
    val id: String,
    val storeId: String,
    val name: String,
    val brand: String?,
    /** Quantité du conditionnement dans l'unité de base de l'API : `g`, `ml` ou `unit`. */
    val quantity: Double?,
    val quantityUnit: String?,
    val regularPrice: Double,
    /** Prix payé après les seules réductions immédiates et inconditionnelles. */
    val effectivePrice: Double,
    val normalized: NormalizedPrice?,
    val match: MatchLevel,
    val matchReason: String?,
    val promotions: List<OfferPromotion>,
    val sourceName: String,
    val sourceUrl: String?,
    /** Date (AAAA-MM-JJ) à laquelle le prix a été constaté. */
    val observedAt: String?,
    /** Fin de validité du prix quand la source la publie (prospectus). */
    val validTo: String?,
    val flags: Set<QualityFlag>,
    /** Nombre d'éléments quand le produit est un lot (3 kiwis, 4 yaourts…), sinon null. */
    val packCount: Int? = null,
    /** Prix payé par l'utilisateur lui-même, lu sur l'un de ses tickets de caisse. */
    val isOwnReceipt: Boolean = false,
) {
    val hasDiscount: Boolean get() = effectivePrice < regularPrice
    val isStale: Boolean get() = QualityFlag.STALE_PRICE in flags
    val isDoubtful: Boolean get() = QualityFlag.IMPLAUSIBLE_UNIT_PRICE in flags
}

enum class SourceStatus {
    OK, EMPTY, UNAVAILABLE, TIMEOUT, ERROR;

    companion object {
        fun fromCode(code: String): SourceStatus = entries.firstOrNull { it.name == code } ?: ERROR
    }
}

data class SourceReport(val storeId: String, val collector: String, val status: SourceStatus, val message: String?) {
    val label: String get() = collectorLabel(collector)
}

fun collectorLabel(collector: String): String = when (collector) {
    "open-prices" -> "Relevés collaboratifs (Open Prices)"
    "leclerc-prospectus" -> "Prospectus E.Leclerc"
    "leclerc-drive" -> "Drive E.Leclerc"
    "carrefour-drive" -> "Drive Carrefour"
    "superu-drive" -> "Drive Super U"
    "receipt" -> "Mes tickets de caisse"
    else -> collector
}

data class PriceComparison(
    val searchId: String,
    val query: String,
    val categoryLabel: String?,
    val offers: List<PriceOffer>,
    val cheapestOfferId: String?,
    val cheapestExplanation: String?,
    val sources: List<SourceReport>,
    /** Au moins une source a échoué ou est indisponible : le résultat est incomplet. */
    val partial: Boolean,
)
