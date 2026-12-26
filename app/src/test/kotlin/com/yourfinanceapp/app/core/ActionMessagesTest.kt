package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.auth.AuthNotice
import com.yourfinanceapp.app.auth.OnlineChange
import com.yourfinanceapp.app.auth.PasswordAuthState
import com.yourfinanceapp.app.auth.SignInState
import com.yourfinanceapp.app.auth.SignOutResult
import com.yourfinanceapp.app.counterparties.domain.LinkResult
import com.yourfinanceapp.app.currencies.domain.CurrencyChange
import com.yourfinanceapp.app.settings.domain.DeletionResult
import com.yourfinanceapp.app.settings.domain.SignInAgain
import com.yourfinanceapp.rules.RuleResult
import org.junit.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** BR-XCT-017, FR-XCT-011: every action of the domains built first reports its result in words. */
class ActionMessagesTest {
    @Test
    fun `BR-XCT-017 every action has its own success text`() {
        assertEquals(Action.entries.size, Action.entries.map { it.done }.toSet().size)
    }

    @Test
    fun `BR-XCT-017 a change saved on the device is done at once, a refusal names the rule`() {
        assertEquals(R.string.msg_done_trx_recorded, ActionMessages.of(Action.TRANSACTION_RECORDED, RuleResult.ok("t-1")))
        assertEquals(
            R.string.msg_c_not_latest,
            ActionMessages.of(Action.TRANSACTION_DELETED, RuleResult.rejected("BR-TRX-010", "only the latest transaction of every affected account can be edited or deleted")),
        )
        assertEquals(R.string.msg_rule_xct_008_not_found, ActionMessages.of(Action.ACCOUNT_UPDATED, RuleResult.rejected("BR-XCT-008", "not_found")))
        assertEquals(R.string.msg_not_saved, ActionMessages.of(Action.ACCOUNT_UPDATED, RuleResult.rejected("BR-XCT-008", "unexpected")))
    }

    @Test
    fun `BR-XCT-017 online results`() {
        assertEquals(R.string.msg_done_cur_added, ActionMessages.of(Action.CURRENCY_ADDED, CurrencyChange.Done))
        assertEquals(R.string.msg_c_currency_account, ActionMessages.of(Action.CURRENCY_REMOVED, CurrencyChange.Refused("BR-CUR-004", "account", "Wallet")))
        assertEquals(UserMessages.noAnswer, ActionMessages.of(Action.CURRENCY_ADDED, CurrencyChange.NoConnection))
        assertEquals(R.string.msg_done_cpt_linked, ActionMessages.of(LinkResult.Linked("luis.x")))
        assertEquals(R.string.msg_cpt_link_waiting, ActionMessages.of(LinkResult.WaitingUpload))
        assertEquals(R.string.msg_cpt_not_friend, ActionMessages.of(LinkResult.Refused("BR-CPT-003", "not_friend")))
        assertEquals(UserMessages.offline, ActionMessages.of(Action.USERNAME_CHANGED, OnlineChange.Offline))
        assertEquals(R.string.auth_email_change_signs_out, ActionMessages.of(Action.EMAIL_CHANGE_REQUESTED, OnlineChange.ConfirmFirst(AuthNotice.EMAIL_CHANGE_SIGNS_OUT)))
        assertEquals(R.string.msg_c_username_format, ActionMessages.of(Action.USERNAME_CHANGED, OnlineChange.Rejected("BR-AUT-007", "username")))
    }

    @Test
    fun `BR-SET-008 deletions say whether anything was deleted`() {
        assertEquals(R.string.msg_done_set_data_deleted, ActionMessages.of(Action.DATA_DELETED, DeletionResult.Done))
        assertEquals(UserMessages.offline, ActionMessages.of(Action.DATA_DELETED, DeletionResult.Offline))
        assertEquals(R.string.msg_rule_set_008, ActionMessages.of(Action.PROFILE_DELETED, DeletionResult.SignInExpired))
        assertEquals(R.string.msg_set_deletion_failed, ActionMessages.of(Action.PROFILE_DELETED, DeletionResult.Failed))
    }

    @Test
    fun `BR-AUT-006 signing in tells what happened, the same for a wrong email or password`() {
        assertEquals(R.string.msg_rule_aut_006, ActionMessages.of(PasswordAuthState.WrongCredentials))
        assertEquals(R.string.msg_aut_verification_sent, ActionMessages.of(PasswordAuthState.VerificationSent))
        assertEquals(R.string.msg_aut_try_later, ActionMessages.of(PasswordAuthState.TryLater(Instant.EPOCH)))
        assertEquals(R.string.msg_rule_aut_001_email, ActionMessages.of(PasswordAuthState.Rejected("BR-AUT-001", "email")))
        assertNull(ActionMessages.of(PasswordAuthState.NeedsProfile))
        assertNull(ActionMessages.of(SignInState.Cancelled))
        assertEquals(R.string.msg_aut_unavailable, ActionMessages.of(SignInState.Unavailable))
        assertEquals(R.string.msg_aut_sign_out_loses, ActionMessages.of(SignOutResult.ConfirmLoss(2)))
    }

    @Test
    fun `BR-XCT-017 every result of the account, the deletion and signing in has its words`() {
        val profile = com.yourfinanceapp.app.auth.Profile("u-1", "ana", "Ana", "Pérez", "a@x.co", "CO", "COP")
        assertEquals(Action.USERNAME_CHANGED.done, ActionMessages.of(Action.USERNAME_CHANGED, OnlineChange.Done))
        assertEquals(UserMessages.noAnswer, ActionMessages.of(Action.USERNAME_CHANGED, OnlineChange.Failed))
        assertEquals(R.string.msg_set_not_signed_in_again, ActionMessages.of(Action.DATA_DELETED, DeletionResult.NotSignedInAgain(SignInAgain.CANCELLED)))
        // Why signing in again did not work is said, before deleting and without the PIN.
        mapOf(
            SignInAgain.WRONG_PASSWORD to R.string.msg_aut_wrong_password, SignInAgain.OTHER_ACCOUNT to R.string.msg_aut_other_google,
            SignInAgain.OFFLINE to R.string.msg_offline, SignInAgain.FAILED to R.string.msg_aut_not_completed,
        ).forEach { (outcome, text) ->
            assertEquals(text, ActionMessages.of(outcome))
            assertEquals(text, ActionMessages.of(Action.PROFILE_DELETED, DeletionResult.NotSignedInAgain(outcome)))
        }
        assertEquals(Action.SIGNED_OUT.done, ActionMessages.of(com.yourfinanceapp.app.auth.SignOutResult.SignedOut))
        assertEquals(R.string.msg_aut_sign_out_loses, ActionMessages.of(com.yourfinanceapp.app.auth.SignOutResult.ConfirmLoss(2)))
        assertEquals(null, ActionMessages.of(PasswordAuthState.SignedIn(profile)))
        assertEquals(null, ActionMessages.of(PasswordAuthState.NeedsProfile))
        assertEquals(R.string.msg_aut_verification_sent, ActionMessages.of(PasswordAuthState.VerificationSent))
        assertEquals(R.string.msg_aut_not_verified, ActionMessages.of(PasswordAuthState.NotVerified))
        assertEquals(R.string.msg_aut_email_unavailable, ActionMessages.of(PasswordAuthState.EmailUnavailable))
        assertEquals(R.string.msg_aut_try_later, ActionMessages.of(PasswordAuthState.TryLater(java.time.Instant.EPOCH)))
        assertEquals(R.string.msg_aut_unavailable, ActionMessages.of(PasswordAuthState.Unavailable))
        assertEquals(UserMessages.refusal("BR-AUT-007", "username"), ActionMessages.of(PasswordAuthState.Rejected("BR-AUT-007", "username")))
        assertEquals(R.string.auth_password_replaced, ActionMessages.of(com.yourfinanceapp.app.auth.SignInState.SignedIn(profile, passwordReplaced = true)))
        assertEquals(null, ActionMessages.of(com.yourfinanceapp.app.auth.SignInState.SignedIn(profile)))
        assertEquals(R.string.auth_password_replaced, ActionMessages.of(com.yourfinanceapp.app.auth.SignInState.NeedsProfile("Ana", "Pérez", passwordReplaced = true)))
        assertEquals(null, ActionMessages.of(com.yourfinanceapp.app.auth.SignInState.NeedsProfile("Ana", "Pérez")))
        assertEquals(UserMessages.refusal("BR-AUT-007", null), ActionMessages.of(com.yourfinanceapp.app.auth.SignInState.Rejected("BR-AUT-007", null)))
        assertEquals(null, ActionMessages.of(com.yourfinanceapp.app.auth.SignInState.Cancelled))
        assertEquals(R.string.msg_aut_google_unavailable, ActionMessages.of(com.yourfinanceapp.app.auth.SignInState.NotConfigured))
        assertEquals(R.string.msg_aut_unavailable, ActionMessages.of(com.yourfinanceapp.app.auth.SignInState.Unavailable))
    }
}
