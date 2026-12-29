package com.yourfinanceapp.app.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.TokenSource
import com.yourfinanceapp.app.support.SharedThingsTest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Test
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A session the identity provider ended (FR-AUT-016, BR-AUT-017, DEC-274). */
class SessionKeeperTest : SharedThingsTest() {
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("ended-test", Context.MODE_PRIVATE)
    private val ended = EndedSession(prefs)
    private val server = MockWebServer()
    private var signedIn = false
    private var silenced = 0
    private val signOut by lazy { SignOut(db) {} }
    private val keeper by lazy { SessionKeeper(db, ended, { signedIn }, { silenced++ }) { signOut.clearDevice() } }

    @After
    fun stop() = runCatching { server.shutdown() }.let { }

    @Test
    fun `AC-AUT-016-01 an ended session keeps the data and the waiting changes, also after closing the app`() = runBlocking {
        me("ana")
        val wallet = account("Wallet")
        val waiting = db.outbox().all()
        assertTrue(waiting.isNotEmpty())
        keeper.lost()
        assertEquals("ana", ended.userId.value)
        assertEquals("ana", EndedSession(prefs).userId.value)
        assertEquals(waiting, db.outbox().all())
        assertEquals("Wallet", db.ledger().account(wallet)!!.name)
        // Told again, at each start-up: nothing more happens.
        keeper.lost()
        assertEquals(1, silenced)
    }

    @Test
    fun `AC-AUT-016-02 the same user continues with the waiting changes`() = runBlocking {
        me("ana")
        account("Wallet")
        val waiting = db.outbox().all()
        keeper.lost()
        assertTrue(keeper.entered("ana"))
        assertNull(ended.userId.value)
        assertNull(EndedSession(prefs).userId.value)
        assertEquals(waiting, db.outbox().all())
        assertEquals("ana", db.profile().myId())
    }

    @Test
    fun `AC-AUT-016-03 another user finds nothing of the previous one, waiting changes included`() = runBlocking {
        me("ana")
        account("Wallet")
        keeper.lost()
        assertTrue(keeper.entered("luis"))
        assertNull(ended.userId.value)
        assertEquals(emptyList(), db.outbox().all())
        assertNull(db.profile().get())
        assertEquals(emptyList(), db.ledger().observeAccountsOnce())
    }

    @Test
    fun `AC-AUT-016-03 nobody enters while the previous data is still there`() = runBlocking {
        me("ana")
        account("Wallet")
        val failing = SessionKeeper(db, ended, { signedIn }) { false }
        failing.lost()
        assertFalse(failing.entered("luis"))
        assertEquals("ana", ended.userId.value)
        assertTrue(db.outbox().all().isNotEmpty())
        // Its owner still can.
        assertTrue(failing.entered("ana"))
    }

    @Test
    fun `AC-AUT-016-04 with another account signed in, nothing is sent until the previous data is gone`() = runBlocking {
        val calls = mutableListOf<String>()
        val luis = object : TokenSource {
            override suspend fun idToken() = "luis-token".also { calls += "token" }
            override suspend fun renewed() = "luis-token-2".also { calls += "renewed" }
        }
        val tokens = SessionTokens(luis, ended)
        ended.mark("ana")
        assertNull(tokens.idToken())
        assertNull(tokens.renewed())
        assertEquals(emptyList(), calls)
        ended.clear()
        assertEquals("luis-token", tokens.idToken())
        assertEquals("luis-token-2", tokens.renewed())
    }

    @Test
    fun `BR-AUT-017 a notice that arrives late, or before there is a profile, ends nothing`() = runBlocking {
        keeper.lost()
        assertNull(ended.userId.value)
        me("ana")
        signedIn = true
        keeper.lost()
        assertNull(ended.userId.value)
        assertEquals(0, silenced)
    }

    private fun api(tokens: TokenSource) = ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), tokens, clock)

    @Test
    fun `AC-AUT-016-05 a call the server refuses goes once more with a renewed session`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val tokens = object : TokenSource {
            override suspend fun idToken() = "old"
            override suspend fun renewed() = "new"
        }
        assertEquals(ApiAnswer(200, "ok"), api(tokens).get("/v1/x"))
        assertEquals("Bearer old", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer new", server.takeRequest().getHeader("Authorization"))
        // Refused again with a good one: the answer stands, without going on forever.
        repeat(2) { server.enqueue(MockResponse().setResponseCode(401)) }
        assertEquals(401, api(tokens).get("/v1/x").code)
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `AC-AUT-016-06 no connection to renew the session is not an ended session`() = runBlocking {
        assertEquals(ApiAnswer.NETWORK, api({ throw IOException("offline") }).get("/v1/x").code)
        assertEquals(ApiAnswer.SIGNED_OUT, api({ null }).get("/v1/x").code)
        assertEquals(0, server.requestCount)
    }
}
