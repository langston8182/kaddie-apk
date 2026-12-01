package com.kaddie.app

import com.kaddie.app.data.location.DeviceLocationProvider
import com.kaddie.app.data.location.LocationResult
import com.kaddie.app.data.price.SelectedStoresRepository
import com.kaddie.app.data.price.StringPreference
import com.kaddie.app.data.remote.RemoteError
import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.model.MeasureUnit
import com.kaddie.app.domain.model.ShoppingItem
import com.kaddie.app.domain.price.CompareListUseCase
import com.kaddie.app.domain.price.GeoPlace
import com.kaddie.app.domain.price.ItemPriceOutcome
import com.kaddie.app.domain.price.MatchLevel
import com.kaddie.app.domain.price.NormalizedPrice
import com.kaddie.app.domain.price.PlaceGeocoder
import com.kaddie.app.domain.price.PlaceSearchResult
import com.kaddie.app.domain.price.PriceComparison
import com.kaddie.app.domain.price.PriceMeasure
import com.kaddie.app.domain.price.PriceOffer
import com.kaddie.app.domain.price.PriceRemoteDataSource
import com.kaddie.app.domain.price.PriceStore
import com.kaddie.app.domain.price.StoreSearchResult
import com.kaddie.app.domain.repository.ShoppingListRepository
import com.kaddie.app.ui.prices.ItemPricesState
import com.kaddie.app.ui.prices.ItemPricesViewModel
import com.kaddie.app.ui.prices.ListPricesViewModel
import com.kaddie.app.ui.prices.PlaceSearchState
import com.kaddie.app.ui.prices.StoreSearchState
import com.kaddie.app.ui.prices.StoresViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class MemoryStorage(var value: String? = null) : StringPreference {
    override fun read() = value
    override fun write(value: String) { this.value = value }
}

private class RecordingRemote(
    var stores: RemoteResult<StoreSearchResult> = RemoteResult.Success(StoreSearchResult(emptyList(), false, emptyList())),
    var compare: (String) -> RemoteResult<PriceComparison> = { RemoteResult.Success(comparisonFor(it)) },
) : PriceRemoteDataSource {
    val queries = java.util.Collections.synchronizedList(mutableListOf<Triple<String, List<String>, Boolean>>())
    val searches = mutableListOf<Triple<Double, Double, Double>>()

    override suspend fun findStores(latitude: Double, longitude: Double, radiusKm: Double): RemoteResult<StoreSearchResult> {
        searches += Triple(latitude, longitude, radiusKm)
        return stores
    }

    override suspend fun compare(query: String, storeIds: List<String>, forceRefresh: Boolean): RemoteResult<PriceComparison> {
        queries += Triple(query, storeIds, forceRefresh)
        return compare(query)
    }
}

private fun comparisonFor(query: String) = PriceComparison(
    "s-$query", query, null,
    listOf(
        PriceOffer(
            "o-$query", "leclerc-n1", "Produit $query", null, 500.0, "g", 5.0, 5.0, NormalizedPrice(10.0, PriceMeasure.PER_KG),
            MatchLevel.EQUIVALENT, null, emptyList(), "Source", null, "2026-12-01", null, emptySet(),
        ),
    ),
    "o-$query", null, emptyList(), false,
)

private class FixedLocation(private val result: LocationResult) : DeviceLocationProvider {
    override suspend fun currentLocation() = result
}

private class FakeGeocoder(var result: PlaceSearchResult = PlaceSearchResult.NotFound) : PlaceGeocoder {
    val queries = mutableListOf<String>()
    override suspend fun find(query: String): PlaceSearchResult {
        queries += query
        return result
    }
}

private val STORE = PriceStore("leclerc-n1", "E.Leclerc", "E.Leclerc", "Sainte-Eulalie", 0.07)

private fun item(id: String, name: String, purchased: Boolean = false, quantity: Double = 2.0, bought: Double = 0.0) =
    ShoppingItem(id, "list-1", "p-$id", name, quantity, MeasureUnit.KG, bought, purchased, "", 0, 0)

private class ItemsRepository(private val items: List<ShoppingItem>) : ShoppingListRepository by FakeShoppingRepository() {
    override fun observeItems(listId: String): Flow<List<ShoppingItem>> = flowOf(items)
}

@OptIn(ExperimentalCoroutinesApi::class)
abstract class MainDispatcherTest {
    @Before fun installDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun removeDispatcher() = Dispatchers.resetMain()
}

class StoresViewModelTests : MainDispatcherTest() {
    private fun viewModel(
        remote: RecordingRemote,
        location: LocationResult,
        selected: SelectedStoresRepository = SelectedStoresRepository(MemoryStorage()),
        geocoder: FakeGeocoder = FakeGeocoder(),
    ) = StoresViewModel(selected, remote, FixedLocation(location), geocoder)

    @Test fun searchesAroundThePositionWithTheChosenRadius() = runBlocking {
        val remote = RecordingRemote(stores = RemoteResult.Success(StoreSearchResult(listOf(STORE), truncated = true, warnings = listOf("Zone partielle"))))
        val vm = viewModel(remote, LocationResult.Found(44.9054, -0.4904))
        vm.setRadius(10)
        vm.searchAround()
        val found = vm.search.value as StoreSearchState.Found
        assertEquals(listOf(STORE), found.stores)
        assertTrue(found.truncated)
        assertEquals(listOf("Zone partielle"), found.warnings)
        assertEquals(Triple(44.9054, -0.4904, 10.0), remote.searches.single())
    }

    @Test fun explainsWhyThePositionIsMissing() {
        val remote = RecordingRemote()
        val denied = viewModel(remote, LocationResult.NoPermission).apply { searchAround() }
        assertTrue((denied.search.value as StoreSearchState.Failed).error.message.contains("Autorisez la position"))
        val off = viewModel(remote, LocationResult.Unavailable).apply { searchAround() }
        assertTrue((off.search.value as StoreSearchState.Failed).error.message.contains("localisation"))
        assertTrue("aucune position, aucun appel", remote.searches.isEmpty())
        denied.onPermissionDenied()
        assertTrue((denied.search.value as StoreSearchState.Failed).error.message.contains("Sans la position"))
    }

    @Test fun reportsApiFailuresAndAsksToSignInWhenNeeded() {
        val remote = RecordingRemote(stores = RemoteResult.Failure(RemoteError.Unauthorized))
        val vm = viewModel(remote, LocationResult.Found(1.0, 1.0)).apply { searchAround() }
        assertTrue((vm.search.value as StoreSearchState.Failed).error.needsSignIn)
        remote.stores = RemoteResult.Failure(RemoteError.Server(503))
        vm.searchAround()
        assertFalse((vm.search.value as StoreSearchState.Failed).error.needsSignIn)
    }

    private val sainteEulalie = GeoPlace("Sainte-Eulalie (33560) · Gironde", 44.9066, -0.4903)
    private val withStore = { RecordingRemote(stores = RemoteResult.Success(StoreSearchResult(listOf(STORE), false, emptyList()))) }

    @Test fun aSingleMatchingTownSearchesStoresAroundItDirectly() {
        val remote = withStore()
        val geocoder = FakeGeocoder(PlaceSearchResult.Found(listOf(sainteEulalie)))
        val vm = viewModel(remote, LocationResult.Unavailable, geocoder = geocoder)
        vm.setRadius(10)
        vm.searchCity("  Sainte-Eulalie ")
        assertEquals(listOf("Sainte-Eulalie"), geocoder.queries)
        assertEquals(Triple(44.9066, -0.4903, 10.0), remote.searches.single())
        val found = vm.search.value as StoreSearchState.Found
        assertEquals("Sainte-Eulalie (33560) · Gironde", found.around)
        assertEquals(listOf(STORE), found.stores)
        assertEquals(PlaceSearchState.Idle, vm.place.value)
    }

    @Test fun severalTownsOfTheSameNameLetTheUserChoose() {
        val remote = withStore()
        val other = GeoPlace("Sainte-Eulalie (07510) · Ardèche", 44.7, 4.2)
        val vm = viewModel(remote, LocationResult.Unavailable, geocoder = FakeGeocoder(PlaceSearchResult.Found(listOf(sainteEulalie, other))))
        vm.searchCity("Sainte-Eulalie")
        assertEquals(listOf(sainteEulalie, other), (vm.place.value as PlaceSearchState.Choose).places)
        assertTrue("aucun appel avant le choix", remote.searches.isEmpty())
        vm.choosePlace(other)
        assertEquals(Triple(44.7, 4.2, 5.0), remote.searches.single())
        assertEquals(other.label, (vm.search.value as StoreSearchState.Found).around)
        assertEquals(PlaceSearchState.Idle, vm.place.value)
    }

    @Test fun explainsAnUnknownTownAnUnavailableServiceAndATooShortQuery() {
        val remote = withStore()
        val geocoder = FakeGeocoder(PlaceSearchResult.NotFound)
        val vm = viewModel(remote, LocationResult.Unavailable, geocoder = geocoder)
        vm.searchCity("Zzzzz")
        assertTrue((vm.place.value as PlaceSearchState.Failed).message.contains("Aucune commune trouvée pour « Zzzzz »"))
        geocoder.result = PlaceSearchResult.Unavailable
        vm.searchCity("Bordeaux")
        assertTrue((vm.place.value as PlaceSearchState.Failed).message.contains("indisponible"))
        geocoder.queries.clear()
        vm.searchCity(" b ")
        assertTrue((vm.place.value as PlaceSearchState.Failed).message.contains("Saisissez"))
        assertTrue("requête trop courte : le géocodeur n'est pas appelé", geocoder.queries.isEmpty())
        assertTrue(remote.searches.isEmpty())
    }

    @Test fun searchingAroundMeClearsTheTownSuggestions() {
        val vm = viewModel(withStore(), LocationResult.Found(1.0, 1.0), geocoder = FakeGeocoder(PlaceSearchResult.Found(listOf(sainteEulalie, sainteEulalie.copy(label = "Autre")))))
        vm.searchCity("Sainte")
        assertTrue(vm.place.value is PlaceSearchState.Choose)
        vm.searchAround()
        assertEquals(PlaceSearchState.Idle, vm.place.value)
        assertEquals(null, (vm.search.value as StoreSearchState.Found).around)
    }

    @Test fun selectsAndRemovesStoresAndWarnsAtTheLimit() = runBlocking {
        val selected = SelectedStoresRepository(MemoryStorage())
        val vm = viewModel(RecordingRemote(), LocationResult.Unavailable, selected)
        vm.toggle(STORE)
        assertEquals(listOf(STORE.id), vm.selectedStores.value.map { it.id })
        vm.remove(STORE.id)
        assertTrue(vm.selectedStores.value.isEmpty())
        (1..SelectedStoresRepository.MAX_STORES).forEach { vm.toggle(STORE.copy(id = "leclerc-n$it")) }
        vm.toggle(STORE.copy(id = "leclerc-n99"))
        assertEquals("10 magasins au maximum", withTimeout(2000) { vm.messageFlow.first() })
    }
}

class ItemPricesViewModelTests : MainDispatcherTest() {
    private fun stores(vararg selected: PriceStore) = SelectedStoresRepository(MemoryStorage()).apply { selected.forEach { toggle(it) } }

    @Test fun askToChooseStoresFirst() {
        val vm = ItemPricesViewModel("beurre", 1.0, MeasureUnit.KG, stores(), RecordingRemote())
        assertEquals(ItemPricesState.NoStores, vm.state.value)
    }

    @Test fun comparesTheProductInTheChosenStoresAtOpening() {
        val remote = RecordingRemote()
        val vm = ItemPricesViewModel("  beurre doux ", 500.0, MeasureUnit.G, stores(STORE), remote)
        assertEquals(Triple("beurre doux", listOf("leclerc-n1"), false), remote.queries.single())
        assertEquals("o-beurre doux", (vm.state.value as ItemPricesState.Loaded).comparison.offers.single().id)
    }

    @Test fun refreshForcesTheSourcesToBeReread() {
        val remote = RecordingRemote()
        val vm = ItemPricesViewModel("lait", null, null, stores(STORE), remote)
        vm.search(force = true)
        assertEquals(listOf(false, true), remote.queries.map { it.third })
    }

    @Test fun rejectsAQueryThatIsTooShort() {
        val remote = RecordingRemote()
        val vm = ItemPricesViewModel("l", null, null, stores(STORE), remote)
        assertTrue((vm.state.value as ItemPricesState.Failed).error.message.contains("au moins"))
        assertTrue(remote.queries.isEmpty())
        vm.onQueryChange("lait")
        vm.search()
        assertTrue(vm.state.value is ItemPricesState.Loaded)
    }

    @Test fun surfacesAuthenticationAndNetworkProblems() {
        val remote = RecordingRemote(compare = { RemoteResult.Failure(RemoteError.Unauthorized) })
        val vm = ItemPricesViewModel("lait", null, null, stores(STORE), remote)
        assertTrue((vm.state.value as ItemPricesState.Failed).error.needsSignIn)
        remote.compare = { RemoteResult.Failure(RemoteError.Network(null)) }
        vm.search()
        assertTrue((vm.state.value as ItemPricesState.Failed).error.message.contains("Connexion"))
    }
}

class ListPricesViewModelTests : MainDispatcherTest() {
    private fun stores(vararg selected: PriceStore) = SelectedStoresRepository(MemoryStorage()).apply { selected.forEach { toggle(it) } }

    @Test fun asksToChooseStoresFirst() {
        val vm = ListPricesViewModel("list-1", ItemsRepository(listOf(item("a", "beurre"))), stores(), CompareListUseCase(RecordingRemote()))
        assertTrue(vm.state.value.noStores)
        assertFalse(vm.state.value.loadingItems)
    }

    @Test fun comparesOnlyWhatIsLeftToBuyUsingTheRemainingQuantity() = runBlocking {
        val remote = RecordingRemote()
        val repository = ItemsRepository(
            listOf(item("a", "beurre doux"), item("b", "lait", purchased = true), item("c", "farine", quantity = 2.0, bought = 0.5)),
        )
        val vm = ListPricesViewModel("list-1", repository, stores(STORE), CompareListUseCase(remote))
        val state = withTimeout(5000) { vm.state.first { it.finished } }
        assertEquals(listOf("beurre doux", "farine"), state.rows.map { it.item.name })
        assertEquals(1.5, state.rows.single { it.item.id == "c" }.item.quantity, 0.0)
        assertTrue(state.rows.all { it.outcome is ItemPriceOutcome.Done })
        assertEquals(setOf("beurre doux", "farine"), remote.queries.map { it.first }.toSet())
        assertEquals(0, state.notCompared)
        assertFalse(state.needsSignIn)
    }

    @Test fun capsTheNumberOfProductsCompared() = runBlocking {
        val many = (1..CompareListUseCase.MAX_ITEMS + 5).map { item("i$it", "produit $it") }
        val remote = RecordingRemote()
        val vm = ListPricesViewModel("list-1", ItemsRepository(many), stores(STORE), CompareListUseCase(remote))
        val state = withTimeout(5000) { vm.state.first { it.finished } }
        assertEquals(CompareListUseCase.MAX_ITEMS, state.rows.size)
        assertEquals(5, state.notCompared)
        assertEquals(CompareListUseCase.MAX_ITEMS, remote.queries.size)
    }

    @Test fun anExpiredSessionAsksToSignIn() = runBlocking {
        val remote = RecordingRemote(compare = { RemoteResult.Failure(RemoteError.Unauthorized) })
        val vm = ListPricesViewModel("list-1", ItemsRepository(listOf(item("a", "beurre"), item("b", "lait"))), stores(STORE), CompareListUseCase(remote, parallelism = 1))
        val state = withTimeout(5000) { vm.state.first { it.finished } }
        assertTrue(state.needsSignIn)
        assertEquals(1, remote.queries.size)
    }

    @Test fun anEmptyListHasNothingToCompare() {
        val remote = RecordingRemote()
        val vm = ListPricesViewModel("list-1", ItemsRepository(emptyList()), stores(STORE), CompareListUseCase(remote))
        assertTrue(vm.state.value.rows.isEmpty())
        assertFalse(vm.state.value.running)
        assertTrue(remote.queries.isEmpty())
    }
}
