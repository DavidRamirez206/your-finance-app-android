package com.yourfinanceapp.app.ui.planned

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.notifications.domain.PushAnswer
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.notifications.NotificationTargets
import com.yourfinanceapp.app.ui.shell.PushTarget
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Confirming planned payments from their screen: amounts in another currency and installments (FR-PLN-005). */
class PlannedRouteTest : RouteTest() {
    private val hosting = "10000000-0000-4000-8000-000000000001"

    /** The first installment of AC-ACC-014-01: 400,000.00 of principal and 24,000.00 of interest of a card whose installments go down; null leaves [card] as it is. */
    private fun installment(card: String, charging: CardCharging? = CardCharging(PlanMethod.CONSTANT_PRINCIPAL)): Pair<String, String> = runBlocking {
        db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest"))
        later()
        if (charging != null) ok(accounts.setCharging(card, charging))
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 120_000_000, accountId = card, categoryId = restaurant, paymentMethod = PaymentMethod.CREDIT_CARD, installments = 3)))
        later()
        val plan = db.plans().paymentsOfAccount(card).single()
        plan.id to db.plans().occurrencesOf(plan.id).first().id
    }

    /** "Hosting" of 100.00 USD a month, charged to [account]. */
    private fun hosting(account: String): String = runBlocking {
        ok(planned.create(PlannedPaymentInput(id = hosting, type = TransactionType.EXPENSE, name = "Hosting", categoryId = groceries, accountId = account,
            amountMinor = 10_000, currency = "USD", paymentMethod = PaymentMethod.BANK_TRANSFER, paymentDate = LocalDate.parse("2026-03-20"))))
        later()
        db.plans().occurrencesOf(hosting).single().id
    }

    @Test
    fun `AC-ACC-014-06 AC-PLN-005-04 an installment is paid from the chosen account, and the debt goes down`() {
        me()
        val card = visa()
        val wallet = account("Wallet", balance = 10_000)
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val (plan, first) = installment(card)
        show { PlannedDetailRoute(plan) }
        tap("confirm-$first")
        // Choosing another account and coming back: the choice is the user's.
        tap("installment-account")
        tap("installment-accounts-$wallet")
        node("installment-short")
        tap("installment-account")
        tap("installment-accounts-$checking")
        tap("installment-confirm")
        confirm(Action.PLANNED_CONFIRMED.done)
        assertEquals(listOf(57_600_000L, -80_000_000L, 10_000L), listOf(balance(checking), balance(card), balance(wallet)))
        waitFor("the sheet closed") { !exists("pay-installment") }
    }

    @Test
    fun `AC-ACC-023-03 the next installment proposes the account that paid the one before`() {
        me()
        val card = visa()
        account("Checking", AccountType.CHECKING, 500_000_000)
        val savings = account("Savings", AccountType.SAVINGS, 500_000_000)
        val (plan, first) = installment(card)
        later()
        runBlocking { ok(planned.payInstallment(first, savings)) }
        later()
        val next = runBlocking { db.plans().occurrencesOf(plan).first { it.state == "pending" }.id }
        show { PlannedDetailRoute(plan) }
        tap("confirm-$next")
        waitFor("the account proposed") { shown("Account that pays: Savings") }
    }

    @Test
    fun `AC-PLN-005-10 an installment paid from an account in another currency leaves it converted`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        val card = visa()
        val dollars = account("Dollars", AccountType.SAVINGS, 100_000, currency = "USD")
        val (plan, first) = installment(card)
        show { PlannedDetailRoute(plan) }
        tap("confirm-$first")
        tap("installment-account")
        tap("installment-accounts-$dollars")
        node("installment-converted-amount").assertTextEquals("106,00 USD leave the account")
        tap("installment-confirm")
        confirm(Action.PLANNED_CONFIRMED.done)
        assertEquals(listOf(89_400L, -80_000_000L), listOf(balance(dollars), balance(card)))
    }

    @Test
    fun `AC-PLN-005-12 the planned amount is adjusted in its own currency, and declining the question keeps it`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val occurrence = hosting(checking)
        show { PlannedDetailRoute(hosting) }
        tap("confirm-$occurrence")
        amount("occurrence-amount", "110")
        node("occurrence-converted-amount").assertTextEquals("Recorded as 440.000 COP")
        tap("occurrence-confirm")
        tap("confirm-no")
        node("occurrence-converted-amount").assertTextEquals("Recorded as 440.000 COP")
        tap("occurrence-confirm")
        confirm(Action.PLANNED_CONFIRMED.done)
        assertEquals(56_000_000L, balance(checking))
        val recorded = runBlocking { db.ledger().transaction(db.plans().occurrence(occurrence)!!.transactionId!!)!! }
        assertEquals(listOf<Any?>(44_000_000L, "COP", 11_000L, "USD"), listOf(recorded.amountMinor, recorded.currency, recorded.originalAmountMinor, recorded.originalCurrency))
    }

    @Test
    fun `BR-ACC-004 a refusal is told and the sheet stays with what was typed`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        val checking = account("Checking", AccountType.CHECKING, 1_000_000)
        val occurrence = hosting(checking)
        show { PlannedDetailRoute(hosting) }
        tap("confirm-$occurrence")
        tap("occurrence-confirm")
        confirm(com.yourfinanceapp.app.R.string.msg_c_insufficient_balance, error = true)
        node("occurrence-converted-amount").assertTextEquals("Recorded as 400.000 COP")
        assertEquals(1_000_000L, balance(checking))
    }

    @Test
    fun `AC-PLN-001-09 a payment is planned in a currency chosen beside its amount`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        account("Checking", AccountType.CHECKING, 100_000_000)
        show { EditPlannedRoute(null) }
        type("pln-name", "Hosting")
        type("pln-description", "Of the shop")
        tap("pln-currency")
        tap("pln-currency-list-USD")
        amount("pln-amount", "100")
        node("pln-converted-amount").assertTextEquals("With today's rate: 400.000 COP")
        tap("pln-category")
        tap("pick-$groceries")
        tap("pln-save")
        confirm(Action.PLANNED_CREATED.done)
        val plan = runBlocking { db.plans().payments().single() }
        assertEquals(10_000L to "USD", plan.amountMinor to plan.currency)
        assertEquals("Of the shop", plan.description)
    }

    @Test
    fun `AC-ACC-024-09 paying ahead shows what each choice leaves, and asks before doing it`() {
        me()
        val card = visa()
        val checking = account("Checking", AccountType.CHECKING, 100_000_000)
        val (plan, _) = installment(card)
        show { PlannedDetailRoute(plan) }
        tap("planned-prepay")
        node("prepay-owed").assertTextContains("3 installments", substring = true)
        amount("prepay-amount", "600000")
        node("prepay-fewer-body").assertTextContains("2 installments left", substring = true)
        node("prepay-lower-body").assertTextContains("3 installments left", substring = true)
        tap("prepay-lower")
        tap("prepay-confirm")
        confirm(Action.INSTALLMENTS_PREPAID.done)
        assertEquals(40_000_000L to -60_000_000L, balance(checking) to balance(card))
        runBlocking { assertEquals(listOf(20_000_000L, 20_000_000L, 20_000_000L), db.plans().occurrencesOf(plan).map { it.principalMinor }) }
        waitFor("the sheet closed") { !exists("prepay") }
    }

    @Test
    fun `AC-ACC-024-09 paying everything needs no choice, and what does not fit is said before`() {
        me()
        val card = visa()
        account("Checking", AccountType.CHECKING, 100_000_000)
        val (plan, _) = installment(card)
        show { PlannedDetailRoute(plan) }
        tap("planned-prepay")
        amount("prepay-amount", "2000000")
        node("prepay-problem")
        tap("prepay-all")
        node("prepay-nothing-left")
        kotlin.test.assertFalse(exists("prepay-interest-left"))
        kotlin.test.assertFalse(exists("prepay-fewer"))
        // 1,200,000.00 is more than the account has: nothing is asked.
        node("prepay-short")
        tap("prepay-confirm")
        assertEquals(-120_000_000L, balance(card))
    }

    @Test
    fun `AC-ACC-024-11 after paying everything only the interest that was waiting is left, and it is paid as what it is`() {
        me()
        val card = visa()
        val checking = account("Checking", AccountType.CHECKING, 500_000_000)
        runBlocking { ok(accounts.setCharging(card, CardCharging(firstInterestFree = true))) }
        val (plan, first) = installment(card, charging = null)
        runBlocking { ok(planned.payInstallment(first, checking)) }
        later()
        show { PlannedDetailRoute(plan) }
        tap("planned-prepay")
        tap("prepay-all")
        // The interest of the first month, 24,000.00, came with the second payment.
        node("prepay-interest-left").assertTextContains("Only 24.000 COP of interest that you already owed is left", substring = true)
        tap("prepay-confirm")
        confirm(Action.INSTALLMENTS_PREPAID.done)
        assertEquals(0L, balance(card))
        waitFor("nothing to pay ahead") { !exists("planned-prepay") }
        val left = runBlocking { db.plans().occurrencesOf(plan).single { it.state == "pending" } }
        assertEquals(0L to 24_000_00L, left.principalMinor to left.interestMinor)
        val money = balance(checking)
        assertEquals(500_000_000L - 120_000_000L, money)
        tap("confirm-${left.id}")
        node("installment-hint").assertTextEquals("It is only interest that you already owed, and it is recorded as an expense")
        kotlin.test.assertFalse(shown("Lowers your debt"))
        tap("installment-confirm")
        confirm(Action.PLANNED_CONFIRMED.done)
        assertEquals(money - 24_000_00L, balance(checking))
    }

    @Test
    fun `AC-PLN-006-04 paying from the reminder opens the question, and records only when it is confirmed`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        val plan = hosting
        val first = hosting(account("Checking", AccountType.CHECKING, 100_000_000))
        val route = runBlocking { follow("n-1", first, PushAnswer.PAY) }
        assertEquals(Route.PlannedDetail(plan, first), route)
        show { PlannedDetailRoute(plan, first) }
        node("occurrence-confirm")
        assertEquals("pending", runBlocking { db.plans().occurrence(first)!!.state })
    }

    @Test
    fun `AC-PLN-006-05 skipping from the reminder asks first, and one already answered says so`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        val plan = hosting
        val first = hosting(account("Checking", AccountType.CHECKING, 100_000_000))
        assertEquals(Route.PlannedDetail(plan, first, skip = true), runBlocking { follow("n-1", first, PushAnswer.SKIP) })
        val restore = showRestorable { PlannedDetailRoute(plan, first, skip = true) }
        waitFor("the question") { exists("confirm-yes") }
        // Android closes the app in the background: the question is still open.
        restore()
        assertEquals("pending", runBlocking { db.plans().occurrence(first)!!.state })
        confirm(Action.PLANNED_SKIPPED.done)
        assertEquals("skipped", runBlocking { db.plans().occurrence(first)!!.state })
    }

    @Test
    fun `AC-PLN-006-05 an occurrence already answered opens its plan and says it`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        val plan = hosting
        val first = hosting(account("Checking", AccountType.CHECKING, 100_000_000))
        runBlocking { ok(planned.skip(first)) }
        show { PlannedDetailRoute(plan, first) }
        told(R.string.pln_answered_already)
        assertEquals(false, exists("confirm-yes"))
    }

    @Test
    fun `FR-NOT-004 a notification whose entry is not downloaded yet opens what the push said`() = runBlocking {
        me()
        currencies("USD" to "1", "COP" to "4000")
        val plan = hosting
        val first = hosting(account("Checking", AccountType.CHECKING, 100_000_000))
        assertEquals(Route.PlannedDetail(plan), follow("n-1", first, null))
        assertEquals(Route.Notifications, follow("n-1", "o-none", PushAnswer.PAY))
        assertEquals(null, NotificationTargets.follow(db, null, null))
    }

    private suspend fun follow(id: String, occurrence: String, answer: PushAnswer?) =
        NotificationTargets.follow(db, null, PushTarget("occurrence", occurrence, answer)).also { assertEquals(null, db.notifications().notification(id)) }

    @Test
    fun `FR-PLN-002 the list finds a planned payment by a part of its name, opens it and offers a new one`() {
        me()
        hosting(account("Checking", AccountType.CHECKING, 100_000_000))
        show { PlannedListRoute() }
        node("planned-$hosting")
        type("planned-search", "ost")
        node("planned-$hosting")
        type("planned-search", "rent")
        waitFor("nothing found") { !exists("planned-$hosting") && shown("No results") }
        type("planned-search", "")
        tap("planned-$hosting")
        assertEquals(Route.PlannedDetail(hosting), opened.last())
        tap("planned-new")
        assertEquals(Route.EditPlanned(), opened.last())
    }

    @Test
    fun `FR-PLN-003 AC-PLN-004-02 a planned payment changes after confirming, and is deleted only when it is confirmed`() {
        me()
        currencies("USD" to "1", "COP" to "4000")
        hosting(account("Checking", AccountType.CHECKING, 100_000_000))
        val editing = androidx.compose.runtime.mutableStateOf(true)
        val restore = showRestorable { if (editing.value) EditPlannedRoute(hosting) else PlannedDetailRoute(hosting) }
        waitFor("its name") { shown("Hosting") }
        type("pln-name", "Server")
        restore()
        declined("pln-save", "edit-planned")
        assertEquals("Hosting", runBlocking { db.plans().payment(hosting)!!.name })
        tap("pln-save")
        confirm(Action.PLANNED_UPDATED.done)
        assertEquals("Server", runBlocking { db.plans().payment(hosting)!!.name })
        compose.runOnIdle { editing.value = false }
        tap("planned-delete")
        tap("confirm-no")
        node("planned-detail")
        tap("planned-delete")
        restore()
        confirm(Action.PLANNED_DELETED.done)
        assertEquals(null, runBlocking { db.plans().payment(hosting) })
    }

    @Test
    fun `BR-PLN-001 what is missing of a planned payment is told, and nothing is created`() {
        me()
        show { EditPlannedRoute(null) }
        tap("pln-save")
        told(com.yourfinanceapp.app.R.string.msg_c_amount_malformed)
        amount("pln-amount", "500")
        tap("pln-save")
        told(com.yourfinanceapp.app.R.string.msg_c_account_missing, before = 1)
        assertEquals(0, runBlocking { db.plans().payments().size })
    }
}
