package com.yourfinanceapp.app.ui.accounts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.interest.PlanIds
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test

/** «How your bank charges» in the detail of a credit card (FR-ACC-033, FR-ACC-034, UI-ACC-007). The card of these tests is at 2 % a month. */
class CardChargingRouteTest : RouteTest() {
    private val down = CardCharging(PlanMethod.CONSTANT_PRINCIPAL)

    @Before
    fun interest() = runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-interest", null, "expense", null, "financial_expenses_loans_interest", "must", "cat_finance_loan_interest")) }

    private fun card(name: String = "Visa"): String = runBlocking {
        ok(accounts.create(AccountInput(name = name, description = name, type = AccountType.CREDIT_CARD, currency = "COP", color = "#2E7D32", creditLimitMinor = 1_000_000_000,
            interestRate = BigDecimal("2"), rateType = RateType.MV)))
    }

    private fun charge(card: String, charging: CardCharging) = runBlocking { later(); ok(accounts.setCharging(card, charging)) }

    private fun bought(card: String, amount: Long, installments: Int, interestFree: Boolean = false): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = card, categoryId = restaurant,
            paymentMethod = PaymentMethod.CREDIT_CARD, installments = installments, interestFree = interestFree)))
    }

    private fun amounts(origin: String) = runBlocking { db.plans().occurrencesOf(PlanIds.payment(PlanIds.forTransaction(origin))).filter { it.state == "pending" }.map { it.installmentMinor } }

    private fun pay(origin: String, from: String) = runBlocking {
        later()
        ok(transactions.confirmInstallment(db.plans().occurrencesOf(PlanIds.payment(PlanIds.forTransaction(origin))).first { it.state == "pending" }.id, from))
    }

    private fun charging(card: String) = runBlocking { db.ledger().account(card)!!.charging }

    /** A card from before DEC-295: what it has goes down and nobody said how it charges. */
    private fun fromBefore(amount: Long = 1_200_000_00, installments: Int = 12, interestFree: Boolean = false, name: String = "Visa"): Pair<String, String> {
        val card = card(name)
        charge(card, down)
        val origin = bought(card, amount, installments, interestFree)
        charge(card, CardCharging())
        return card to origin
    }

    @Test
    fun `AC-ACC-034-01 AC-ACC-034-02 a card from before asks once, and yes calculates again what is pending`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 900_000_000)
        val (card, laptop) = fromBefore()
        repeat(3) { pay(laptop, checking) }
        show { AccountDetailRoute(card) }
        node("charging-ask").assertTextEquals("Your pending installments go down a little each month")
        assertFalse(exists("charging-edit"))
        // Declined, nothing changes and it still asks.
        tap("charging-yes")
        assertTrue(shown("What you pay next in installments goes from 118.000 COP to 110.263,89 COP. What you already paid does not change"))
        tap("confirm-no")
        node("charging-ask")
        assertNull(charging(card).method)
        tap("charging-yes")
        confirm(R.string.card_charging_saved)
        waitFor("the way it charges") { exists("charging-edit") }
        node("charging-method").assertTextEquals("The same every month")
        assertFalse(exists("charging-ask"))
        assertEquals(List(8) { 110_263_89L } + 110_263_92L, amounts(laptop))
        assertEquals(PlanMethod.FIXED_INSTALLMENT, charging(card).method)
    }

    @Test
    fun `AC-ACC-034-03 no keeps what is pending, and the next purchase goes down too`() {
        me()
        val (card, laptop) = fromBefore(installments = 3)
        show { AccountDetailRoute(card) }
        tap("charging-no")
        told(R.string.card_charging_saved, error = false)
        waitFor("the way it charges") { exists("charging-edit") }
        node("charging-method").assertTextEquals("A little less each month")
        assertEquals(listOf(424_000_00L, 416_000_00L, 408_000_00L), amounts(laptop))
        assertEquals(listOf(424_000_00L, 416_000_00L, 408_000_00L), amounts(bought(card, 1_200_000_00, 3)))
    }

    @Test
    fun `AC-ACC-034-01 it does not ask without them, with one left, free of interest or once it said how it charges`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 900_000_000)
        var card by mutableStateOf(card())
        fun asks(id: String): Boolean {
            card = id
            compose.waitForIdle()
            // Nothing of the card seen before is left: this is that of [id].
            node("card-charging")
            return exists("charging-ask")
        }
        val new = card
        show { key(card) { AccountDetailRoute(card) } }
        assertFalse(asks(new))
        node("charging-method").assertTextEquals("The same every month")
        assertFalse(asks(fromBefore(400_000_00, 4, interestFree = true, name = "Without interest").first))
        val (nearly, tv) = fromBefore(600_000_00, 2, name = "Nearly paid")
        assertTrue(asks(nearly))
        pay(tv, checking)
        waitFor("one left") { !exists("charging-ask") }
        // One bought from now on is the same every month: there is nothing to ask.
        val same = card("New one")
        bought(same, 600_000_00, 6)
        assertFalse(asks(same))
        // Nothing of it is for another kind of account, nor for a card that is no longer used.
        card = checking
        waitFor("no card") { !exists("card-charging") }
        card = new
        node("card-charging")
        runBlocking { ok(accounts.disable(new)) }
        waitFor("a disabled card") { !exists("card-charging") }
    }

    @Test
    fun `AC-ACC-033-06 what is different is said in one place, and what is pending changes only when the user says so`() {
        me()
        val checking = account("Checking", AccountType.CHECKING, 900_000_000)
        val card = card()
        charge(card, down)
        val laptop = bought(card, 1_200_000_00, 12)
        val free = bought(card, 400_000_00, 4, interestFree = true)
        repeat(3) { pay(laptop, checking) }
        show { AccountDetailRoute(card) }
        node("charging-method").assertTextEquals("A little less each month")
        tap("charging-edit")
        node("charging-down").assertIsSelected()
        // Nothing would change yet, so there is nothing to ask about what is pending.
        assertFalse(exists("charging-pending"))
        tap("charging-same")
        node("charging-pending").assertIsOff()
        assertFalse(exists("charging-next"))
        declined("charging-save", "charging-sheet")
        assertTrue(shown("The same every month"))
        tap("charging-pending")
        node("charging-next").assertTextEquals("What you pay next in installments goes from 218.000 COP to 210.263,89 COP")
        // Without it, only what comes next.
        tap("charging-pending")
        type("charging-field-advances", "36")
        type("charging-field-abroad", "24")
        type("charging-field-purchases", "2")
        tap("charging-interest-in-one")
        tap("charging-first-free")
        tap("charging-save")
        assertTrue(shown("It applies to what you record from now on"))
        confirm(R.string.card_charging_saved)
        closed("charging-sheet")
        assertEquals(CardCharging(PlanMethod.FIXED_INSTALLMENT, true, 36, 24, 2, true), charging(card))
        assertEquals(118_000_00L, amounts(laptop).first())
        waitFor("all of it") { exists("charging-first") }
        node("charging-first").assertTextEquals("First payment without interest")
        node("charging-advances").assertTextEquals("Cash advances: 36 installments")
        node("charging-abroad").assertTextEquals("Purchases in another currency: 24 installments")
        node("charging-purchases").assertTextEquals("Other purchases: 2 installments")
        node("charging-one").assertTextEquals("Interest in one installment")

        // Later, also what is pending.
        tap("charging-edit")
        node("charging-interest-in-one").assertIsOn()
        tap("charging-pending")
        tap("charging-save")
        assertTrue(shown("goes from 218.000 COP to 210.263,89 COP", substring = true))
        confirm(R.string.card_charging_saved)
        closed("charging-sheet")
        assertEquals(List(8) { 110_263_89L } + 110_263_92L, amounts(laptop))
        assertEquals(List(4) { 100_000_00L }, amounts(free))
        // And there is nothing else to calculate.
        tap("charging-edit")
        assertFalse(exists("charging-pending"))
    }

    @Test
    fun `AC-ACC-033-03 a number the bank cannot have is said in its field, and nothing is saved`() {
        me()
        val card = card()
        show { AccountDetailRoute(card) }
        tap("charging-edit")
        for (field in listOf("advances", "abroad", "purchases")) {
            type("charging-field-$field", "61")
            tap("charging-save")
            told(R.string.msg_c_installments_range)
            type("charging-field-$field", "60")
        }
        type("charging-field-abroad", "")
        tap("charging-save")
        confirm(R.string.card_charging_saved)
        closed("charging-sheet")
        assertEquals(CardCharging(PlanMethod.FIXED_INSTALLMENT, advanceInstallments = 60, purchaseInstallments = 60), charging(card))
    }

    @Test
    fun `BR-SET-002 with hidden amounts what is paid next is not shown`() {
        me()
        val (card, _) = fromBefore()
        show(hide = true) { AccountDetailRoute(card) }
        tap("charging-yes")
        assertFalse(shown("124.000", substring = true))
        assertTrue(shown("What you pay next in installments goes from", substring = true))
    }
}
