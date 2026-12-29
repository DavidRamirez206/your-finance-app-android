package com.yourfinanceapp.app.ui.accounts

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** An account from its form to its detail, as the user creates, changes, closes and deletes it (FR-ACC-001, FR-ACC-009, FR-ACC-032). */
class AccountsRouteTest : RouteTest() {
    private fun stored(id: String): AccountEntity? = runBlocking { db.ledger().account(id) }
    private fun all() = runBlocking { db.ledger().observeAccountsOnce() }

    @Test
    fun `AC-ACC-001-01 a new account asks for its type and its name, is confirmed and is sent`() {
        me()
        val restore = showRestorable { EditAccountRoute(null) }
        tap("acc-save")
        waitFor("the type asked") { notices.lastOrNull()?.second == true }
        tap("acc-type-savings")
        tap("acc-save")
        waitFor("the name asked") { notices.size == 2 }
        type("acc-name", "Nequi")
        amount("acc-initial", "50000")
        // Android closes the app in the background: what was filled is still there.
        restore()
        tap("acc-save")
        tap("confirm-no")
        assertTrue(all().isEmpty())
        tap("acc-save")
        confirm(Action.ACCOUNT_CREATED.done)
        val account = all().single()
        assertEquals(listOf("Nequi", "savings", "COP"), listOf(account.name, account.type, account.currency))
        assertEquals(50_000_00L, account.balanceMinor)
        assertEquals(listOf("CreateAccount"), outbox().map { it.type })
        assertEquals(1, backs)
    }

    @Test
    fun `AC-ACC-009-01 the name of an account is changed, and one already used is refused before asking`() {
        me()
        val nequi = ready(account("Nequi", AccountType.SAVINGS))
        ready(account("Wallet"))
        show { EditAccountRoute(nequi) }
        waitFor("the account") { shown("Nequi") }
        type("acc-name", "Wallet")
        tap("acc-save")
        waitFor("the refusal") { notices.singleOrNull()?.second == true }
        assertTrue(!exists("confirm-yes"))
        type("acc-name", "Nequi ahorro")
        tap("acc-save")
        confirm(Action.ACCOUNT_UPDATED.done)
        assertEquals("Nequi ahorro", stored(nequi)!!.name)
        assertEquals(listOf("UpdateAccount"), outbox().map { it.type })
    }

    @Test
    fun `AC-ACC-010-01 an account is deleted after confirming, also when Android restores the question`() {
        me()
        val unused = ready(account("Old", balance = 0))
        val restore = showRestorable { EditAccountRoute(unused) }
        waitFor("the account") { shown("Old") }
        tap("acc-delete")
        tap("confirm-no")
        assertEquals("Old", stored(unused)!!.name)
        tap("acc-delete")
        restore()
        confirm(Action.ACCOUNT_DELETED.done)
        assertNull(stored(unused))
        assertEquals(1, backs)
    }

    @Test
    fun `AC-ACC-032-01 an account with money is not disabled, and an empty one is, and enabled again from its detail`() {
        me()
        val full = ready(account("Full", balance = 10_000))
        val empty = ready(account("Empty", balance = 0))
        val which = androidx.compose.runtime.mutableStateOf<String?>(full)
        show { which.value?.let { id -> androidx.compose.runtime.key(id) { EditAccountRoute(id) } } ?: AccountDetailRoute(empty) }
        waitFor("the account") { shown("Full") }
        tap("acc-disable")
        confirm(R.string.acc_disable_balance, error = true)
        assertEquals(false, stored(full)!!.disabled)
        compose.runOnUiThread { which.value = empty }
        waitFor("the other account") { shown("Empty") }
        tap("acc-disable")
        confirm(R.string.acc_disabled_done)
        assertEquals(true, stored(empty)!!.disabled)
        compose.runOnUiThread { which.value = null }
        tap("account-enable")
        confirm(R.string.acc_enabled_done)
        assertEquals(false, stored(empty)!!.disabled)
        assertEquals(listOf("DisableAccount", "EnableAccount"), outbox().map { it.type })
    }

    @Test
    fun `UI-ACC-001 from its detail an account is edited, takes a new transaction and shows its history`() {
        me()
        val wallet = ready(account("Wallet"))
        show { AccountDetailRoute(wallet) }
        tap("account-edit")
        tap("account-new-transaction")
        tap("account-show-more")
        assertEquals(listOf(Route.EditAccount(wallet), Route.NewTransaction(wallet), Route.AccountHistory(wallet)), opened)
    }

    @Test
    fun `AC-ACC-029-01 the detail opens the movement that is missing, with its amount written`() {
        me()
        val wallet = ready(account("Wallet", balance = 10_000_00))
        val restore = showRestorable { AccountDetailRoute(wallet) }
        tap("account-adjust")
        amount("adjust-amount", "12500")
        restore()
        node("adjust-result")
        tap("adjust-continue")
        val route = opened.single() as Route.NewTransaction
        assertEquals(listOf<Any?>(wallet, "income", 2_500_00L), listOf(route.accountId, route.type, route.amountMinor))
    }

    @Test
    fun `UI-ACC-001 the detail of an account deleted on another phone closes once`() {
        me()
        val wallet = ready(account("Wallet", balance = 0))
        show { AccountDetailRoute(wallet) }
        node("account-detail")
        runBlocking { db.ledger().deleteAccount(wallet) }
        waitFor("the way back") { backs == 1 }
        compose.waitForIdle()
        assertEquals(1, backs)
    }

    @Test
    fun `AC-ACC-010-03 an account in use is not deleted, and what uses it is named before asking`() {
        me()
        val used = ready(account("Savings", AccountType.SAVINGS, balance = 0))
        val moved = ready(account("Wallet", balance = 10_000))
        val which = androidx.compose.runtime.mutableStateOf(used)
        show { androidx.compose.runtime.key(which.value) { EditAccountRoute(which.value) } }
        waitFor("the account") { shown("Savings") }
        runBlocking {
            ok(goals.create(com.yourfinanceapp.app.goals.domain.GoalInput("Trip", null, 1_000_000_00, "COP", 0, java.time.LocalDate.now().plusYears(1), "#2E7D32", "cat_finance_savings", accountIds = listOf(used))))
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000, accountId = moved, categoryId = groceries, paymentMethod = PaymentMethod.CASH)))
        }
        tap("acc-delete")
        told(R.string.cur_used_by_goal)
        assertEquals(listOf("Trip"), named)
        assertTrue(!exists("confirm-yes"))
        compose.runOnUiThread { which.value = moved }
        waitFor("the other account") { shown("Wallet") }
        // Deleting a transaction keeps it: the account still has it.
        tap("acc-delete")
        told(R.string.msg_c_account_has_transactions, before = 1)
        assertTrue(!exists("confirm-yes"))
    }
}
