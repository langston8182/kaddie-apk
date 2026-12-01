package com.kaddie.app

import com.kaddie.app.data.remote.RemoteError
import com.kaddie.app.domain.price.MatchLevel
import com.kaddie.app.domain.price.NormalizedPrice
import com.kaddie.app.domain.price.PriceMeasure
import com.kaddie.app.domain.price.PriceOffer
import com.kaddie.app.domain.price.QualityFlag
import com.kaddie.app.domain.price.placeLabel
import com.kaddie.app.ui.prices.PriceError
import com.kaddie.app.domain.model.MeasureUnit
import com.kaddie.app.ui.prices.describePriceError
import com.kaddie.app.ui.prices.estimateLabel
import com.kaddie.app.ui.prices.formatDay
import com.kaddie.app.ui.prices.formatNormalized
import com.kaddie.app.ui.prices.formatOfferQuantity
import com.kaddie.app.ui.prices.formatPrice
import com.kaddie.app.ui.prices.sourceLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun offer(
    quantity: Double? = 225.0,
    unit: String? = "g",
    packCount: Int? = null,
    sourceName: String = "Prospectus E.Leclerc",
    observedAt: String? = "2026-12-01",
    validTo: String? = null,
    flags: Set<QualityFlag> = emptySet(),
) = PriceOffer(
    "o", "s", "Produit", null, quantity, unit, 2.89, 2.89, NormalizedPrice(12.84, PriceMeasure.PER_KG),
    MatchLevel.EQUIVALENT, null, emptyList(), sourceName, null, observedAt, validTo, flags, packCount,
)

class PriceFormatTests {
    @Test fun formatsPricesInEurosWithAComma() {
        assertEquals("2,89 €", formatPrice(2.89))
        assertEquals("12,00 €", formatPrice(12.0))
        assertEquals("12,84 €/kg", formatNormalized(NormalizedPrice(12.84, PriceMeasure.PER_KG)))
        assertEquals("1,35 €/L", formatNormalized(NormalizedPrice(1.35, PriceMeasure.PER_L)))
        assertEquals("0,25 €/unité", formatNormalized(NormalizedPrice(0.25, PriceMeasure.PER_UNIT)))
    }

    @Test fun formatsDatesAndRejectsGarbage() {
        assertEquals("05/12/2026", formatDay("2026-12-05"))
        assertEquals("01/12/2026", formatDay("2026-12-01T14:35:29.647Z"))
        assertNull(formatDay(null))
        assertNull(formatDay("demain"))
        assertNull(formatDay("2026-13-45"))
    }

    @Test fun formatsThePackageQuantity() {
        assertEquals("225 g", formatOfferQuantity(offer(225.0, "g")))
        assertEquals("1,5 kg", formatOfferQuantity(offer(1500.0, "g")))
        assertEquals("75 mL", formatOfferQuantity(offer(75.0, "ml")))
        assertEquals("1,5 L", formatOfferQuantity(offer(1500.0, "ml")))
        assertEquals("12 pièces", formatOfferQuantity(offer(12.0, "unit")))
        assertEquals("1 pièce", formatOfferQuantity(offer(1.0, "unit")))
        assertNull(formatOfferQuantity(offer(null, null, 3)))
        assertNull(formatOfferQuantity(offer(0.0, "g")))
    }

    @Test fun aLotShowsItsNumberOfItemsNotJustTheWeight() {
        assertEquals("lot de 3 pièces", formatOfferQuantity(offer(3.0, "unit", packCount = 3)))
        assertEquals("lot de 4 · 500 g", formatOfferQuantity(offer(500.0, "g", packCount = 4)))
        assertEquals("lot de 6 · 1,98 L", formatOfferQuantity(offer(1980.0, "ml", packCount = 6)))
        // Un seul élément n'est pas un lot.
        assertEquals("225 g", formatOfferQuantity(offer(225.0, "g", packCount = 1)))
    }

    @Test fun theEstimateSaysHowManyLotsToBuy() {
        val kiwi = offer(3.0, "unit", packCount = 3).copy(
            effectivePrice = 1.65, regularPrice = 1.65, normalized = NormalizedPrice(0.55, PriceMeasure.PER_UNIT),
        )
        assertEquals("1 lot de 3 pièces à acheter : 1,65 €", estimateLabel(kiwi, 1.0, MeasureUnit.PIECE, "1 pièce"))
        assertEquals("2 lots de 3 pièces à acheter : 3,30 €", estimateLabel(kiwi, 4.0, MeasureUnit.PIECE, "4 pièces"))
        val butter = offer(225.0, "g")
        assertEquals("≈ 2,89 € pour 225 g", estimateLabel(butter, 225.0, MeasureUnit.G, "225 g"))
        assertNull(estimateLabel(butter, 1.0, MeasureUnit.PACK, "1 paquet"))
    }

    @Test fun theSourceLineAlwaysNamesTheSourceAndItsDates() {
        assertEquals("Prospectus E.Leclerc · valable jusqu'au 05/12/2026", sourceLine(offer(validTo = "2026-12-05")))
        assertEquals(
            "Open Prices (Open Food Facts) · relevé du 14/02/2026 (ancien)",
            sourceLine(offer(sourceName = "Open Prices (Open Food Facts)", observedAt = "2026-02-14", flags = setOf(QualityFlag.STALE_PRICE))),
        )
        assertEquals("Source inconnue", sourceLine(offer(sourceName = "", observedAt = null)))
    }

    @Test fun errorsAreExplainedAndAuthenticationIsSingledOut() {
        assertEquals(PriceError("Connectez-vous pour comparer les prix", needsSignIn = true), describePriceError(RemoteError.Unauthorized))
        assertTrue(describePriceError(RemoteError.Network(null)).message.contains("Connexion"))
        assertEquals("Données invalides", describePriceError(RemoteError.Invalid("Données invalides")).message)
        assertFalse(describePriceError(RemoteError.Server(503)).needsSignIn)
        assertTrue(describePriceError(RemoteError.NotFound).message.contains("rechoisissez"))
    }

    @Test fun townLabelsDistinguishHomonyms() {
        assertEquals("Sainte-Eulalie (33560) · Gironde", placeLabel("Sainte-Eulalie", "33560", "Gironde", "Nouvelle-Aquitaine"))
        assertEquals("Sainte-Eulalie (07510) · Ardèche", placeLabel(" Sainte-Eulalie ", "07510", null, "Ardèche"))
        assertEquals("Paris", placeLabel("Paris", null, "Paris", null))
        assertEquals("Lyon (69001) · Rhône", placeLabel("Lyon", "69001", "Rhône", null))
        assertNull(placeLabel(null, "33560", "Gironde", null))
        assertNull(placeLabel("  ", "33560", null, null))
    }
}
