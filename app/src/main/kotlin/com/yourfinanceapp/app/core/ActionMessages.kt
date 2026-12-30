package com.yourfinanceapp.app.core

import androidx.annotation.StringRes
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.auth.OnlineChange
import com.yourfinanceapp.app.auth.PasswordAuthState
import com.yourfinanceapp.app.auth.SignInState
import com.yourfinanceapp.app.auth.SignOutResult
import com.yourfinanceapp.app.counterparties.domain.LinkResult
import com.yourfinanceapp.app.currencies.domain.CurrencyChange
import com.yourfinanceapp.app.settings.domain.DeletionResult
import com.yourfinanceapp.app.settings.domain.SignInAgain
import com.yourfinanceapp.rules.RuleResult

/** The actions of the domains that end with a message to the user, with the text of their success. */
enum class Action(@StringRes val done: Int) {
    HOME_CARD_ADDED(R.string.msg_done_hom_card_added),
    HOME_CARD_REMOVED(R.string.msg_done_hom_card_removed),
    HOME_CARD_PERIOD(R.string.msg_done_hom_card_period),
    HOME_CARDS_CHANGED(R.string.msg_done_hom_changed),
    ACCOUNT_CREATED(R.string.msg_done_acc_created),
    ACCOUNT_UPDATED(R.string.msg_done_acc_updated),
    ACCOUNT_DELETED(R.string.msg_done_acc_deleted),
    POCKET_CREATED(R.string.pck_created),
    POCKET_UPDATED(R.string.pck_updated),
    POCKET_DELETED(R.string.pck_deleted),
    POCKET_FILLED(R.string.pck_put_done),
    POCKET_TAKEN(R.string.pck_take_done),
    CATEGORY_CREATED(R.string.msg_done_cat_created),
    CATEGORY_UPDATED(R.string.msg_done_cat_updated),
    CATEGORY_SHOWN(R.string.msg_done_cat_shown),
    CATEGORY_HIDDEN(R.string.msg_done_cat_hidden),
    CATEGORY_DELETED(R.string.msg_done_cat_deleted),
    TAG_CREATED(R.string.msg_done_tag_created),
    TAG_UPDATED(R.string.msg_done_tag_updated),
    TAG_DELETED(R.string.msg_done_tag_deleted),
    COUNTERPARTY_CREATED(R.string.msg_done_cpt_created),
    COUNTERPARTY_RENAMED(R.string.msg_done_cpt_renamed),
    COUNTERPARTY_UNLINKED(R.string.msg_done_cpt_unlinked),
    COUNTERPARTY_DELETED(R.string.msg_done_cpt_deleted),
    DEBT_CREATED(R.string.msg_done_dbt_created),
    DEBT_RECORD_ADDED(R.string.msg_done_dbt_record_added),
    DEBTS_NETTED(R.string.net_done),
    DEBT_EXTENDED(R.string.msg_done_dbt_extended),
    DEBT_FORGIVEN(R.string.dbt_forgiven_done),
    DEBT_OWED_AGAIN(R.string.dbt_unforgiven_done),
    DEBT_DELETED(R.string.dbt_deleted),
    PART_GIVEN_UP(R.string.part_given_up),
    PART_CLASSIFIED(R.string.part_category_done),
    DEBT_MOVEMENT_DELETED(R.string.msg_done_dbt_movement_deleted),
    PLANNED_CREATED(R.string.msg_done_pln_created),
    PLANNED_UPDATED(R.string.msg_done_pln_updated),
    PLANNED_DELETED(R.string.msg_done_pln_deleted),
    PLANNED_SKIPPED(R.string.msg_done_pln_skipped),
    PLANNED_CONFIRMED(R.string.msg_done_pln_confirmed),
    INSTALLMENTS_PREPAID(R.string.msg_done_pln_prepaid),
    CARD_DEFERRED(R.string.def_done),
    CARD_DEFER_TAKEN_BACK(R.string.def_back_done),
    CARD_INSTALLMENTS_CHANGED(R.string.chg_done),
    CARD_NEW_TERM(R.string.trm_done),
    CARD_PAID(R.string.pay_done),
    CARD_STATEMENT(R.string.stm_done),
    TRANSACTION_RECORDED(R.string.msg_done_trx_recorded),
    TRANSACTION_EDITED(R.string.msg_done_trx_edited),
    TRANSACTION_RECLASSIFIED(R.string.msg_done_trx_reclassified),
    EXPENSE_REFUNDED(R.string.msg_done_trx_refunded),
    CARD_CASHBACK_RECORDED(R.string.msg_done_card_cashback),
    TRANSACTION_UNDONE(R.string.msg_done_trx_undone),
    TRANSACTION_DELETED(R.string.msg_done_trx_deleted),
    CURRENCY_ADDED(R.string.msg_done_cur_added),
    CURRENCY_REMOVED(R.string.msg_done_cur_removed),
    LOCAL_CURRENCY_CHANGED(R.string.msg_done_cur_local),
    SETTINGS_SAVED(R.string.msg_done_set_saved),
    NOTIFICATION_SETTINGS_SAVED(R.string.msg_done_not_saved),
    COUNTERPARTY_LINKED(R.string.msg_done_cpt_linked),
    USERNAME_CHANGED(R.string.msg_done_aut_username_changed),
    EMAIL_CHANGE_REQUESTED(R.string.msg_done_aut_email_requested),
    PHOTO_SET(R.string.msg_done_aut_photo_set),
    PHOTO_REMOVED(R.string.msg_done_aut_photo_removed),
    DATA_DELETED(R.string.msg_done_set_data_deleted),
    PROFILE_DELETED(R.string.msg_done_set_profile_deleted),
    PROFILE_SAVED(R.string.msg_done_aut_profile_saved),
    SIGNED_OUT(R.string.msg_done_aut_signed_out),
    BUDGET_CREATED(R.string.msg_done_bud_created),
    BUDGET_UPDATED(R.string.msg_done_bud_updated),
    BUDGET_DELETED(R.string.msg_done_bud_deleted),
    GOAL_CREATED(R.string.msg_done_gol_created),
    GOAL_UPDATED(R.string.msg_done_gol_updated),
    GOAL_DELETED(R.string.msg_done_gol_deleted),
}

/**
 * BR-XCT-017: what the user reads after each action, whatever its result type. A change saved on the
 * device is done at once, without waiting for the server; a refusal names the rule in plain words; a
 * result that needs no words (a cancelled choice, a step that continues) gives null.
 */
object ActionMessages {
    @StringRes
    fun of(action: Action, result: RuleResult<*>): Int = when (result) {
        is RuleResult.Ok -> action.done
        is RuleResult.Rejected -> UserMessages.refusal(result.violation.ruleId, result.violation.detail)
    }

    @StringRes
    fun of(action: Action, change: CurrencyChange): Int = when (change) {
        CurrencyChange.Done -> action.done
        is CurrencyChange.Refused -> UserMessages.refusal(change.ruleId, change.reason)
        CurrencyChange.NoConnection -> UserMessages.noAnswer
    }

    @StringRes
    fun of(link: LinkResult): Int = when (link) {
        is LinkResult.Linked -> Action.COUNTERPARTY_LINKED.done
        is LinkResult.Refused -> UserMessages.refusal(link.ruleId, link.reason)
        LinkResult.NoConnection -> UserMessages.noAnswer
        LinkResult.WaitingUpload -> R.string.msg_cpt_link_waiting
    }

    @StringRes
    fun of(action: Action, change: OnlineChange): Int = when (change) {
        OnlineChange.Done -> action.done
        is OnlineChange.Rejected -> UserMessages.refusal(change.ruleId, change.detail)
        OnlineChange.Offline -> UserMessages.offline
        is OnlineChange.ConfirmFirst -> change.notice.text
        OnlineChange.Failed -> UserMessages.noAnswer
    }

    @StringRes
    fun of(action: Action, deletion: DeletionResult): Int = when (deletion) {
        DeletionResult.Done -> action.done
        DeletionResult.Offline -> UserMessages.offline
        is DeletionResult.NotSignedInAgain -> if (deletion.outcome == SignInAgain.CANCELLED) R.string.msg_set_not_signed_in_again else of(deletion.outcome)
        DeletionResult.SignInExpired -> UserMessages.refusal("BR-SET-008", null)
        DeletionResult.Failed -> R.string.msg_set_deletion_failed
    }

    /** Why signing in again did not work; one that worked has nothing to say. */
    @StringRes
    fun of(signedIn: SignInAgain): Int = when (signedIn) {
        SignInAgain.WRONG_PASSWORD -> R.string.msg_aut_wrong_password
        SignInAgain.OTHER_ACCOUNT -> R.string.msg_aut_other_google
        SignInAgain.OFFLINE -> UserMessages.offline
        else -> R.string.msg_aut_not_completed
    }

    @StringRes
    fun of(signOut: SignOutResult): Int = when (signOut) {
        SignOutResult.SignedOut -> Action.SIGNED_OUT.done
        is SignOutResult.ConfirmLoss -> R.string.msg_aut_sign_out_loses
    }

    /** Null when signing in goes on (signed in, or the profile is asked). */
    @StringRes
    fun of(state: PasswordAuthState): Int? = when (state) {
        is PasswordAuthState.SignedIn, PasswordAuthState.NeedsProfile -> null
        PasswordAuthState.VerificationSent -> R.string.msg_aut_verification_sent
        PasswordAuthState.NotVerified -> R.string.msg_aut_not_verified
        is PasswordAuthState.Rejected -> UserMessages.refusal(state.ruleId, state.field)
        PasswordAuthState.WrongCredentials -> UserMessages.refusal("BR-AUT-006", null)
        PasswordAuthState.EmailUnavailable -> R.string.msg_aut_email_unavailable
        is PasswordAuthState.TryLater -> R.string.msg_aut_try_later
        PasswordAuthState.Offline -> R.string.msg_offline
        PasswordAuthState.Unavailable -> R.string.msg_aut_unavailable
    }

    /** Null when signing in goes on, or the user cancelled the choice of account. */
    @StringRes
    fun of(state: SignInState): Int? = when (state) {
        is SignInState.SignedIn -> if (state.passwordReplaced) R.string.auth_password_replaced else null
        is SignInState.NeedsProfile -> if (state.passwordReplaced) R.string.auth_password_replaced else null
        is SignInState.Rejected -> UserMessages.refusal(state.ruleId, state.field)
        SignInState.Cancelled -> null
        SignInState.NotConfigured -> R.string.msg_aut_google_unavailable
        is SignInState.GoogleFailed -> R.string.msg_aut_google_failed
        SignInState.Unavailable -> R.string.msg_aut_unavailable
    }
}
