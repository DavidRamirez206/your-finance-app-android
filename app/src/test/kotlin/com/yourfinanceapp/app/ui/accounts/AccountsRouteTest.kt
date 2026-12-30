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
    fun `AC-ACC-004-06 AC-ACC-005-03 the alerts of an account - the lowest one starts at zero and the highest one needs its amount`() {
        me()
        val which = androidx.compose.runtime.mutableStateOf<String?>(null)
        show { androidx.compose.runtime.key(which.value) { EditAccountRoute(which.value) } }
        tap("acc-type-savings")
        type("acc-name", "Nequi")
        assertTrue(!exists("acc-min-threshold") && !exists("acc-max-threshold"))
        tap("acc-min-alert")
        tap("acc-max-alert")
        tap("acc-excluded")
        tap("acc-save")
        waitFor("the amount asked") { notices.singleOrNull() == (R.string.msg_c_alert_missing to true) }
        amount("acc-max-threshold", "5000000")
        tap("acc-save")
        confirm(Action.ACCOUNT_CREATED.done)
        val saved = all().single()
        assertEquals(listOf<Any?>(true, 0L, true, 5_000_000_00L, true), listOf(saved.minAlertEnabled, saved.minAlertThresholdMinor, saved.maxAlertEnabled, saved.maxAlertThresholdMinor, saved.excludedFromStatistics))

        // Turned off when it is edited, its amount goes with it.
        ready(saved.id)
        which.value = saved.id
        waitFor("the account") { exists("acc-max-threshold") }
        tap("acc-max-alert")
        amount("acc-min-threshold", "50000")
        tap("acc-save")
        confirm(Action.ACCOUNT_UPDATED.done)
        val edited = stored(saved.id)!!
        assertEquals(listOf<Any?>(50_000_00L, false, null), listOf(edited.minAlertThresholdMinor, edited.maxAlertEnabled, edited.maxAlertThresholdMinor))
    }

    @Test
    fun `AC-ACC-004-04 the alert of a card says that it watches the credit left`() {
        me()
        show { EditAccountRoute(null) }
        tap("acc-type-savings")
        assertTrue(shown(words(R.string.acc_min_alert_hint)) && !shown(words(R.string.acc_min_alert_card_hint)))
        tap("acc-type-credit_card")
        assertTrue(shown(words(R.string.acc_min_alert_card_hint)))
    }

    @Test
    fun `AC-ACC-005-04 the highest alert turned on before choosing a credit card is neither asked for nor kept`() {
        me()
        show { EditAccountRoute(null) }
        tap("acc-type-savings")
        tap("acc-min-alert")
        tap("acc-max-alert")
        assertTrue(exists("acc-max-threshold"))
        tap("acc-type-credit_card")
        assertTrue(exists("acc-min-threshold") && !exists("acc-max-alert") && !exists("acc-max-threshold"))
        type("acc-name", "Visa")
        amount("acc-limit", "1000000")
        tap("acc-rate-namv")
        type("acc-rate", "24")
        tap("acc-save")
        confirm(Action.ACCOUNT_CREATED.done)
        assertEquals(listOf<Any?>("credit_card", true, 0L, false, null), all().single().let { listOf(it.type, it.minAlertEnabled, it.minAlertThresholdMinor, it.maxAlertEnabled, it.maxAlertThresholdMinor) })
    }

    @Test
    fun `AC-ACC-004-05 a loan from before offers no alert, and the ones it had go when it is saved`() {
        me()
        val loan = runBlocking {
            ok(accounts.create(com.yourfinanceapp.app.accounts.domain.AccountInput(name = "Car", description = "Car", type = AccountType.LOAN, currency = "COP", color = "#2E7D32",
                initialBalanceMinor = -5_000_00, interestRate = java.math.BigDecimal("24.00"), rateType = com.yourfinanceapp.rules.interest.RateType.NAMV, termMonths = 36)))
        }
        runBlocking { db.ledger().upsertAccount(stored(loan)!!.copy(minAlertEnabled = true, minAlertThresholdMinor = 100_00, maxAlertEnabled = true, maxAlertThresholdMinor = 900_00)) }
        show { EditAccountRoute(ready(loan)) }
        waitFor("the account") { shown("Car") }
        assertTrue(listOf("acc-min-alert", "acc-min-threshold", "acc-max-alert", "acc-max-threshold").none(::exists))
        type("acc-name", "Car loan")
        tap("acc-save")
        confirm(Action.ACCOUNT_UPDATED.done)
        assertEquals(listOf<Any?>("Car loan", false, null, false, null), stored(loan)!!.let { listOf(it.name, it.minAlertEnabled, it.minAlertThresholdMinor, it.maxAlertEnabled, it.maxAlertThresholdMinor) })
    }

    private fun words(id: Int) = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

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
        // It asks once it knows that nothing uses the account.
        node("confirm-yes")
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
