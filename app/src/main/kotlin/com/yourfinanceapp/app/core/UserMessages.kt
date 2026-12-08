package com.yourfinanceapp.app.core

import androidx.annotation.StringRes
import com.yourfinanceapp.app.R

/**
 * The text a screen shows after an action (FR-XCT-011, BR-XCT-017): plain words in the user's language,
 * never a rule id, a reason or an exception. A refusal is looked up by rule and reason; one without its
 * own text gets the general text of its kind, never the key.
 */
object UserMessages {
    @StringRes val offline = R.string.msg_offline
    @StringRes val noAnswer = R.string.msg_no_answer
    @StringRes val notSaved = R.string.msg_not_saved
    @StringRes val notAllowed = R.string.msg_not_allowed

    private val refusals: Map<String, Int> = mapOf(
        "BR-SOC-001.too_many_searches" to R.string.msg_soc_search_limit,
        "BR-SOC-002.unavailable" to R.string.msg_soc_unavailable,
        "BR-SOC-003.unavailable" to R.string.msg_soc_unavailable,
        "BR-SOC-003.self" to R.string.msg_soc_request_self,
        "BR-SOC-003.already_friends" to R.string.msg_soc_already_friends,
        "BR-SOC-003.pending" to R.string.msg_soc_request_pending,
        "BR-SOC-003.declined_recently" to R.string.msg_soc_declined_recently,
        "BR-SOC-003.not_found" to R.string.msg_soc_request_gone,
        "BR-SOC-003.not_pending" to R.string.msg_soc_request_answered,
        "BR-SOC-005.self" to R.string.msg_soc_block_self,
        "BR-SOC-005.not_found" to R.string.msg_soc_unavailable,
        "BR-SOC-006.self" to R.string.msg_soc_report_self,
        "BR-SOC-006.not_found" to R.string.msg_soc_unavailable,
        "BR-SOC-006.reason" to R.string.msg_soc_report_reason,
        "BR-SOC-006.text" to R.string.msg_soc_report_text,
        "BR-SOC-007.version" to R.string.msg_soc_terms_version,
        "BR-CPT-003.not_friend" to R.string.msg_cpt_not_friend,
        "BR-SHR-001.not_owner" to R.string.msg_shr_not_owner,
        "BR-SHR-001.self" to R.string.msg_shr_self,
        "BR-SHR-001.already_member" to R.string.msg_shr_already_member,
        "BR-SHR-001.already_invited" to R.string.msg_shr_already_invited,
        "BR-SHR-001.not_pending" to R.string.msg_shr_invitation_answered,
        "BR-SHR-001.not_found" to R.string.msg_shr_gone,
        "BR-SHR-001.not_member" to R.string.msg_shr_not_member,
        "BR-SHR-001.nobody" to R.string.msg_shr_nobody,
        "BR-SHR-001.kind" to R.string.msg_shr_gone,
        "BR-SHR-002.full" to R.string.msg_shr_full,
        "BR-SHR-003.not_friend" to R.string.msg_shr_not_friend,
        "BR-SHR-003.unavailable" to R.string.msg_soc_unavailable,
        "BR-GRP-004.too_many_groups" to R.string.msg_grp_too_many,
        "BR-SHR-008.declined_recently" to R.string.msg_shr_declined_recently,
    )

    /** Whether [ruleId] and [reason] have a text of their own (the tests check every reason the code can give). */
    fun hasOwnText(ruleId: String, reason: String?): Boolean = "$ruleId.$reason" in refusals

    @StringRes
    fun refusal(ruleId: String, reason: String?): Int = refusals["$ruleId.$reason"] ?: when (ruleId) {
        // An unexpected error: nothing was saved, and nothing was lost.
        "BR-XCT-008" -> notSaved
        else -> notAllowed
    }
}
