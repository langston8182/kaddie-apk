package com.kaddie.app

import com.kaddie.app.data.price.CompareResponseDto
import com.kaddie.app.data.price.SelectedStoresRepository
import com.kaddie.app.data.price.StoresResponseDto
import com.kaddie.app.data.price.StringPreference
import com.kaddie.app.data.price.toDomain
import com.kaddie.app.data.remote.KaddieApiFactory
import com.kaddie.app.data.remote.RemoteError
import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.model.MeasureUnit
import com.kaddie.app.domain.price.CompareListUseCase
import com.kaddie.app.domain.price.ItemPriceOutcome
import com.kaddie.app.domain.price.ListPriceItem
import com.kaddie.app.domain.price.MatchLevel
import com.kaddie.app.domain.price.NormalizedPrice
import com.kaddie.app.domain.price.OfferPromotion
import com.kaddie.app.domain.price.OfferSelection
import com.kaddie.app.domain.price.PriceComparison
import com.kaddie.app.domain.price.PriceEstimator
import com.kaddie.app.domain.price.PriceMeasure
import com.kaddie.app.domain.price.PriceOffer
import com.kaddie.app.domain.price.PriceRemoteDataSource
import com.kaddie.app.domain.price.PriceStore
import com.kaddie.app.domain.price.PromotionReason
import com.kaddie.app.domain.price.QualityFlag
import com.kaddie.app.domain.price.SourceStatus
import com.kaddie.app.domain.price.StoreSearchResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

private fun resource(name: String): String =
    requireNotNull(PriceContractTests::class.java.classLoader!!.getResource("komparo/$name")) { "ressource $name" }.readText()

private fun offer(
    id: String,
    storeId: String = "s1",
    value: Double? = 10.0,
    measure: PriceMeasure = PriceMeasure.PER_KG,
    match: MatchLevel = MatchLevel.EQUIVALENT,
    price: Double = 5.0,
    flags: Set<QualityFlag> = emptySet(),
) = PriceOffer(
    id = id, storeId = storeId, name = "Produit $id", brand = null, quantity = 500.0, quantityUnit = "g",
    regularPrice = price, effectivePrice = price, normalized = value?.let { NormalizedPrice(it, measure) },
    match = match, matchReason = null, promotions = emptyList(), sourceName = "Source", sourceUrl = null,
    observedAt = "2026-12-01", validTo = null, flags = flags,
)

private fun comparison(vararg offers: PriceOffer) =
    PriceComparison("search-1", "beurre", null, offers.toList(), null, null, emptyList(), false)

/** Contrat avec l'API Komparo : réponses réelles produites par le code de komparo-api (sources réelles, 2026-12-01). */
class PriceContractTests {
    private val json = KaddieApiFactory.json

    @Test fun parsesTheStoreSearchOfSainteEulalie() {
        val result = json.decodeFromString<StoresResponseDto>(resource("stores-sainte-eulalie.json"))
        val store = result.stores.single().toDomain()
        assertEquals("leclerc-n13637594948", store.id)
        assertEquals("E.Leclerc", store.chainLabel)
        assertEquals("Sainte-Eulalie", store.city)
        assertEquals(0.07, store.distanceKm!!, 0.0001)
        assertEquals("E.Leclerc", store.displayName)
        assertFalse(result.truncated)
    }

    @Test fun parsesTheProspectusComparisonForButter() {
        val c = json.decodeFromString<CompareResponseDto>(resource("compare-beurre-sainte-eulalie.json")).toDomain()
        assertEquals("beurre doux", c.query)
        assertEquals("Beurre", c.categoryLabel)
        assertTrue(c.partial)
        assertEquals(SourceStatus.UNAVAILABLE, c.sources.single { it.collector == "leclerc-drive" }.status)
        assertEquals(SourceStatus.OK, c.sources.single { it.collector == "leclerc-prospectus" }.status)

        val butter = c.offers.first { it.name == "Beurre moulé doux 82% Mat. Gr." }
        assertEquals("leclerc-n13637594948", butter.storeId)
        assertEquals(2.89, butter.regularPrice, 0.0)
        assertEquals(2.89, butter.effectivePrice, 0.0)
        assertEquals(NormalizedPrice(12.84, PriceMeasure.PER_KG), butter.normalized)
        assertEquals(MatchLevel.EQUIVALENT, butter.match)
        assertEquals("2026-12-05", butter.validTo)
        assertEquals("https://nos-catalogues-promos-v2.e.leclerc/catalog/26G125G/0533", butter.sourceUrl)
        assertTrue(butter.sourceName.startsWith("Prospectus E.Leclerc"))
        // L'offre « par 2 » est signalée mais jamais comprise dans le prix.
        val promotion = butter.promotions.single()
        assertFalse(promotion.applied)
        assertEquals(PromotionReason.CONDITIONAL, promotion.reason)
        assertEquals(c.cheapestOfferId, OfferSelection.cheapest(c.offers)?.id)
    }

    @Test fun theAppAgreesWithTheApiOnTheCheapestOffer() {
        val c = json.decodeFromString<CompareResponseDto>(resource("compare-steak-clichy.json")).toDomain()
        assertTrue(c.offers.size > 20)
        assertEquals(PriceMeasure.PER_KG, OfferSelection.dominantMeasure(c.offers))
        assertEquals(c.cheapestOfferId, OfferSelection.cheapest(c.offers)?.id)
        // Les relevés anciens sont marqués, le prix reste affiché avec sa date.
        assertTrue(c.offers.any { it.isStale })
        val byStore = OfferSelection.cheapestByStore(c.offers)
        assertTrue(byStore.keys.all { storeId -> c.offers.any { it.storeId == storeId } })
        assertTrue(byStore.values.all { it.match.isComparable })
    }

    @Test fun readsTheNumberOfItemsOfALot() {
        // Cas réel : « Kiwi jaune », lot de 3 à 0,55 € la pièce (prospectus E.Leclerc Sainte-Eulalie).
        val dto = json.decodeFromString<CompareResponseDto>(
            """{"results":[{"resultId":"kiwi","storeId":"s","name":"Kiwi jaune","quantity":3,"unit":"unit","packCount":3,
            "price":{"regular":1.65,"effective":1.65,"normalized":{"value":0.55,"measure":"PER_UNIT","label":"EUR/unité"}},
            "match":{"level":"EQUIVALENT"}},{"resultId":"seul","storeId":"s","name":"Pomme","quantity":150,"unit":"g","packCount":1,
            "price":{"regular":0.5,"effective":0.5},"match":{"level":"EQUIVALENT"}}]}""",
        )
        val offers = dto.toDomain().offers
        assertEquals(3, offers[0].packCount)
        assertEquals(NormalizedPrice(0.55, PriceMeasure.PER_UNIT), offers[0].normalized)
        assertNull("un seul élément n'est pas un lot", offers[1].packCount)
    }

    @Test fun ignoresUnknownFieldsAndToleratesMissingOptionalOnes() {
        val dto = json.decodeFromString<CompareResponseDto>(
            """{"searchId":"x","nouveauChamp":1,"results":[{"resultId":"r","storeId":"s","name":"N","price":{"regular":1.5,"effective":1.5},"match":{"level":"SIMILAR"},"extra":true}]}""",
        )
        val offer = dto.toDomain().offers.single()
        assertNull(offer.normalized)
        assertNull(offer.brand)
        assertEquals(MatchLevel.SIMILAR, offer.match)
        assertTrue(offer.promotions.isEmpty())
        assertEquals(MatchLevel.NOT_COMPARABLE, MatchLevel.fromCode("INCONNU"))
    }
}

class PriceEstimatorTests {
    private fun estimate(measure: PriceMeasure, value: Double, quantity: Double, unit: MeasureUnit) =
        PriceEstimator.estimate(offer("o", value = value, measure = measure), quantity, unit)

    @Test fun massUsesThePricePerKilo() {
        assertEquals(6.42, estimate(PriceMeasure.PER_KG, 12.84, 500.0, MeasureUnit.G)!!, 0.0)
        assertEquals(25.68, estimate(PriceMeasure.PER_KG, 12.84, 2.0, MeasureUnit.KG)!!, 0.0)
    }

    @Test fun volumeUsesThePricePerLiter() {
        assertEquals(4.05, estimate(PriceMeasure.PER_L, 1.35, 3.0, MeasureUnit.L)!!, 0.0)
        assertEquals(0.68, estimate(PriceMeasure.PER_L, 1.35, 500.0, MeasureUnit.ML)!!, 0.0)
    }

    @Test fun piecesUseThePricePerUnit() {
        assertEquals(1.5, estimate(PriceMeasure.PER_UNIT, 0.25, 6.0, MeasureUnit.PIECE)!!, 0.0)
    }

    @Test fun anIndivisibleLotOfPiecesIsBoughtInWholeLots() {
        // Cas réel : kiwi jaune, lot de 3 à 1,65 € (0,55 € la pièce).
        val kiwi = offer("kiwi", value = 0.55, measure = PriceMeasure.PER_UNIT, price = 1.65).copy(quantity = 3.0, quantityUnit = "unit", packCount = 3)
        fun lots(wanted: Double) = PriceEstimator.lotsNeeded(kiwi, wanted, MeasureUnit.PIECE)
        assertEquals(1, lots(1.0))
        assertEquals(1, lots(3.0))
        assertEquals(2, lots(4.0))
        assertEquals(1.65, PriceEstimator.estimate(kiwi, 1.0, MeasureUnit.PIECE)!!, 0.0)
        assertEquals(3.3, PriceEstimator.estimate(kiwi, 4.0, MeasureUnit.PIECE)!!, 0.0)
        // Hors pièces, ou hors lot : pas de comptage en lots.
        assertNull(PriceEstimator.lotsNeeded(kiwi, 1.0, MeasureUnit.KG))
        assertNull(PriceEstimator.lotsNeeded(kiwi.copy(packCount = null), 1.0, MeasureUnit.PIECE))
        assertEquals(0.55, PriceEstimator.estimate(kiwi.copy(packCount = null), 1.0, MeasureUnit.PIECE)!!, 0.0)
    }

    @Test fun incompatibleUnitsGiveNoEstimateInsteadOfAGuess() {
        assertNull(estimate(PriceMeasure.PER_KG, 12.84, 2.0, MeasureUnit.PACK))
        assertNull(estimate(PriceMeasure.PER_KG, 12.84, 1.0, MeasureUnit.L))
        assertNull(estimate(PriceMeasure.PER_L, 1.35, 1.0, MeasureUnit.BOTTLE))
        assertNull(estimate(PriceMeasure.PER_UNIT, 0.25, 1.0, MeasureUnit.KG))
        assertNull(PriceEstimator.estimate(offer("o", value = null), 1.0, MeasureUnit.KG))
        assertNull(PriceEstimator.estimate(offer("o"), 0.0, MeasureUnit.KG))
    }
}

class OfferSelectionTests {
    @Test fun picksTheLowestNormalizedPriceAmongComparableOffers() {
        val offers = listOf(offer("a", value = 15.0), offer("b", value = 12.0), offer("c", value = 9.0, match = MatchLevel.SIMILAR))
        assertEquals("b", OfferSelection.cheapest(offers)?.id)
    }

    @Test fun neverMixesMeasuresAndUsesTheMostRepresentedOne() {
        val offers = listOf(
            offer("kg1", value = 20.0), offer("kg2", value = 18.0),
            offer("unit", value = 0.2, measure = PriceMeasure.PER_UNIT),
        )
        assertEquals(PriceMeasure.PER_KG, OfferSelection.dominantMeasure(offers))
        assertEquals("kg2", OfferSelection.cheapest(offers)?.id)
    }

    @Test fun ignoresDoubtfulDataAndOffersWithoutNormalizedPrice() {
        val offers = listOf(
            offer("doubtful", value = 0.04, flags = setOf(QualityFlag.IMPLAUSIBLE_UNIT_PRICE)),
            offer("noprice", value = null),
            offer("ok", value = 9.0),
        )
        assertEquals("ok", OfferSelection.cheapest(offers)?.id)
        assertNull(OfferSelection.cheapest(listOf(offers[0], offers[1])))
        assertNull(OfferSelection.dominantMeasure(emptyList()))
    }

    @Test fun breaksTiesByPackagePriceThenId() {
        val offers = listOf(offer("z", value = 10.0, price = 4.0), offer("a", value = 10.0, price = 5.0), offer("b", value = 10.0, price = 4.0))
        assertEquals("b", OfferSelection.cheapest(offers)?.id)
    }

    @Test fun bestOfferPerStoreUsesTheDominantMeasureOfAllStores() {
        val offers = listOf(
            offer("a1", "A", 12.0), offer("a2", "A", 11.0),
            offer("b1", "B", 14.0),
            offer("c1", "C", 3.0, match = MatchLevel.SIMILAR),
            offer("d1", "D", 0.3, measure = PriceMeasure.PER_UNIT),
        )
        val byStore = OfferSelection.cheapestByStore(offers)
        assertEquals(setOf("A", "B"), byStore.keys)
        assertEquals("a2", byStore["A"]?.id)
        assertEquals(1, OfferSelection.similarCount(offers, "C"))
    }
}

class PromotionAndPriceTests {
    @Test fun anOfferWithADiscountIsFlagged() {
        val discounted = offer("a", price = 3.0).copy(regularPrice = 4.0)
        assertTrue(discounted.hasDiscount)
        assertFalse(offer("b").hasDiscount)
        val promotion = OfferPromotion("Carte", false, PromotionReason.LOYALTY_REQUIRED)
        assertEquals("Réservée aux détenteurs de la carte du magasin", promotion.reason?.explanation)
    }

    @Test fun storeDisplayNameAvoidsRepeatingTheChain() {
        assertEquals("E.Leclerc", PriceStore("1", "E.Leclerc", "E.Leclerc", null).displayName)
        assertEquals("Carrefour · Carrefour Market", PriceStore("2", "Carrefour", "Carrefour Market", null).displayName)
    }
}

private class FakePriceRemote(
    private val delayMs: Long = 0,
    private val respond: (String) -> RemoteResult<PriceComparison>,
) : PriceRemoteDataSource {
    val calls = AtomicInteger()
    private val running = AtomicInteger()
    val maxParallel = AtomicInteger()

    override suspend fun findStores(latitude: Double, longitude: Double, radiusKm: Double): RemoteResult<StoreSearchResult> =
        RemoteResult.Success(StoreSearchResult(emptyList(), false, emptyList()))

    override suspend fun compare(query: String, storeIds: List<String>, forceRefresh: Boolean): RemoteResult<PriceComparison> {
        calls.incrementAndGet()
        maxParallel.accumulateAndGet(running.incrementAndGet()) { a, b -> maxOf(a, b) }
        try {
            delay(delayMs)
            return respond(query)
        } finally {
            running.decrementAndGet()
        }
    }
}

class CompareListUseCaseTests {
    private fun items(n: Int) = (1..n).map { ListPriceItem("i$it", "produit $it", 1.0, MeasureUnit.KG) }

    @Test fun comparesEveryItemWithBoundedParallelism() = runBlocking {
        val remote = FakePriceRemote(delayMs = 30) { RemoteResult.Success(comparison(offer("o-$it"))) }
        val outcomes = java.util.concurrent.ConcurrentHashMap<String, ItemPriceOutcome>()
        CompareListUseCase(remote, parallelism = 3).run(items(10), listOf("s1")) { item, outcome -> outcomes[item.id] = outcome }
        assertEquals(10, outcomes.size)
        assertTrue(outcomes.values.all { it is ItemPriceOutcome.Done })
        assertEquals(10, remote.calls.get())
        assertTrue("au plus 3 appels simultanés, observé ${remote.maxParallel.get()}", remote.maxParallel.get() <= 3)
        assertTrue(remote.maxParallel.get() > 1)
    }

    @Test fun aFailingItemDoesNotStopTheOthers() = runBlocking {
        val remote = FakePriceRemote {
            if (it == "produit 2") RemoteResult.Failure(RemoteError.Server(503)) else RemoteResult.Success(comparison(offer(it)))
        }
        val outcomes = java.util.concurrent.ConcurrentHashMap<String, ItemPriceOutcome>()
        CompareListUseCase(remote).run(items(4), listOf("s1")) { item, outcome -> outcomes[item.id] = outcome }
        assertEquals(ItemPriceOutcome.Failed(RemoteError.Server(503)), outcomes["i2"])
        assertEquals(3, outcomes.values.count { it is ItemPriceOutcome.Done })
    }

    @Test fun anAuthenticationFailureStopsTheRemainingCalls() = runBlocking {
        val remote = FakePriceRemote { RemoteResult.Failure(RemoteError.Unauthorized) }
        val outcomes = java.util.concurrent.ConcurrentHashMap<String, ItemPriceOutcome>()
        CompareListUseCase(remote, parallelism = 1).run(items(5), listOf("s1")) { item, outcome -> outcomes[item.id] = outcome }
        assertEquals(1, remote.calls.get())
        assertEquals(ItemPriceOutcome.Failed(RemoteError.Unauthorized), outcomes["i1"])
        assertEquals(4, outcomes.values.count { it == ItemPriceOutcome.Skipped })
    }

    @Test fun nothingToCompareMakesNoCall() = runBlocking {
        val remote = FakePriceRemote { RemoteResult.Success(comparison()) }
        CompareListUseCase(remote).run(emptyList(), listOf("s1")) { _, _ -> error("inattendu") }
        assertEquals(0, remote.calls.get())
    }
}

private class MemoryPreference(var value: String? = null) : StringPreference {
    override fun read() = value
    override fun write(value: String) { this.value = value }
}

class SelectedStoresRepositoryTests {
    private fun store(n: Int) = PriceStore("leclerc-n$n", "E.Leclerc", "E.Leclerc $n", "Ville $n", distanceKm = 1.5)

    @Test fun startsEmptyAndTogglesStores() {
        val repo = SelectedStoresRepository(MemoryPreference())
        assertTrue(repo.stores.value.isEmpty())
        assertTrue(repo.toggle(store(1)))
        assertTrue(repo.isSelected("leclerc-n1"))
        assertTrue(repo.toggle(store(1)))
        assertFalse(repo.isSelected("leclerc-n1"))
    }

    @Test fun survivesARestartWithoutKeepingTheDistance() {
        val storage = MemoryPreference()
        SelectedStoresRepository(storage).apply { toggle(store(1)); toggle(store(2)) }
        val restored = SelectedStoresRepository(storage).stores.value
        assertEquals(listOf("leclerc-n1", "leclerc-n2"), restored.map { it.id })
        assertEquals("Ville 2", restored[1].city)
        assertNull(restored[0].distanceKm)
    }

    @Test fun refusesMoreStoresThanOneComparisonAccepts() {
        val repo = SelectedStoresRepository(MemoryPreference())
        (1..SelectedStoresRepository.MAX_STORES).forEach { assertTrue(repo.toggle(store(it))) }
        assertFalse(repo.toggle(store(99)))
        assertEquals(SelectedStoresRepository.MAX_STORES, repo.stores.value.size)
        repo.remove("leclerc-n1")
        assertTrue(repo.toggle(store(99)))
    }

    @Test fun corruptedStorageIsIgnored() {
        assertTrue(SelectedStoresRepository(MemoryPreference("{pas du json")).stores.value.isEmpty())
        assertNotNull(SelectedStoresRepository(MemoryPreference("[]")).stores)
    }
}
