package com.yourfinanceapp.app.ui.social

import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.social.data.ProfileView
import com.yourfinanceapp.app.social.data.PublicProfile
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.social.data.SocialApi
import com.yourfinanceapp.app.social.data.TermsState
import com.yourfinanceapp.app.social.data.UserPage
import com.yourfinanceapp.app.social.domain.SocialAction
import com.yourfinanceapp.app.social.domain.SocialUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Test
import org.robolectric.shadows.ShadowLooper
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A touch while an action is on its way sends nothing more (concurrency of the social screens). */
class SocialConcurrencyTest : DatabaseTest() {
    /** Every change waits for [gate]; the calls are counted as they arrive. */
    private class SlowSocial : SocialApi {
        val calls = mutableListOf<String>()
        var gate = CompletableDeferred<Unit>()

        private suspend fun <T> slow(call: String, value: T): SocialAnswer<T> {
            calls += call
            gate.await()
            return SocialAnswer.Done(value)
        }

        override suspend fun search(query: String, page: Int) = SocialAnswer.Done(UserPage(emptyList(), false))
        override suspend fun profile(userId: String) =
            SocialAnswer.Done(ProfileView(PublicProfile(userId, "luis.x", "Luis", "Gómez", "avatar_fox", null), "none", null))
        override suspend fun sendRequest(userId: String) = slow("send $userId", "req-1")
        override suspend fun answer(requestId: String, accept: Boolean) = slow("answer $requestId $accept", Unit)
        override suspend fun cancel(requestId: String) = slow("cancel $requestId", Unit)
        override suspend fun unfriend(userId: String) = slow("unfriend $userId", Unit)
        override suspend fun block(userId: String) = slow("block $userId", Unit)
        override suspend fun unblock(userId: String) = slow("unblock $userId", Unit)
        override suspend fun report(userId: String, reason: String, text: String?) = slow("report $userId", Unit)
        override suspend fun terms() = SocialAnswer.Done(TermsState(1, null, true))
        override suspend fun acceptTerms(version: Int) = SocialAnswer.Done(Unit)
    }

    private val api = SlowSocial()
    private val social by lazy { SocialUseCases(db, api, { true }) { } }

    private fun idle() = ShadowLooper.idleMainLooper()

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < deadline) { idle(); Thread.sleep(10) }
        idle()
    }

    @Test
    fun `AC-SOC-003-01 a second touch on add friend while the first is on its way sends nothing`() {
        val model = UserProfileViewModel(social, db, ApiClient(OkHttpClient(), ApiEndpoint("http://localhost"), { null }, clock))
        val answers = mutableListOf<Boolean>()
        model.act(SocialAction.SEND_REQUEST, "u-luis") { _, error -> answers += error }
        waitFor { api.calls.isNotEmpty() }
        assertTrue(model.busy.value)
        // Three more touches while the server has not answered.
        repeat(3) { model.act(SocialAction.SEND_REQUEST, "u-luis") { _, error -> answers += error } }
        model.report("u-luis", "spam", null) { _, error -> answers += error }
        idle()
        assertEquals(listOf("send u-luis"), api.calls)
        api.gate.complete(Unit)
        waitFor { !model.busy.value }
        assertEquals(listOf(false), answers)
        assertFalse(model.busy.value)
        // Once answered, the next touch goes through.
        model.act(SocialAction.BLOCK, "u-luis") { _, error -> answers += error }
        waitFor { !model.busy.value && answers.size == 2 }
        assertEquals(listOf("send u-luis", "block u-luis"), api.calls)
    }

    @Test
    fun `AC-SOC-004-01 accepting twice and declining while the first answer is on its way sends one answer`() {
        val sharing = com.yourfinanceapp.app.sharing.domain.SharingUseCases(db, NoSharing, { true }) { }
        val model = FriendsViewModel(social, sharing, ApiClient(OkHttpClient(), ApiEndpoint("http://localhost"), { null }, clock))
        val answers = mutableListOf<Boolean>()
        model.accept("r-1") { _, error -> answers += error }
        waitFor { api.calls.isNotEmpty() }
        assertEquals("ACCEPT", model.busy.value)
        model.accept("r-1") { _, error -> answers += error }
        model.decline("r-1") { _, error -> answers += error }
        model.unblock("u-juan") { _, error -> answers += error }
        idle()
        assertEquals(listOf("answer r-1 true"), api.calls)
        api.gate.complete(Unit)
        waitFor { model.busy.value == null && answers.isNotEmpty() }
        assertEquals(listOf(false), answers)
    }

    @Test
    fun `AC-SOC-002-01 a failed action frees the buttons too`() = runBlocking {
        val model = UserProfileViewModel(social, db, ApiClient(OkHttpClient(), ApiEndpoint("http://localhost"), { null }, clock))
        api.gate.completeExceptionally(IllegalStateException("broken"))
        model.act(SocialAction.UNFRIEND, "u-luis") { _, _ -> }
        waitFor { !model.busy.value }
        assertFalse(model.busy.value)
    }
}

/** Sharing is not used by these tests. */
private object NoSharing : com.yourfinanceapp.app.sharing.data.SharingApi {
    override suspend fun invite(kind: String, thingId: String, userIds: List<String>) = SocialAnswer.Done(emptyList<String>())
    override suspend fun answer(invitationId: String, accept: Boolean) = SocialAnswer.Done(Unit)
    override suspend fun cancel(invitationId: String) = SocialAnswer.Done(Unit)
    override suspend fun leave(kind: String, thingId: String) = SocialAnswer.Done(Unit)
    override suspend fun remove(kind: String, thingId: String, userId: String) = SocialAnswer.Done(Unit)
}
