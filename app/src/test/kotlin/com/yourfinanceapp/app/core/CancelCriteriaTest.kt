package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.ui.accounts.AccountForm
import com.yourfinanceapp.app.ui.shell.BackGuard
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * BR-XCT-010: a change is checked before the user confirms, and that check writes nothing; leaving a form with
 * something typed asks first. So cancelling, or declining the confirmation, leaves the data as it was.
 */
class CancelCriteriaTest : DatabaseTest() {
    private val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions) }
    private val rent = "cat-rent"

    private fun wallet(color: String = "#2e7d32") = AccountInput(name = "Wallet", description = "Cash", type = AccountType.CASH, currency = "COP", color = color, initialBalanceMinor = 50_000)

    /** A form the user loaded and then typed in, watched as the screen does. */
    private fun typed(form: AccountForm, guard: BackGuard, change: AccountForm.() -> Unit) {
        guard.watch(form)
        guard.touched()
        form.change()
        assertTrue(guard.dirty(), "leaving asks first")
    }

    private fun gym(account: String) = PlannedPaymentInput(
        type = TransactionType.EXPENSE, name = "Gym", categoryId = rent, accountId = account, amountMinor = 12_000_000, currency = "COP",
        paymentMethod = PaymentMethod.CASH, paymentDate = LocalDate.parse("2026-03-20"),
    )

    @Test
    fun `AC-ACC-001-11 cancelling a filled new account and confirming creates nothing`() = runBlocking {
        val form = AccountForm(NumberFormat.DOT_COMMA)
        typed(form, BackGuard()) { name = "Wallet"; description = "Cash"; type = AccountType.CASH; currency = "COP"; initial = "500" }
        val input = assertIs<RuleResult.Ok<AccountInput>>(form.input()).value
        // The check before asking writes nothing either.
        assertIs<RuleResult.Ok<*>>(db.dryRun { accounts.create(input) })
        assertNull(db.ledger().account(input.id))
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `AC-ACC-009-06 AC-XCT-002-02 cancelling an edit of the color and the name keeps every previous value`() = runBlocking {
        val id = ok(accounts.create(wallet("#2e7d32")))
        val before = db.ledger().account(id)!!
        val queued = outbox().size
        val form = AccountForm(NumberFormat.DOT_COMMA)
        form.fill(before, locked = false)
        typed(form, BackGuard()) { color = "#c62828"; name = "Pocket" }
        val input = assertIs<RuleResult.Ok<AccountInput>>(form.input()).value
        assertIs<RuleResult.Ok<*>>(db.dryRun { accounts.update(input) })
        assertEquals(before, db.ledger().account(id))
        assertEquals(queued, outbox().size)
    }

    @Test
    fun `AC-ACC-010-04 asking to delete an unused account and not confirming keeps it`() = runBlocking {
        val id = ok(accounts.create(wallet()))
        val queued = outbox().size
        assertIs<RuleResult.Ok<*>>(db.dryRun { accounts.delete(id) })
        assertNotNull(db.ledger().account(id))
        assertEquals(queued, outbox().size)
    }

    @Test
    fun `AC-PLN-001-08 AC-PLN-003-04 AC-PLN-004-02 declining a new, edited or deleted planned payment changes nothing`() = runBlocking {
        db.ledger().upsertCategory(CategoryEntity(rent, null, "expense", null, "housing_rent", "must", "cat_home_rent"))
        val cash = account("Cash", AccountType.CASH, 50_000_000)
        val draft = gym(cash)
        assertIs<RuleResult.Ok<*>>(db.dryRun { planned.create(draft) })
        assertNull(db.plans().payment(draft.id))
        assertTrue(db.plans().occurrencesOf(draft.id).isEmpty())
        val id = ok(planned.create(draft))
        val before = db.plans().payment(id)
        val queued = outbox().size
        assertIs<RuleResult.Ok<*>>(db.dryRun { planned.update(draft.copy(name = "Pool", amountMinor = 9_000_000)) })
        assertEquals(before, db.plans().payment(id))
        assertIs<RuleResult.Ok<*>>(db.dryRun { planned.delete(id) })
        assertEquals(before, db.plans().payment(id))
        assertEquals(queued, outbox().size)
    }
}
