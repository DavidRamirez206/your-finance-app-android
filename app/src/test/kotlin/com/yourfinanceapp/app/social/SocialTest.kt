package com.yourfinanceapp.app.social

import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangeFeedApi
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.core.sync.RemoteTombstone
import com.yourfinanceapp.app.social.data.HttpSocialApi
import com.yourfinanceapp.app.social.data.ProfileView
import com.yourfinanceapp.app.social.data.PublicProfile
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.social.data.SocialApi
import com.yourfinanceapp.app.social.data.TermsState
import com.yourfinanceapp.app.social.data.UserPage
import com.yourfinanceapp.app.social.domain.SocialUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The social data layer (SOC): what the feed brings, what is sent, and what never leaves the device. */
class SocialTest : DatabaseTest() {
    private class Feed : ChangeFeedApi {
        val rows = mutableListOf<RemoteChange>()
        val gone = mutableListOf<RemoteTombstone>()

        override suspend fun changes(since: Long): ChangePage {
            val versions = (rows.map { it.version } + gone.map { it.version }).filter { it > since }.sorted()
            return ChangePage(rows.filter { it.version > since }, gone.filter { it.version > since }, versions.lastOrNull() ?: since, false)
        }

        fun row(table: String, version: Long, json: String) {
            rows += RemoteChange(table, version, Json.parseToJsonElement(json).jsonObject)
        }
    }

    /** Records the calls; every change is done unless [reachable] is false. */
    private class FakeSocial : SocialApi {
        val calls = mutableListOf<String>()
        var reachable = true

        private fun <T> answer(call: String, value: T): SocialAnswer<T> {
            calls += call
            return if (reachable) SocialAnswer.Done(value) else SocialAnswer.NoConnection
        }

        override suspend fun search(query: String, page: Int) = answer("search $query $page", UserPage(emptyList(), false))
        override suspend fun profile(userId: String): SocialAnswer<ProfileView> {
            calls += "profile $userId"
            return SocialAnswer.Done(ProfileView(PublicProfile(userId, "luis.x", "Luis", "Gómez", "avatar_fox", null), "friend", null))
        }
        override suspend fun sendRequest(userId: String) = answer("send $userId", "req-1")
        override suspend fun answer(requestId: String, accept: Boolean) = answer("answer $requestId $accept", Unit)
        override suspend fun cancel(requestId: String) = answer("cancel $requestId", Unit)
        override suspend fun unfriend(userId: String) = answer("unfriend $userId", Unit)
        override suspend fun block(userId: String) = answer("block $userId", Unit)
        override suspend fun unblock(userId: String) = answer("unblock $userId", Unit)
        override suspend fun report(userId: String, reason: String, text: String?) = answer("report $userId $reason $text", Unit)
        override suspend fun terms() = answer("terms", TermsState(1, null, true))
        override suspend fun acceptTerms(version: Int) = answer("accept-terms $version", Unit)
    }

    private val feed = Feed()
    private val api = FakeSocial()
    private val downloader by lazy { ChangeDownloader(db, feed) }
    private var downloads = 0
    private var online = true
    private val social by lazy { SocialUseCases(db, api, { online }) { downloads++; downloader.download() } }

    private fun other(id: String, first: String) =
        """{"id":"$id","username":"${first.lowercase()}.x","first_name":"$first","last_name":"Gómez","profile_icon":"avatar_fox","profile_photo_version":null}"""

    @Test
    fun `FR-SOC-004 friends, requests and blocks come from the change feed`() = runBlocking {
        feed.row("friendship", 1, """{"id":"f-1","user_low":"me","user_high":"u-luis","friend_id":"u-luis","created_at":"2026-03-10T15:00:00Z","version":1,"other":${other("u-luis", "Luis")}}""")
        feed.row("friend_request", 2, """{"id":"r-in","sender_id":"u-marta","receiver_id":"me","state":"pending","created_at":"2026-03-10T15:01:00Z","answered_at":null,"version":2,"other":${other("u-marta", "Marta")}}""")
        feed.row("friend_request", 3, """{"id":"r-out","sender_id":"me","receiver_id":"u-pedro","state":"pending","created_at":"2026-03-10T15:02:00Z","answered_at":null,"version":3,"other":${other("u-pedro", "Pedro")}}""")
        feed.row("user_block", 4, """{"id":"b-1","blocker_id":"me","blocked_id":"u-juan","version":4,"other":${other("u-juan", "Juan")}}""")
        assertTrue(downloader.download())
        assertEquals(listOf("Luis"), social.friends().first().map { it.firstName })
        assertEquals(listOf("u-marta"), social.received().first().map { it.userId })
        assertEquals(listOf("u-pedro"), social.sent().first().map { it.userId })
        assertEquals(listOf("u-juan"), social.blocked().first().map { it.userId })
        assertTrue(db.social().isFriend("u-luis"))

        // A decline reaches the sender only as "closed", and drops out of the pending list.
        feed.row("friend_request", 5, """{"id":"r-out","sender_id":"me","receiver_id":"u-pedro","state":"closed","created_at":"2026-03-10T15:02:00Z","answered_at":null,"version":5,"other":${other("u-pedro", "Pedro")}}""")
        feed.gone += RemoteTombstone("friendship", "f-1", 6)
        feed.gone += RemoteTombstone("user_block", "b-1", 7)
        assertTrue(downloader.download())
        assertEquals(emptyList(), social.sent().first())
        assertEquals("closed", db.social().request("r-out")!!.state)
        assertEquals(emptyList(), social.friends().first())
        assertEquals(emptyList(), social.blocked().first())
    }

    @Test
    fun `BR-SOC-002 a row without the other user's public fields is skipped`() = runBlocking {
        feed.row("friendship", 1, """{"id":"f-1","user_low":"me","user_high":"u-luis","friend_id":"u-luis","created_at":"2026-03-10T15:00:00Z","version":1,"other":null}""")
        assertTrue(downloader.download())
        assertEquals(emptyList(), social.friends().first())
    }

    @Test
    fun `BR-SOC-001 an empty query asks nothing`() = runBlocking {
        assertEquals(SocialAnswer.Done(UserPage(emptyList(), false)), social.search("   "))
        assertEquals(emptyList(), api.calls)
        social.search("ana p", 1)
        assertEquals(listOf("search ana p 1"), api.calls)
    }

    @Test
    fun `FR-SOC-003 a change is downloaded right after the server takes it`() = runBlocking {
        assertEquals(SocialAnswer.Done("req-1"), social.sendRequest("u-luis"))
        social.accept("r-1")
        social.block("u-juan")
        assertEquals(3, downloads)
        api.reachable = false
        assertEquals(SocialAnswer.NoConnection, social.unfriend("u-luis"))
        assertEquals(3, downloads)
    }

    @Test
    fun `BR-SOC-006 a wrong report is not sent`() = runBlocking {
        assertEquals(SocialAnswer.Refused("BR-SOC-006", "reason"), social.report("u-luis", "rude", null))
        assertEquals(SocialAnswer.Refused("BR-SOC-006", "text"), social.report("u-luis", "other", "a".repeat(501)))
        assertEquals(emptyList(), api.calls)
        social.report("u-luis", "spam", "  Ads  ")
        assertEquals(listOf("report u-luis spam Ads"), api.calls)
    }

    @Test
    fun `BR-SOC-001 the search travels encoded and the limit comes back as a refusal`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"users":[{"id":"u-1","username":"jose.n","firstName":"José","lastName":"Núñez","profileIcon":"avatar_fox"}],"more":true}"""))
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"ruleId":"BR-SOC-001","messageKey":"error.br_soc_001.too_many_searches"}"""))
        val http = HttpSocialApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token-1" }, clock))
        val page = http.search("josé n", 2) as SocialAnswer.Done
        assertEquals("/v1/users?query=jos%C3%A9+n&page=2", server.takeRequest().path)
        assertEquals(listOf("José"), page.value.users.map { it.firstName })
        assertEquals(null, page.value.users.single().photoVersion)
        assertTrue(page.value.more)
        assertEquals(SocialAnswer.Refused("BR-SOC-001", "too_many_searches"), http.search("x", 0))
        server.shutdown()
    }

    @Test
    fun `AC-SOC-001-07 no search offline`() = runBlocking {
        online = false
        assertEquals(SocialAnswer.Offline, social.search("ana"))
        assertEquals(SocialAnswer.Offline, social.search(""))
        assertEquals(emptyList(), api.calls)
    }

    @Test
    fun `AC-SOC-002-03 no profile offline, even of a friend on the device`() = runBlocking {
        feed.row("friendship", 1, """{"id":"f-1","user_low":"me","user_high":"u-luis","friend_id":"u-luis","created_at":"2026-03-10T15:00:00Z","version":1,"other":${other("u-luis", "Luis")}}""")
        assertTrue(downloader.download())
        online = false
        assertEquals(SocialAnswer.Offline, social.profile("u-luis"))
        assertEquals(emptyList(), api.calls)
        online = true
        assertTrue(social.profile("u-luis") is SocialAnswer.Done)
    }

    @Test
    fun `BR-XCT-009 social actions are refused offline and nothing is queued, what is on the device stays readable`() = runBlocking {
        feed.row("friend_request", 1, """{"id":"r-in","sender_id":"u-marta","receiver_id":"me","state":"pending","created_at":"2026-03-10T15:01:00Z","answered_at":null,"version":1,"other":${other("u-marta", "Marta")}}""")
        assertTrue(downloader.download())
        online = false
        val answers = listOf(
            social.sendRequest("u-luis"), social.accept("r-in"), social.decline("r-in"), social.cancel("r-out"),
            social.unfriend("u-luis"), social.block("u-juan"), social.unblock("u-juan"), social.report("u-luis", "spam", null),
            social.terms(), social.acceptTerms(1),
        )
        assertTrue(answers.all { it == SocialAnswer.Offline }, answers.toString())
        assertEquals(emptyList(), api.calls)
        assertEquals(0, downloads)
        assertEquals(emptyList(), outbox())
        assertEquals(listOf("u-marta"), social.received().first().map { it.userId })
    }

    @Test
    fun `AC-XCT-005-04 offline, accepting a request or blocking is refused at once and the request stays readable`() = runBlocking {
        feed.row("friend_request", 1, """{"id":"r-luis","sender_id":"u-luis","receiver_id":"me","state":"pending","created_at":"2026-03-10T15:01:00Z","answered_at":null,"version":1,"other":${other("u-luis", "Luis")}}""")
        assertTrue(downloader.download())
        online = false
        assertEquals(SocialAnswer.Offline, social.accept("r-luis"))
        assertEquals(SocialAnswer.Offline, social.block("u-luis"))
        assertEquals(emptyList(), api.calls)
        assertEquals(emptyList(), outbox())
        assertEquals(listOf("u-luis"), social.received().first().map { it.userId })
    }
}
