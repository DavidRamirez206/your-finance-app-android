package com.yourfinanceapp.app.social.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.BlockedUserEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.FriendRequestEntity
import com.yourfinanceapp.app.social.data.ProfileView
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.social.data.SocialApi
import com.yourfinanceapp.app.social.data.TermsState
import com.yourfinanceapp.app.social.data.UserPage
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.social.Reports
import com.yourfinanceapp.rules.social.UserSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

/**
 * Search, profiles, friends, blocks, reports and terms of use (FR-SOC-001 to FR-SOC-008). Every change
 * goes to the server; the device learns its outcome from the change feed, downloaded right after it
 * ([refresh]), and the screens observe the local tables.
 */
class SocialUseCases(
    private val db: AppDatabase,
    private val api: SocialApi,
    private val refresh: suspend () -> Unit,
) {
    fun friends(): Flow<List<FriendEntity>> = db.social().observeFriends()

    /** Requests waiting for the user's answer. */
    fun received(): Flow<List<FriendRequestEntity>> = db.social().observePending(incoming = true)

    /** Requests the user sent that are still pending. */
    fun sent(): Flow<List<FriendRequestEntity>> = db.social().observePending(incoming = false)

    fun blocked(): Flow<List<BlockedUserEntity>> = db.social().observeBlocked()

    /** BR-SOC-001: an empty query lists nobody and asks nothing. */
    suspend fun search(query: String, page: Int = 0): SocialAnswer<UserPage> {
        if (UserSearch.fragments(query).isEmpty()) return SocialAnswer.Done(UserPage(emptyList(), false))
        return guarded { api.search(query, page) }
    }

    suspend fun profile(userId: String): SocialAnswer<ProfileView> = guarded { api.profile(userId) }

    suspend fun sendRequest(userId: String): SocialAnswer<String> = changing { api.sendRequest(userId) }

    suspend fun accept(requestId: String): SocialAnswer<Unit> = changing { api.answer(requestId, accept = true) }

    suspend fun decline(requestId: String): SocialAnswer<Unit> = changing { api.answer(requestId, accept = false) }

    suspend fun cancel(requestId: String): SocialAnswer<Unit> = changing { api.cancel(requestId) }

    suspend fun unfriend(userId: String): SocialAnswer<Unit> = changing { api.unfriend(userId) }

    suspend fun block(userId: String): SocialAnswer<Unit> = changing { api.block(userId) }

    suspend fun unblock(userId: String): SocialAnswer<Unit> = changing { api.unblock(userId) }

    /** BR-SOC-006: reason and text are checked here first; nothing is sent when they are wrong. */
    suspend fun report(userId: String, reason: String?, text: String?): SocialAnswer<Unit> {
        val report = when (val checked = Reports.check(reason, text)) {
            is RuleResult.Rejected -> return SocialAnswer.Refused(checked.violation.ruleId, checked.violation.detail)
            is RuleResult.Ok -> checked.value
        }
        return guarded { api.report(userId, report.reason.code, report.text) }
    }

    suspend fun terms(): SocialAnswer<TermsState> = guarded { api.terms() }

    suspend fun acceptTerms(version: Int): SocialAnswer<Unit> = guarded { api.acceptTerms(version) }

    private suspend fun <T> changing(call: suspend () -> SocialAnswer<T>): SocialAnswer<T> {
        val answer = guarded(call)
        if (answer is SocialAnswer.Done) {
            // The change is on the server already; a failed download is repaired by the next sync.
            guarded { refresh(); SocialAnswer.Done(Unit) }
        }
        return answer
    }

    private suspend fun <T> guarded(call: suspend () -> SocialAnswer<T>): SocialAnswer<T> = try {
        call()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        SocialAnswer.NoConnection
    }
}
