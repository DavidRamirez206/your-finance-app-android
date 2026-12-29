package com.yourfinanceapp.app.sharing

import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.ProfileEntity
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangeFeedApi
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.core.sync.RemoteTombstone
import com.yourfinanceapp.app.sharing.data.HttpSharingApi
import com.yourfinanceapp.app.sharing.data.SharingApi
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.sharing.domain.SharingAction
import com.yourfinanceapp.app.sharing.domain.SharingMessages
import com.yourfinanceapp.app.sharing.domain.SharingUseCases
import com.yourfinanceapp.rules.sharing.LeaveWarning
import com.yourfinanceapp.app.social.data.SocialAnswer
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The sharing data layer (SHR, ADR-0030): what the feed brings, what is sent, and what is refused offline. */
class SharingTest : DatabaseTest() {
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

    private class FakeSharing : SharingApi {
        val calls = mutableListOf<String>()

        private fun <T> answer(call: String, value: T): SocialAnswer<T> {
            calls += call
            return SocialAnswer.Done(value)
        }

        override suspend fun invite(kind: String, thingId: String, userIds: List<String>) = answer("invite $kind $thingId $userIds", userIds.map { "i-$it" })
        override suspend fun answer(invitationId: String, accept: Boolean) = answer("answer $invitationId $accept", Unit)
        override suspend fun cancel(invitationId: String) = answer("cancel $invitationId", Unit)
        override suspend fun leave(kind: String, thingId: String) = answer("leave $kind $thingId", Unit)
        override suspend fun remove(kind: String, thingId: String, userId: String) = answer("remove $kind $thingId $userId", Unit)
    }

    private val feed = Feed()
    private val api = FakeSharing()
    private val downloader by lazy { ChangeDownloader(db, feed) }
    private var online = true
    private val sharing by lazy { SharingUseCases(db, api, { online }) { downloader.download() } }

    private fun person(id: String, first: String) =
        """{"id":"$id","username":"${first.lowercase()}.x","first_name":"$first","last_name":"Gómez","profile_icon":"avatar_fox","profile_photo_version":null}"""

    private fun member(version: Long, id: String, user: String, first: String, role: String, joined: String) = feed.row(
        "membership", version,
        """{"id":"$id","kind":"list","thing_id":"l-party","user_id":"$user","role":"$role","joined_at":"$joined","version":$version,"member":${person(user, first)}}""",
    )

    private suspend fun meOwningParty() {
        db.profile().upsert(ProfileEntity(userId = "me", username = "ana.x", firstName = "Ana", lastName = "Pérez", email = "a@x.co", country = "CO", profileIcon = "avatar_fox", photoVersion = null))
        member(1, "m-me", "me", "Ana", "owner", "2026-03-01T10:00:00Z")
        assertTrue(downloader.download())
    }

    private suspend fun friend(id: String) = db.social().upsertFriend(
        FriendEntity(friendshipId = "f-$id", userId = id, username = "$id.x", firstName = id, lastName = "G", profileIcon = "avatar_fox", photoVersion = null, since = 0),
    )

    @Test
    fun `ADR-0030 members and invitations come from the change feed`() = runBlocking {
        member(1, "m-1", "u-ana", "Ana", "owner", "2026-03-01T10:00:00Z")
        member(2, "m-2", "u-luis", "Luis", "member", "2026-03-02T10:00:00Z")
        feed.row(
            "invitation", 3,
            """{"id":"i-1","kind":"group","thing_id":"g-home","inviter_id":"u-marta","invitee_id":"me","state":"pending","created_at":"2026-03-03T10:00:00Z","answered_at":null,"version":3,"thing_name":"Home","other":${person("u-marta", "Marta")}}""",
        )
        assertTrue(downloader.download())
        assertEquals(listOf("Ana", "Luis"), sharing.members("list", "l-party").first().map { it.firstName })
        val received = sharing.received().first().single()
        assertEquals("Home" to "Marta", received.thingName to received.otherFirstName)
        // Leaving the list: its members go from the device with it.
        feed.gone += RemoteTombstone("shopping_list", "l-party", 4)
        feed.gone += RemoteTombstone("invitation", "i-1", 5)
        assertTrue(downloader.download())
        assertTrue(sharing.members("list", "l-party").first().isEmpty())
        assertTrue(sharing.received().first().isEmpty())
    }

    @Test
    fun `AC-SHR-001-01 only friends are invited`() = runBlocking {
        meOwningParty()
        friend("u-luis")
        val refused = sharing.invite("list", "l-party", listOf("u-luis", "u-marta")) as SocialAnswer.Refused
        assertEquals("BR-SHR-003" to "not_friend", refused.ruleId to refused.reason)
        assertTrue(api.calls.isEmpty())
        assertTrue(sharing.invite("list", "l-party", listOf("u-luis")) is SocialAnswer.Done)
        assertEquals(listOf("invite list l-party [u-luis]"), api.calls)
    }

    @Test
    fun `AC-SHR-001-02 ten people at most`() = runBlocking {
        meOwningParty()
        (2L..8L).forEach { member(it, "m-$it", "u-$it", "P$it", "member", "2026-03-0${it}T10:00:00Z") }
        (9L..10L).forEach {
            feed.row(
                "invitation", it,
                """{"id":"i-$it","kind":"list","thing_id":"l-party","inviter_id":"me","invitee_id":"u-$it","state":"pending","created_at":"2026-03-10T10:00:00Z","answered_at":null,"version":$it,"thing_name":"Party","other":${person("u-$it", "P$it")}}""",
            )
        }
        assertTrue(downloader.download())
        friend("u-new")
        val refused = sharing.invite("list", "l-party", listOf("u-new")) as SocialAnswer.Refused
        assertEquals("BR-SHR-002" to "full", refused.ruleId to refused.reason)
    }

    @Test
    fun `AC-SHR-001-04 blocked users are not invited`() = runBlocking {
        meOwningParty()
        friend("u-luis")
        db.social().upsertBlocked(
            com.yourfinanceapp.app.core.db.BlockedUserEntity(blockId = "b-1", userId = "u-luis", username = "luis.x", firstName = "Luis", lastName = "G", profileIcon = "avatar_fox", photoVersion = null),
        )
        assertEquals("unavailable", (sharing.invite("list", "l-party", listOf("u-luis")) as SocialAnswer.Refused).reason)
    }

    @Test
    fun `AC-SHR-003-04 warning to the last person`() = runBlocking {
        meOwningParty()
        feed.row(
            "invitation", 2,
            """{"id":"i-2","kind":"list","thing_id":"l-party","inviter_id":"me","invitee_id":"u-luis","state":"pending","created_at":"2026-03-10T10:00:00Z","answered_at":null,"version":2,"thing_name":"Party","other":${person("u-luis", "Luis")}}""",
        )
        assertTrue(downloader.download())
        val warning = sharing.leaveWarning("list", "l-party")
        assertEquals(LeaveWarning(1), warning)
        assertEquals(R.string.msg_shr_leave_last, SharingMessages.leaveWarning(warning))
        // With another member, leaving hands the list over: no warning.
        member(3, "m-luis", "u-luis", "Luis", "member", "2026-03-11T10:00:00Z")
        assertTrue(downloader.download())
        assertNull(sharing.leaveWarning("list", "l-party"))
        assertNull(SharingMessages.leaveWarning(null))
    }

    @Test
    fun `AC-SHR-002-05 invitation no longer available`() {
        val gone = SocialAnswer.Refused("BR-SHR-001", "not_found")
        assertEquals(R.string.msg_shr_invitation_gone, SharingMessages.of(SharingAction.ACCEPT, gone))
        assertEquals(R.string.msg_shr_invitation_gone, SharingMessages.of(SharingAction.DECLINE, gone))
        assertEquals(R.string.msg_shr_gone, SharingMessages.of(SharingAction.LEAVE, gone))
        assertEquals(R.string.msg_shr_declined_recently, SharingMessages.of(SharingAction.INVITE, SocialAnswer.Refused("BR-SHR-008", "declined_recently")))
    }

    @Test
    fun `AC-XCT-005-02 BR-XCT-009 offline, sharing actions are refused with the reason and nothing is sent`() = runBlocking {
        meOwningParty()
        friend("u-luis")
        online = false
        val invited = sharing.invite("list", "l-party", listOf("u-luis"))
        assertEquals(SocialAnswer.Offline, invited)
        // The reason is told, short: no connection.
        val reason = org.robolectric.RuntimeEnvironment.getApplication().getString(com.yourfinanceapp.app.social.domain.SocialMessages.of(com.yourfinanceapp.app.social.domain.SocialAction.SEND_REQUEST, invited))
        assertEquals("No connection", reason)
        assertEquals(SocialAnswer.Offline, sharing.accept("i-1"))
        assertEquals(SocialAnswer.Offline, sharing.decline("i-1"))
        assertEquals(SocialAnswer.Offline, sharing.cancel("i-1"))
        assertEquals(SocialAnswer.Offline, sharing.leave("list", "l-party"))
        assertEquals(SocialAnswer.Offline, sharing.remove("list", "l-party", "u-luis"))
        assertTrue(api.calls.isEmpty())
        // What is shared stays readable.
        assertEquals(listOf("Ana"), sharing.members("list", "l-party").first().map { it.firstName })
    }

    @Test
    fun `NFR-REL-002 never a crash - a failing token or database gives an answer, not an exception`() = runBlocking {
        val http = HttpSharingApi(ApiClient(OkHttpClient(), ApiEndpoint("https://example.invalid"), { error("token store broken") }, clock))
        assertEquals(SocialAnswer.NoConnection, http.leave("list", "l-party"))
        meOwningParty()
        db.close()
        assertEquals(SocialAnswer.NoConnection, sharing.invite("list", "l-party", listOf("u-luis")))
        assertNull(sharing.leaveWarning("list", "l-party"))
    }

    @Test
    fun `FR-SHR-002 the server's refusal reaches the app as rule and reason`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"ids":["i-9"]}"""))
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"ruleId":"BR-SHR-001","messageKey":"error.br_shr_001.not_pending"}"""))
        server.enqueue(MockResponse().setResponseCode(500))
        val http = HttpSharingApi(ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token-1" }, clock))
        assertEquals(SocialAnswer.Done(listOf("i-9")), http.invite("list", "l-party", listOf("u-luis")))
        val sent = server.takeRequest()
        assertEquals("/v1/invitations", sent.path)
        assertEquals("""{"kind":"list","thingId":"l-party","userIds":["u-luis"]}""", sent.body.readUtf8())
        assertEquals(SocialAnswer.Refused("BR-SHR-001", "not_pending"), http.answer("i-9", accept = true))
        assertEquals(SocialAnswer.NoConnection, http.leave("list", "l-party"))
        server.shutdown()
    }

    @Test
    fun `FR-SHR-001 the first person invited to a list of one's own, that nobody shares yet`() = runBlocking {
        meOwningParty(); friend("u-luis")
        for ((id, owner) in listOf("l-mine" to "me", "l-other" to "u-marta")) db.shopping().upsertList(com.yourfinanceapp.app.core.db.ShoppingListEntity(id, owner, id, id, null, "COP"))
        assertEquals(SocialAnswer.Done(listOf("i-u-luis")), sharing.invite("list", "l-mine", listOf("u-luis", "u-luis")))
        for (id in listOf("l-other", "l-gone")) assertEquals("BR-SHR-001", (sharing.invite("list", id, listOf("u-luis")) as SocialAnswer.Refused).ruleId)
        assertEquals(listOf("invite list l-mine [u-luis]"), api.calls)
    }
}
