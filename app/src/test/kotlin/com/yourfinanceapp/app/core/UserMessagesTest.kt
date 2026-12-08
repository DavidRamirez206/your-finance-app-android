package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.social.domain.SocialAction
import com.yourfinanceapp.app.social.domain.SocialMessages
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** BR-XCT-017: every result of an action reaches the user as words of their own language. */
class UserMessagesTest {
    /** Every refusal of the social domain and of counterparty links, as the rules module and the server give them. */
    private val socialRefusals = listOf(
        "BR-SOC-001" to "too_many_searches", "BR-SOC-002" to "unavailable",
        "BR-SOC-003" to "self", "BR-SOC-003" to "unavailable", "BR-SOC-003" to "already_friends", "BR-SOC-003" to "pending",
        "BR-SOC-003" to "declined_recently", "BR-SOC-003" to "not_found", "BR-SOC-003" to "not_pending",
        "BR-SOC-005" to "self", "BR-SOC-005" to "not_found", "BR-SOC-006" to "self", "BR-SOC-006" to "not_found",
        "BR-SOC-006" to "reason", "BR-SOC-006" to "text", "BR-SOC-007" to "version", "BR-CPT-003" to "not_friend",
    )

    @Test
    fun `BR-XCT-017 every social refusal has a text of its own`() {
        for ((rule, reason) in socialRefusals) assertTrue(UserMessages.hasOwnText(rule, reason), "$rule $reason")
    }

    @Test
    fun `BR-XCT-017 the code gives no social reason without a text`() {
        // Reasons written in the backend and rules sources next to this repository, when they are there.
        val roots = listOf("../../your-finance-app/src/backend/src/main/kotlin/com/yourfinanceapp/backend/social", "../../your-finance-app/src/rules/src/main/kotlin/com/yourfinanceapp/rules/social")
            .map(::File).filter { it.isDirectory }
        val found = roots.flatMap { root -> root.walk().filter { it.extension == "kt" }.flatMap { file ->
            Regex("""(?:refused|rejected)\("(BR-[A-Z]{3}-\d{3})", "([a-z_]+)"""").findAll(file.readText()).map { it.groupValues[1] to it.groupValues[2] }.toList()
        } }.toSet()
        for ((rule, reason) in found) assertTrue(UserMessages.hasOwnText(rule, reason), "no text for $rule $reason")
    }

    @Test
    fun `BR-XCT-017 a reason without its own text gets a general one, never the key`() {
        assertEquals(R.string.msg_not_allowed, UserMessages.refusal("BR-SOC-099", "new_reason"))
        assertEquals(R.string.msg_not_saved, UserMessages.refusal("BR-XCT-008", "unexpected error"))
    }

    @Test
    fun `BR-XCT-017 success, refusal, offline and no answer each say something different`() {
        assertEquals(R.string.msg_soc_request_sent, SocialMessages.of(SocialAction.SEND_REQUEST, SocialAnswer.Done("r-1")))
        assertEquals(R.string.msg_soc_already_friends, SocialMessages.of(SocialAction.SEND_REQUEST, SocialAnswer.Refused("BR-SOC-003", "already_friends")))
        assertEquals(R.string.msg_offline, SocialMessages.of(SocialAction.BLOCK, SocialAnswer.Offline))
        assertEquals(R.string.msg_no_answer, SocialMessages.of(SocialAction.BLOCK, SocialAnswer.NoConnection))
        assertEquals(null, SocialMessages.problem(SocialAnswer.Done(Unit)))
        assertEquals(SocialAction.entries.size, SocialAction.entries.map { it.done }.toSet().size)
    }
}
