package com.kaddie.app

import android.content.Intent
import com.kaddie.app.data.auth.AuthRepository
import com.kaddie.app.data.auth.User
import com.kaddie.app.data.price.KomparoApiFactory
import com.kaddie.app.data.price.SelectedStoresRepository
import com.kaddie.app.data.price.StringPreference
import com.kaddie.app.data.receipt.fitWithin
import com.kaddie.app.data.receipt.sampleSizeFor
import com.kaddie.app.data.remote.RemoteError
import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.price.PriceStore
import com.kaddie.app.domain.receipt.ReceiptAnalysis
import com.kaddie.app.domain.receipt.ReceiptDocument
import com.kaddie.app.domain.receipt.ReceiptDocumentResult
import com.kaddie.app.domain.receipt.ReceiptDocumentSource
import com.kaddie.app.domain.receipt.ReceiptDraft
import com.kaddie.app.domain.receipt.ReceiptLine
import com.kaddie.app.domain.receipt.ReceiptRemoteDataSource
import com.kaddie.app.domain.receipt.SavedReceipt
import com.kaddie.app.domain.receipt.suggestStore
import com.kaddie.app.ui.receipts.DraftResult
import com.kaddie.app.ui.receipts.EditableLine
import com.kaddie.app.ui.receipts.LineSummary
import com.kaddie.app.ui.receipts.lineSummary
import com.kaddie.app.ui.receipts.ReceiptScanViewModel
import com.kaddie.app.ui.receipts.ReceiptsState
import com.kaddie.app.ui.receipts.ReceiptsViewModel
import com.kaddie.app.ui.receipts.ReviewState
import com.kaddie.app.ui.receipts.ScanState
import com.kaddie.app.ui.receipts.buildDraft
import com.kaddie.app.ui.receipts.describeReceiptError
import com.kaddie.app.ui.receipts.parseDecimal
import com.kaddie.app.ui.receipts.reviewFrom
import com.kaddie.app.ui.receipts.sumOfIncluded
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

private fun fixture(name: String): String =
    requireNotNull(ReceiptRemoteTests::class.java.classLoader!!.getResource("komparo/$name")).readText()

private class Auth : AuthRepository {
    override val currentUser: StateFlow<User?> = MutableStateFlow(null)
    override suspend fun accessToken() = "tok-1"
    override suspend fun refreshAccessToken(failedToken: String?): String? = null
    override fun createSignInIntent(): Intent = error("unused")
    override suspend fun completeSignIn(data: Intent?): Result<User> = error("unused")
    override suspend fun signOut() = Unit
    override fun createSignOutIntent(): Intent = error("unused")
}

private class Memory : StringPreference {
    var value: String? = null
    override fun read() = value
    override fun write(value: String) { this.value = value }
}

private val LECLERC = PriceStore("leclerc-n1", "E.Leclerc", "E.Leclerc", "Sainte-Eulalie")
private val LECLERC_CLICHY = PriceStore("leclerc-w2", "E.Leclerc", "E.Leclerc", "Clichy")
private val CARREFOUR = PriceStore("carrefour-n3", "Carrefour", "Carrefour Market", "Paris")

class ReceiptRemoteTests {
    private val server = MockWebServer()
    private lateinit var remote: ReceiptRemoteDataSource

    @Before fun setUp() {
        server.start()
        remote = KomparoApiFactory.createReceipts(server.url("/v1/").toString(), Auth())
    }

    @After fun tearDown() = runCatching { server.close() }.let { }

    private fun reply(code: Int, body: String = "") = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test fun sendsTheDocumentInBase64AndReadsTheAnalysis() = runBlocking {
        reply(200, fixture("receipt-analysis.json"))
        val result = remote.analyze("application/pdf", "%PDF-1.7 ticket".toByteArray())
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/receipts/analyze", request.url.encodedPath)
        val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("application/pdf", body["mimeType"]!!.jsonPrimitive.content)
        assertEquals("%PDF-1.7 ticket", String(java.util.Base64.getDecoder().decode(body["data"]!!.jsonPrimitive.content)))

        val analysis = (result as RemoteResult.Success).value
        assertEquals("2026-11-28", analysis.purchasedOn)
        assertEquals(13.19, analysis.total!!, 0.0)
        assertEquals(listOf("Kiwi jaune lot de 3", "Beurre doux 250 g", "Lait demi-écrémé 1 L", "Pommes Gala"), analysis.lines.map { it.label })
        assertEquals(6, analysis.lines[2].quantity)
        assertEquals(0.512, analysis.lines[3].weightKg!!, 0.0)
        assertNull(analysis.lines[0].weightKg)
    }

    @Test fun savesAVerifiedReceipt() = runBlocking {
        reply(201, """{"id":"6650f1c2a1b2c3d4e5f60718","storeId":"leclerc-n1","purchasedOn":"2026-11-28","total":1.65,"lines":[{"label":"Kiwi jaune lot de 3","quantity":1,"total":1.65}]}""")
        val draft = ReceiptDraft("leclerc-n1", null, "2026-11-28", 1.65, listOf(ReceiptLine("Kiwi jaune lot de 3", 1, null, 1.65)))
        val saved = (remote.save(draft) as RemoteResult.Success).value
        assertEquals("6650f1c2a1b2c3d4e5f60718", saved.id)

        val body = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals("leclerc-n1", body["storeId"]!!.jsonPrimitive.content)
        assertTrue("merchant absent = omis, jamais « null » en texte", body["merchant"] == null || body["merchant"] is JsonNull)
        val line = body["lines"]!!.jsonArray.single().jsonObject
        assertEquals(1.65, line["total"]!!.jsonPrimitive.content.toDouble(), 0.0)
    }

    @Test fun listsAndDeletes() = runBlocking {
        reply(200, """{"receipts":[{"id":"a1","purchasedOn":"2026-11-28","lines":[]}]}""")
        val receipts = (remote.list() as RemoteResult.Success).value
        assertEquals(listOf("a1"), receipts.map { it.id })
        assertNull(receipts[0].storeId)
        assertEquals("/v1/receipts", server.takeRequest().url.encodedPath)

        reply(200, """{"deleted":true}""")
        assertEquals(RemoteResult.Success(Unit), remote.delete("a1"))
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/v1/receipts/a1", request.url.encodedPath)
    }

    @Test fun mapsErrors() = runBlocking {
        reply(401, """{"message":"Authentification requise"}""")
        assertEquals(RemoteResult.Failure(RemoteError.Unauthorized), remote.analyze("image/jpeg", byteArrayOf(1)))
        reply(429, """{"message":"Limite"}""")
        assertEquals(RemoteResult.Failure(RemoteError.Server(429)), remote.analyze("image/jpeg", byteArrayOf(1)))
        reply(413, """{"message":"trop gros"}""")
        assertEquals(RemoteResult.Failure(RemoteError.Invalid("Document trop volumineux")), remote.analyze("image/jpeg", byteArrayOf(1)))
        reply(400, """{"message":"Données invalides"}""")
        assertEquals(RemoteResult.Failure(RemoteError.Invalid("Données invalides")), remote.save(ReceiptDraft(null, null, "2026-11-28", null, emptyList())))
        reply(200, "pas du json")
        assertTrue(remote.list() is RemoteResult.Failure)
    }

    @Test fun errorMessagesAreUnderstandable() {
        assertTrue(describeReceiptError(RemoteError.Unauthorized).needsSignIn)
        assertTrue(describeReceiptError(RemoteError.Server(429)).message.contains("demain"))
        assertTrue(describeReceiptError(RemoteError.Server(502)).message.contains("réessayez"))
        assertEquals("Document trop volumineux", describeReceiptError(RemoteError.Invalid("Document trop volumineux")).message)
    }
}

class ReceiptReviewTests {
    private val today = LocalDate.of(2026, 12, 1)
    private fun line(id: Int, label: String = "Beurre doux 250 g", quantity: String = "1", weight: String = "", total: String = "2,60", included: Boolean = true) =
        EditableLine(id, label, quantity, weight, total, included)

    private fun review(vararg lines: EditableLine, date: String = "28/11/2026", ticketTotal: String = "") =
        ReviewState("leclerc-n1", "E.LECLERC", date, ticketTotal, lines.toList(), emptyList())

    @Test fun readsFrenchAndPlainDecimals() {
        assertEquals(1.65, parseDecimal("1,65")!!, 0.0)
        assertEquals(1.65, parseDecimal(" 1.65 ")!!, 0.0)
        assertNull(parseDecimal(""))
        assertNull(parseDecimal("abc"))
    }

    @Test fun buildsADraftFromTheCheckedLines() {
        val result = buildDraft(
            review(line(0), line(1, "Pommes Gala", quantity = "3", weight = "0,512", total = "2,04"), line(2, "Sac", total = "0,10", included = false), ticketTotal = "4,64"),
            today,
        ) as DraftResult.Valid
        assertEquals("2026-11-28", result.draft.purchasedOn)
        assertEquals(4.64, result.draft.total!!, 0.0)
        assertEquals(listOf("Beurre doux 250 g", "Pommes Gala"), result.draft.lines.map { it.label })
        // Un produit au poids compte pour une seule ligne, quelle que soit la quantité saisie.
        assertEquals(ReceiptLine("Pommes Gala", 1, 0.512, 2.04), result.draft.lines[1])
        assertEquals("leclerc-n1", result.draft.storeId)
    }

    @Test fun refusesInvalidInput() {
        fun message(review: ReviewState) = (buildDraft(review, today) as DraftResult.Invalid).message
        assertTrue(message(review(line(0), date = "2026-11-28")).contains("Date"))
        assertTrue(message(review(line(0), date = "31/02/2026")).contains("Date"))
        assertTrue(message(review(line(0), date = "02/12/2026")).contains("futur"))
        assertTrue(message(review(line(0), date = "01/01/2015")).contains("ancien"))
        assertTrue(message(review(line(0, included = false))).contains("au moins une ligne"))
        assertTrue(message(review(line(0, label = "x"))).contains("Ligne 1"))
        assertTrue(message(review(line(0), line(1, total = "0"))).contains("Ligne 2 : montant"))
        assertTrue(message(review(line(0, total = "501"))).contains("montant"))
        assertTrue(message(review(line(0, quantity = "0"))).contains("quantité"))
        assertTrue(message(review(line(0, weight = "-1"))).contains("poids"))
        assertTrue(message(review(line(0), ticketTotal = "abc")).contains("Total"))
    }

    @Test fun sumsOnlyTheCheckedLines() {
        val lines = listOf(line(0, total = "1,65"), line(1, total = "2,60"), line(2, total = "9,99", included = false), line(3, total = "n'importe quoi"))
        assertEquals(4.25, sumOfIncluded(lines), 0.0001)
    }

    @Test fun turnsTheApiAnalysisIntoEditableLines() {
        val analysis = ReceiptAnalysis(
            "E.LECLERC", "2026-11-28", 4.25,
            listOf(ReceiptLine("Kiwi jaune lot de 3", 1, null, 1.65), ReceiptLine("Pommes", 1, 0.512, 2.6)),
            listOf("Date approximative"),
        )
        val review = reviewFrom(analysis, "leclerc-n1")
        assertEquals("28/11/2026", review.date)
        assertEquals("4,25", review.ticketTotal)
        assertEquals(listOf("1,65", "2,6"), review.lines.map { it.total })
        assertEquals("0,512", review.lines[1].weight)
        assertEquals("", review.lines[0].weight)
        assertEquals(listOf("Date approximative"), review.warnings)
        assertEquals("", reviewFrom(analysis.copy(purchasedOn = null), null).date)
    }

    @Test fun suggestsTheStoreOfTheSameChain() {
        assertEquals(LECLERC, suggestStore("E. LECLERC SAINTE EULALIE", listOf(CARREFOUR, LECLERC)))
        assertEquals(CARREFOUR, suggestStore("CARREFOUR MARKET", listOf(CARREFOUR, LECLERC)))
        assertNull(suggestStore("INTERMARCHE", listOf(CARREFOUR, LECLERC)))
        assertNull(suggestStore(null, listOf(LECLERC)))
    }

    @Test fun usesTheTownWhenSeveralStoresShareTheChain() {
        val stores = listOf(LECLERC_CLICHY, LECLERC)
        assertEquals(LECLERC, suggestStore("E.LECLERC SAINTE-EULALIE", stores))
        assertNull(suggestStore("E.LECLERC", stores))
    }

}

class ReceiptSizingTests {
    @Test fun choosesTheLargestSubsamplingKeepingEnoughDetail() {
        assertEquals(1, sampleSizeFor(1600, 1200, 2400))
        assertEquals(1, sampleSizeFor(3000, 2000, 2400))
        assertEquals(2, sampleSizeFor(4800, 3600, 2400))
        assertEquals(2, sampleSizeFor(9000, 4000, 2400))
        assertEquals(4, sampleSizeFor(12000, 9000, 2400))
    }

    @Test fun fitsWithinTheLimitKeepingTheRatio() {
        assertEquals(1600 to 1200, fitWithin(1600, 1200, 2400))
        assertEquals(2400 to 1800, fitWithin(4800, 3600, 2400))
        assertEquals(1350 to 2400, fitWithin(2700, 4800, 2400))
    }
}

private class ScriptedReceipts(
    var analysis: RemoteResult<ReceiptAnalysis>,
    var save: RemoteResult<SavedReceipt> = RemoteResult.Success(SavedReceipt("r1", "leclerc-n1", null, "2026-11-28", null, emptyList())),
    var list: RemoteResult<List<SavedReceipt>> = RemoteResult.Success(emptyList()),
) : ReceiptRemoteDataSource {
    val analyzed = mutableListOf<Pair<String, Int>>()
    val saved = mutableListOf<ReceiptDraft>()
    val deleted = mutableListOf<String>()
    override suspend fun analyze(mimeType: String, bytes: ByteArray): RemoteResult<ReceiptAnalysis> {
        analyzed += mimeType to bytes.size
        return analysis
    }
    override suspend fun save(draft: ReceiptDraft): RemoteResult<SavedReceipt> {
        saved += draft
        return save
    }
    override suspend fun list() = list
    override suspend fun delete(id: String): RemoteResult<Unit> {
        deleted += id
        return RemoteResult.Success(Unit)
    }
}

private class FixedDocuments(var result: ReceiptDocumentResult) : ReceiptDocumentSource {
    val uris = mutableListOf<String>()
    override suspend fun read(uri: String): ReceiptDocumentResult {
        uris += uri
        return result
    }
}

private val ANALYSIS = ReceiptAnalysis(
    "E. LECLERC SAINTE EULALIE", "2026-11-28", 4.25,
    listOf(ReceiptLine("Kiwi jaune lot de 3", 1, null, 1.65), ReceiptLine("Beurre doux 250 g", 1, null, 2.6)),
    emptyList(),
)

class ReceiptScanViewModelTests : MainDispatcherTest() {
    private val ready = ReceiptDocumentResult.Ready(ReceiptDocument("image/jpeg", ByteArray(10)))

    private fun viewModel(remote: ScriptedReceipts, documents: FixedDocuments = FixedDocuments(ready), vararg stores: PriceStore): ReceiptScanViewModel {
        val selected = SelectedStoresRepository(Memory())
        stores.forEach { selected.toggle(it) }
        return ReceiptScanViewModel(remote, documents, selected)
    }

    private fun ReceiptScanViewModel.review() = (state.value as ScanState.Review).value

    @Test fun readsTheDocumentThenOffersAReviewWithTheStoreOfTheTicket() {
        val remote = ScriptedReceipts(RemoteResult.Success(ANALYSIS))
        val vm = viewModel(remote, stores = arrayOf(CARREFOUR, LECLERC))
        vm.onDocumentChosen("content://ticket")
        assertEquals(listOf("image/jpeg" to 10), remote.analyzed)
        assertEquals("leclerc-n1", vm.review().storeId)
        assertEquals(2, vm.review().lines.size)
    }

    @Test fun ignoresACancelledChoice() {
        val remote = ScriptedReceipts(RemoteResult.Success(ANALYSIS))
        val vm = viewModel(remote)
        vm.onDocumentChosen(null)
        assertEquals(ScanState.Idle, vm.state.value)
        assertTrue(remote.analyzed.isEmpty())
    }

    @Test fun reportsAnUnreadableDocumentWithoutCallingTheApi() {
        val remote = ScriptedReceipts(RemoteResult.Success(ANALYSIS))
        val vm = viewModel(remote, FixedDocuments(ReceiptDocumentResult.Rejected("Ce PDF dépasse 3,5 Mo")))
        vm.onDocumentChosen("content://gros")
        assertEquals("Ce PDF dépasse 3,5 Mo", (vm.state.value as ScanState.Failed).error.message)
        assertTrue(remote.analyzed.isEmpty())
    }

    @Test fun reportsAnApiFailureAndAllowsARetry() {
        val remote = ScriptedReceipts(RemoteResult.Failure(RemoteError.Server(429)))
        val vm = viewModel(remote)
        vm.onDocumentChosen("content://ticket")
        assertTrue((vm.state.value as ScanState.Failed).error.message.contains("demain"))
        vm.reset()
        assertEquals(ScanState.Idle, vm.state.value)
    }

    @Test fun retryReadsTheSameDocumentAgainOnceSignedIn() {
        val remote = ScriptedReceipts(RemoteResult.Failure(RemoteError.Unauthorized))
        val documents = FixedDocuments(ready)
        val vm = viewModel(remote, documents)
        vm.onDocumentChosen("content://partage")
        assertTrue((vm.state.value as ScanState.Failed).error.needsSignIn)

        remote.analysis = RemoteResult.Success(ANALYSIS)
        vm.retry()
        assertEquals(listOf("content://partage", "content://partage"), documents.uris)
        assertEquals(2, vm.review().lines.size)
    }

    @Test fun retryWithoutDocumentGoesBackToTheChoice() {
        val vm = viewModel(ScriptedReceipts(RemoteResult.Success(ANALYSIS)))
        vm.retry()
        assertEquals(ScanState.Idle, vm.state.value)
    }

    @Test fun savesOnlyWhatTheUserCheckedAndCorrected() {
        val remote = ScriptedReceipts(RemoteResult.Success(ANALYSIS))
        val vm = viewModel(remote, stores = arrayOf(LECLERC))
        vm.onDocumentChosen("content://ticket")
        vm.setLabel(0, "Kiwi jaune lot de 3 pièces")
        vm.setLineTotal(0, "1,70")
        vm.setIncluded(1, false)
        vm.save()
        assertEquals(ScanState.Saved, vm.state.value)
        val draft = remote.saved.single()
        assertEquals("leclerc-n1", draft.storeId)
        assertEquals(listOf(ReceiptLine("Kiwi jaune lot de 3 pièces", 1, null, 1.70)), draft.lines)
    }

    @Test fun keepsTheReviewOpenOnAValidationOrServerError() {
        val remote = ScriptedReceipts(RemoteResult.Success(ANALYSIS), save = RemoteResult.Failure(RemoteError.Network(null)))
        val vm = viewModel(remote)
        vm.onDocumentChosen("content://ticket")
        vm.setDate("n'importe quoi")
        vm.save()
        assertTrue(vm.review().formError!!.contains("Date"))
        assertTrue(remote.saved.isEmpty())

        vm.setDate("28/11/2026")
        assertNull("une modification efface l'erreur", vm.review().formError)
        vm.save()
        assertTrue(vm.review().formError!!.contains("Connexion"))
        assertEquals(false, vm.review().saving)
        assertEquals(1, remote.saved.size)
    }

    @Test fun removesALineAndKeepsTheOthers() {
        val vm = viewModel(ScriptedReceipts(RemoteResult.Success(ANALYSIS)))
        vm.onDocumentChosen("content://ticket")
        vm.removeLine(0)
        assertEquals(listOf(1), vm.review().lines.map { it.id })
        val added = vm.addLine()
        assertEquals(2, added)
        assertEquals(listOf(1, 2), vm.review().lines.map { it.id })
    }

    @Test fun cannotAddALineBeforeTheReview() {
        assertNull(viewModel(ScriptedReceipts(RemoteResult.Success(ANALYSIS))).addLine())
    }

    @Test fun summarisesALineForTheList() {
        val base = EditableLine(0, "Pommes", "1", "", "2,04")
        assertEquals(LineSummary(null, 2.04), lineSummary(base))
        assertEquals(LineSummary("Quantité : 6", 6.9), lineSummary(base.copy(quantity = "6", total = "6,90")))
        assertEquals(LineSummary("0,512 kg", 2.04), lineSummary(base.copy(weight = "0,512")))
        assertEquals(LineSummary(null, null), lineSummary(base.copy(total = "")))
    }

    @Test fun addsAndEditsLines() {
        val vm = viewModel(ScriptedReceipts(RemoteResult.Success(ANALYSIS)))
        vm.onDocumentChosen("content://ticket")
        vm.addLine()
        val added = vm.review().lines.last()
        assertEquals("", added.label)
        vm.setLabel(added.id, "Pain complet")
        vm.setLineTotal(added.id, "1,40")
        assertEquals(3, vm.review().lines.size)
        assertEquals(setOf(0, 1, 2), vm.review().lines.map { it.id }.toSet())
    }

    @Test fun chooseAnotherStoreOrNone() {
        val vm = viewModel(ScriptedReceipts(RemoteResult.Success(ANALYSIS)), stores = arrayOf(LECLERC))
        vm.onDocumentChosen("content://ticket")
        vm.setStore(null)
        assertNull(vm.review().storeId)
    }
}

class ReceiptsViewModelTests : MainDispatcherTest() {
    private val saved = SavedReceipt("r1", "leclerc-n1", "E.LECLERC", "2026-11-28", 4.25, emptyList())

    @Test fun loadsAndDeletes() {
        val remote = ScriptedReceipts(RemoteResult.Success(ANALYSIS), list = RemoteResult.Success(listOf(saved)))
        val vm = ReceiptsViewModel(remote, SelectedStoresRepository(Memory()))
        vm.refresh()
        assertEquals(listOf(saved), (vm.state.value as ReceiptsState.Loaded).receipts)

        remote.list = RemoteResult.Success(emptyList())
        vm.delete("r1")
        assertEquals(listOf("r1"), remote.deleted)
        assertEquals(emptyList<SavedReceipt>(), (vm.state.value as ReceiptsState.Loaded).receipts)
    }

    @Test fun reportsALoadFailure() {
        val remote = ScriptedReceipts(RemoteResult.Success(ANALYSIS), list = RemoteResult.Failure(RemoteError.Unauthorized))
        val vm = ReceiptsViewModel(remote, SelectedStoresRepository(Memory()))
        vm.refresh()
        assertTrue((vm.state.value as ReceiptsState.Failed).error.needsSignIn)
    }
}
