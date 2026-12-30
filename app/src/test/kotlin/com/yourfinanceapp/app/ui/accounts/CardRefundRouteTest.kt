package com.yourfinanceapp.app.ui.accounts

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.upsertCategory
import com.yourfinanceapp.app.ui.transactions.TransactionDetailHost
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** What the next payments of a credit card will be with money that comes back to it, before it is recorded (FR-ACC-037, UI-TRX-009, UI-ACC-001). */
class CardRefundRouteTest : PaidCardRoute() {
    @Test
    fun `AC-ACC-037-06 a refund says how the next payments change, and so they are after it`() {
        val restore = showRestorable { TransactionDetailHost { AccountDetailRoute(card) } }
        tap("trx-$laptop")
        tap("transaction-refund")
        // Until there is an amount, only that they will be lower.
        node("refund-installments")
        assertTrue(!exists("payment-first"))
        amount("refund-amount", "100000")
        restore()
        node("payment-first").assert(hasText("Your payment of Jan 5, 2027 goes from 50.000 COP to 38.867,35 COP"))
        node("payment-after").assert(hasText("The one after it will be 38.867,35 COP"))
        assertTrue(!exists("refund-installments"))
        tap("refund-save")
        told(Action.EXPENSE_REFUNDED.done, error = false)
        assertEquals(List(9) { 38_867_35L } + 38_867_33L, left())
        assertEquals(false, runBlocking { undo!!() }.second)
        assertEquals(List(9) { 50_000_00L }, left().take(9))
    }

    @Test
    fun `AC-TRX-031-12 all of what is owed, and more, leaves the rest in favor of the user`() {
        show { TransactionDetailHost { AccountDetailRoute(card) } }
        tap("trx-$laptop")
        tap("transaction-refund")
        tap("refund-all")
        node("pay-nothing-left").assert(hasText("79.637,81 COP will be in your favor"))
        assertTrue(!exists("payment-first"))
        amount("refund-amount", "449129,25")
        node("pay-nothing-left").assert(hasText("You will owe nothing"))
    }

    @Test
    fun `AC-ACC-037-07 the cashback of the card covers the next payment`() {
        runBlocking { db.ledger().upsertCategory(CategoryEntity("cat-refunds", null, "income", null, "income_refunds", icon = "cat_income_refund")) }
        show { AccountDetailRoute(card) }
        tap("card-cashback")
        node("cashback-amount")
        assertTrue(!exists("payment-first"))
        amount("cashback-amount", "20000")
        node("payment-first").assert(hasText("Your payment of Jan 5, 2027 goes from 50.000 COP to 30.000 COP"))
        node("payment-after").assert(hasText("The one after it goes back to 50.000 COP"))
        tap("cashback-save")
        told(Action.CARD_CASHBACK_RECORDED.done, error = false)
        waitFor("its new payment") { runCatching { says("card-minimum", "30.000 COP") }.isSuccess }
    }
}
