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

    /** DEC-140: shown while an online change is on its way. */
    @StringRes val sending = R.string.msg_sending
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
        // DEC-140: an online change that got no answer in time; nothing is queued.
        "BR-XCT-009.not_saved" to R.string.msg_not_saved,
        "BR-DBT-012.pending" to R.string.msg_dbt_linked_pending,
        "BR-DBT-013.adjust" to R.string.msg_dbt_linked_adjust,
        "BR-DBT-014.online_only" to R.string.msg_offline,
        "BR-GRP-003.already_split" to R.string.msg_grp_split_already,
        "BR-GRP-003.accepted" to R.string.msg_grp_split_accepted,
        "BR-GRP-003.answered" to R.string.msg_grp_split_answered,
        "BR-GRP-003.expense_deleted" to R.string.msg_grp_split_expense_deleted,
        "BR-GRP-003.payer_account" to R.string.msg_grp_split_payer_account,
        "BR-GRP-003.not_member" to R.string.msg_grp_split_not_member,
        "BR-GRP-003.nobody" to R.string.msg_grp_split_nobody,
        "BR-SHR-008.declined_recently" to R.string.msg_shr_declined_recently,
        "BR-AUT-001.email" to R.string.msg_rule_aut_001_email,
        "BR-AUT-011.content" to R.string.msg_rule_aut_011_content,
        "BR-AUT-011.size" to R.string.msg_rule_aut_011_size,
        "BR-AUT-011.pixels" to R.string.msg_rule_aut_011_pixels,
        "BR-AUT-011.compression" to R.string.msg_rule_aut_011_compression,
        "BR-AUT-011.unsupported_device" to R.string.msg_rule_aut_011_unsupported_device,
        "BR-XCT-020.line_break" to R.string.msg_rule_xct_020_line_break,
        "BR-XCT-020.invisible" to R.string.msg_rule_xct_020_invisible,
        "BR-AUT-001.country" to R.string.msg_rule_aut_001_country,
        "BR-AUT-001.localCurrency" to R.string.msg_rule_aut_001_localcurrency,
        "BR-AUT-012.email" to R.string.msg_rule_aut_001_email,
        "BR-AUT-012.country" to R.string.msg_rule_aut_001_country,
        "BR-AUT-012.localCurrency" to R.string.msg_rule_aut_001_localcurrency,
        "BR-XCT-008.not_found" to R.string.msg_rule_xct_008_not_found,
    )

    /** One text per rule, for reasons that are not codes the user can be told apart (the domains built first). */
    private val rules: Map<String, Int> = mapOf(
        "BR-ACC-001" to R.string.msg_rule_acc_001,
        "BR-ACC-002" to R.string.msg_rule_acc_002,
        "BR-ACC-003" to R.string.msg_rule_acc_003,
        "BR-ACC-004" to R.string.msg_rule_acc_004,
        "BR-ACC-006" to R.string.msg_rule_acc_006,
        "BR-ACC-007" to R.string.msg_rule_acc_007,
        "BR-ACC-018" to R.string.msg_rule_acc_018,
        "BR-ACC-019" to R.string.msg_rule_acc_019,
        "BR-ACC-020" to R.string.msg_rule_acc_020,
        "BR-ACC-021" to R.string.msg_rule_acc_021,
        "BR-ACC-026" to R.string.msg_rule_acc_026,
        "BR-GRP-001" to R.string.msg_rule_grp_001,
        "BR-GRP-002" to R.string.msg_rule_grp_002,
        "BR-GRP-003" to R.string.msg_rule_grp_003,
        "BR-SHP-001" to R.string.msg_rule_shp_001,
        "BR-SHP-002" to R.string.msg_rule_shp_002,
        "BR-SHP-005" to R.string.msg_rule_shp_005,
        "BR-XCT-005" to R.string.msg_rule_xct_005,
        // BR-XCT-009: the change needs a connection.
        "BR-XCT-009" to R.string.msg_offline,
        "BR-ACC-008" to R.string.msg_rule_acc_008,
        "BR-ACC-009" to R.string.msg_rule_acc_009,
        "BR-ACC-010" to R.string.msg_rule_acc_010,
        "BR-ACC-011" to R.string.msg_rule_acc_011,
        "BR-ACC-016" to R.string.msg_rule_acc_016,
        "BR-AUT-001" to R.string.msg_rule_aut_001,
        "BR-AUT-002" to R.string.msg_rule_aut_002,
        "BR-AUT-003" to R.string.msg_rule_aut_003,
        "BR-AUT-004" to R.string.msg_rule_aut_004,
        "BR-AUT-006" to R.string.msg_rule_aut_006,
        "BR-AUT-007" to R.string.msg_rule_aut_007,
        "BR-AUT-011" to R.string.msg_rule_aut_011,
        "BR-XCT-018" to R.string.msg_rule_xct_018,
        "BR-AUT-012" to R.string.msg_rule_aut_012,
        "BR-AUT-013" to R.string.msg_rule_aut_013,
        "BR-BUD-001" to R.string.msg_rule_bud_001,
        "BR-BUD-002" to R.string.msg_rule_bud_002,
        "BR-CAT-001" to R.string.msg_rule_cat_001,
        "BR-CAT-002" to R.string.msg_rule_cat_002,
        "BR-CAT-003" to R.string.msg_rule_cat_003,
        "BR-CAT-004" to R.string.msg_rule_cat_004,
        "BR-CAT-006" to R.string.msg_rule_cat_006,
        "BR-CAT-007" to R.string.msg_rule_cat_007,
        "BR-CAT-008" to R.string.msg_rule_cat_008,
        "BR-CAT-010" to R.string.msg_rule_cat_010,
        "BR-CPT-001" to R.string.msg_rule_cpt_001,
        "BR-CPT-004" to R.string.msg_rule_cpt_004,
        "BR-CUR-004" to R.string.msg_rule_cur_004,
        "BR-DBT-001" to R.string.msg_rule_dbt_001,
        "BR-DBT-003" to R.string.msg_rule_dbt_003,
        "BR-DBT-004" to R.string.msg_rule_dbt_004,
        "BR-DBT-005" to R.string.msg_rule_dbt_005,
        "BR-DBT-007" to R.string.msg_rule_dbt_007,
        "BR-DBT-009" to R.string.msg_rule_dbt_009,
        "BR-DBT-010" to R.string.msg_rule_dbt_010,
        "BR-DBT-012" to R.string.msg_rule_dbt_012,
        "BR-DBT-013" to R.string.msg_rule_dbt_013,
        "BR-DBT-014" to R.string.msg_rule_dbt_014,
        "BR-HOM-001" to R.string.msg_rule_hom_001,
        "BR-HOM-002" to R.string.msg_rule_hom_002,
        "BR-HOM-004" to R.string.msg_rule_hom_004,
        "BR-GOL-001" to R.string.msg_rule_gol_001,
        "BR-GOL-002" to R.string.msg_rule_gol_002,
        "BR-GOL-004" to R.string.msg_rule_gol_004,
        "BR-GOL-005" to R.string.msg_rule_gol_005,
        "BR-GOL-006" to R.string.msg_rule_gol_006,
        "BR-NOT-001" to R.string.msg_rule_not_001,
        "BR-NOT-005" to R.string.msg_rule_not_005,
        "BR-NOT-006" to R.string.msg_rule_not_006,
        "BR-PLN-001" to R.string.msg_rule_pln_001,
        "BR-PLN-002" to R.string.msg_rule_pln_002,
        "BR-PLN-004" to R.string.msg_rule_pln_004,
        "BR-PLN-005" to R.string.msg_rule_pln_005,
        "BR-PLN-006" to R.string.msg_rule_pln_006,
        "BR-PLN-010" to R.string.msg_rule_pln_010,
        "BR-PLN-011" to R.string.msg_rule_pln_011,
        "BR-PLN-013" to R.string.msg_rule_pln_013,
        "BR-PLN-015" to R.string.msg_rule_pln_015,
        "BR-PLN-016" to R.string.msg_rule_pln_016,
        "BR-PLN-017" to R.string.msg_rule_pln_017,
        "BR-SET-003" to R.string.msg_rule_set_003,
        "BR-SET-004" to R.string.msg_rule_set_004,
        "BR-SET-005" to R.string.msg_rule_set_005,
        "BR-SET-008" to R.string.msg_rule_set_008,
        "BR-SET-009" to R.string.msg_rule_set_009,
        "BR-SET-010" to R.string.msg_rule_set_010,
        "BR-TAG-001" to R.string.msg_rule_tag_001,
        "BR-TAG-002" to R.string.msg_rule_tag_002,
        "BR-TRX-001" to R.string.msg_rule_trx_001,
        "BR-TRX-002" to R.string.msg_rule_trx_002,
        "BR-TRX-003" to R.string.msg_rule_trx_003,
        "BR-TRX-004" to R.string.msg_rule_trx_004,
        "BR-TRX-005" to R.string.msg_rule_trx_005,
        "BR-TRX-006" to R.string.msg_rule_trx_006,
        "BR-TRX-010" to R.string.msg_rule_trx_010,
        "BR-TRX-012" to R.string.msg_rule_trx_012,
        "BR-TRX-019" to R.string.msg_rule_trx_019,
        "BR-TRX-022" to R.string.msg_rule_trx_022,
        "BR-TRX-023" to R.string.msg_rule_trx_023,
        "BR-TRX-024" to R.string.msg_rule_trx_024,
        "BR-TRX-026" to R.string.msg_rule_trx_026,
        "BR-WAR-001" to R.string.msg_rule_war_001,
        "BR-XCT-001" to R.string.msg_rule_xct_001,
        "BR-XCT-004" to R.string.msg_rule_xct_004,
        "BR-XCT-007" to R.string.msg_rule_xct_007,
    )

    /** Whether [ruleId] and [reason] have a text of their own (the tests check every reason the code can give). */
    /** Whether [ruleId] has some text: for the rule as a whole or for one of its reasons. */
    fun hasAnyText(ruleId: String): Boolean = ruleId in rules || refusals.keys.any { it.startsWith("$ruleId.") }

    fun hasOwnText(ruleId: String, reason: String?): Boolean = "$ruleId.$reason" in refusals || ruleId in rules

    @StringRes
    fun refusal(ruleId: String, reason: String?): Int = refusals["$ruleId.$reason"] ?: rules[ruleId] ?: when (ruleId) {
        // An unexpected error: nothing was saved, and nothing was lost.
        "BR-XCT-008" -> notSaved
        else -> notAllowed
    }
}
