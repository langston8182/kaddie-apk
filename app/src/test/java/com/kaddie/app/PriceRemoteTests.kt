package com.kaddie.app

import android.content.Intent
import com.kaddie.app.data.auth.AuthRepository
import com.kaddie.app.data.auth.User
import com.kaddie.app.data.price.KomparoApiFactory
import com.kaddie.app.data.remote.RemoteError
import com.kaddie.app.data.remote.RemoteResult
import com.kaddie.app.domain.price.MatchLevel
import com.kaddie.app.domain.price.PriceRemoteDataSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class StaticAuth(private val token: String?) : AuthRepository {
    override val currentUser: StateFlow<User?> = MutableStateFlow(null)
    override suspend fun accessToken() = token
    override suspend fun refreshAccessToken(failedToken: String?): String? = null
    override fun createSignInIntent(): Intent = error("unused")
    override suspend fun completeSignIn(data: Intent?): Result<User> = error("unused")
    override suspend fun signOut() = Unit
    override fun createSignOutIntent(): Intent = error("unused")
}

private fun fixture(name: String): String =
    requireNotNull(PriceRemoteTests::class.java.classLoader!!.getResource("komparo/$name")).readText()

class PriceRemoteTests {
    private val server = MockWebServer()
    private lateinit var remote: PriceRemoteDataSource

    @Before fun setUp() {
        server.start()
        remote = KomparoApiFactory.create(server.url("/v1/").toString(), StaticAuth("tok-1"))
    }

    @After fun tearDown() = runCatching { server.close() }.let { }

    private fun reply(code: Int, body: String = "") = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test fun searchesStoresWithTheBearerTokenAndACoarsePosition() = runBlocking {
        reply(200, fixture("stores-sainte-eulalie.json"))
        val result = remote.findStores(44.9054699, -0.4904872, 5.0)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/stores?latitude=44.905&longitude=-0.49&radiusKm=5.0", request.url.encodedPath + "?" + request.url.encodedQuery)
        assertEquals("Bearer tok-1", request.headers["Authorization"])
        val stores = (result as RemoteResult.Success).value.stores
        assertEquals("leclerc-n13637594948", stores.single().id)
    }

    @Test fun comparesAProductInTheChosenStores() = runBlocking {
        reply(200, fixture("compare-beurre-sainte-eulalie.json"))
        val result = remote.compare("  beurre doux ", listOf("leclerc-n13637594948", "carrefour-n1"), forceRefresh = true)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/v1/products/compare", request.url.encodedPath)
        assertEquals("Bearer tok-1", request.headers["Authorization"])
        val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("beurre doux", body["query"]!!.jsonPrimitive.content)
        assertEquals(listOf("leclerc-n13637594948", "carrefour-n1"), body["storeIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertTrue(body["forceRefresh"]!!.jsonPrimitive.boolean)
        val comparison = (result as RemoteResult.Success).value
        assertTrue(comparison.offers.any { it.match == MatchLevel.EQUIVALENT })
    }

    @Test fun doesNotForceARefreshByDefault() = runBlocking {
        reply(200, """{"results":[]}""")
        remote.compare("lait", listOf("s1"))
        val body = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertFalse(body["forceRefresh"]?.jsonPrimitive?.boolean ?: false)
    }

    @Test fun mapsHttpErrorsToTheAppsErrors() = runBlocking {
        reply(401, """{"message":"Authentification requise"}""")
        assertEquals(RemoteResult.Failure(RemoteError.Unauthorized), remote.compare("lait", listOf("s1")))
        reply(403, """{"message":"Forbidden"}""")
        assertEquals(RemoteResult.Failure(RemoteError.Unauthorized), remote.compare("lait", listOf("s1")))
        reply(404, """{"message":"Aucun magasin connu"}""")
        assertEquals(RemoteResult.Failure(RemoteError.NotFound), remote.compare("lait", listOf("s1")))
        reply(400, """{"message":"Données invalides","details":{"query":"Minimum 2 caractères"}}""")
        assertEquals(RemoteResult.Failure(RemoteError.Invalid("Données invalides")), remote.compare("l", listOf("s1")))
        reply(503, """{"message":"indisponible"}""")
        assertEquals(RemoteResult.Failure(RemoteError.Server(503)), remote.findStores(1.0, 1.0, 5.0))
        reply(429, "")
        assertEquals(RemoteResult.Failure(RemoteError.Server(429)), remote.findStores(1.0, 1.0, 5.0))
    }

    @Test fun anUnreadableResponseIsReportedNotThrown() = runBlocking {
        reply(200, "<html>pas du json</html>")
        assertEquals(RemoteResult.Failure(RemoteError.Invalid("Réponse illisible")), remote.compare("lait", listOf("s1")))
    }

    @Test fun anUnreachableServerIsANetworkError() = runBlocking {
        server.close()
        val result = remote.findStores(1.0, 1.0, 5.0)
        assertTrue(result is RemoteResult.Failure && result.error is RemoteError.Network)
    }

    @Test fun withoutASessionNoTokenIsSent() = runBlocking {
        val anonymous = KomparoApiFactory.create(server.url("/v1/").toString(), StaticAuth(null))
        reply(401, """{"message":"Authentification requise"}""")
        anonymous.compare("lait", listOf("s1"))
        assertEquals(null, server.takeRequest().headers["Authorization"])
    }
}
