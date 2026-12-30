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
        "BR-SOC-006" to "reason", "BR-SOC-006" to "text", "BR-CPT-003" to "not_friend",
        "BR-SHR-001" to "not_owner", "BR-SHR-001" to "self", "BR-SHR-001" to "already_member", "BR-SHR-001" to "already_invited",
        "BR-SHR-001" to "not_pending", "BR-SHR-001" to "not_found", "BR-SHR-001" to "not_member", "BR-SHR-001" to "nobody",
        "BR-SHR-001" to "kind", "BR-SHR-002" to "full", "BR-SHR-003" to "not_friend", "BR-SHR-003" to "unavailable",
        "BR-GRP-004" to "too_many_groups", "BR-SHR-008" to "declined_recently",
    )

    @Test
    fun `BR-XCT-017 every social refusal has a text of its own`() {
        for ((rule, reason) in socialRefusals) assertTrue(UserMessages.hasOwnText(rule, reason), "$rule $reason")
    }

    @Test
    fun `BR-XCT-017 the code gives no social reason without a text`() {
        // Reasons written in the backend and rules sources next to this repository, when they are there.
        val roots = listOf("backend/social", "backend/sharing", "rules/social", "rules/sharing")
            .map { "../../your-finance-app/src/${it.substringBefore('/')}/src/main/kotlin/com/yourfinanceapp/${it.substringBefore('/')}/${it.substringAfter('/')}" }
            .map(::File).filter { it.isDirectory }
        val found = roots.flatMap { root -> root.walk().filter { it.extension == "kt" }.flatMap { file ->
            Regex("""(?:refused|rejected)\("(BR-[A-Z]{3}-\d{3})", "([a-z_]+)"""").findAll(file.readText()).map { it.groupValues[1] to it.groupValues[2] }.toList()
        } }.toSet()
        for ((rule, reason) in found) assertTrue(UserMessages.hasOwnText(rule, reason), "no text for $rule $reason")
    }

    @Test
    fun `BR-XCT-017 every rule the code can refuse with has a text`() {
        // Every rule id written in code (not in comments) of the rules module, the backend and this app.
        val roots = listOf(
            "../../your-finance-app/src/rules/src/main", "../../your-finance-app/src/backend/src/main/kotlin", "src/main/kotlin",
        ).map(::File).filter { it.isDirectory }
        assertTrue(roots.any { it.path == "src/main/kotlin" })
        val found = roots.flatMap { root ->
            root.walk().filter { it.extension == "kt" }.flatMap { file ->
                file.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }
                    .flatMap { line -> Regex(""""(BR-[A-Z]{3}-\d{3})"""").findAll(line).map { it.groupValues[1] }.toList() }
            }
        }.toSet()
        assertTrue(found.size > 50, "the sources were not found")
        // BR-XCT-008 is the unexpected error: its general text is the one meant for it.
        val withoutText = found.filter { rule -> !UserMessages.hasAnyText(rule) && rule != "BR-XCT-008" }
        assertEquals(emptyList(), withoutText.sorted())
    }

    @Test
    fun `BR-XCT-017 a reason without its own text gets a general one, never the key`() {
        assertEquals(R.string.msg_not_allowed, UserMessages.refusal("BR-SOC-099", "new_reason"))
        assertEquals(R.string.msg_not_saved, UserMessages.refusal("BR-XCT-008", "unexpected"))
        assertEquals(R.string.msg_c_unexpected, UserMessages.refusal("BR-XCT-008", "unexpected error"))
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

    @Test
    fun `BR-XCT-006 what waits to upload says its own cause, and nothing is blamed on the user`() {
        fun why(key: String?, failed: Boolean = true) = UserMessages.uploadReason(null, key, failed)
        assertEquals(R.string.upload_signed_out, why(com.yourfinanceapp.app.core.sync.OutboxUploader.SIGNED_OUT))
        assertEquals(R.string.upload_unexpected_answer, why(com.yourfinanceapp.app.core.sync.OutboxUploader.UNEXPECTED_ANSWER))
        assertEquals(R.string.upload_server_unreachable, why(null))
        assertEquals(R.string.pending_waiting, why(null, failed = false))
    }

    @Test
    fun `BR-XCT-017 a change that the server refused says why with the text of that case`() {
        fun why(rule: String, key: String?) = UserMessages.uploadReason(rule, key, failed = true)
        assertEquals(R.string.msg_c_rate_range, why("BR-ACC-043", "error.br_acc_043.rate"))
        assertEquals(R.string.msg_rule_acc_042, why("BR-ACC-043", "error.br_acc_043"))
        assertEquals(R.string.msg_rule_acc_004, why("BR-ACC-004", "error.br_acc_004"))
        assertEquals(R.string.msg_not_allowed, why("BR-NEW-001", null))
    }
}
