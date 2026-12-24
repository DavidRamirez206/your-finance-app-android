package com.yourfinanceapp.app.ui.planned

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.core.db.PlanMemberEntity
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.support.RouteTest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** FR-PLN-010 and FR-PLN-011 from the first touch to the server and the message. */
class SharedPlanRouteTest : RouteTest() {
    private val skipped = mutableListOf<String>()

    /** Ana's rent of 100.000 on her joint account "House", with the user in it; [source] pays the user's share. */
    private fun rent(source: String? = null) {
        val due = LocalDate.now()
        feed.row("account", """{"id":"a-house","user_id":"u-ana","name":"House","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":90000000,
            "excluded_from_statistics":false,"min_alert_enabled":false,"max_alert_enabled":false,"last_sequence":0,"access":"joint"}""")
        feed.row("planned_payment", """{"id":"p-rent","user_id":"u-ana","type":"expense","name":"Rent","category_id":null,"account_id":"a-house","amount_minor":10000000,"currency":"COP",
            "payment_method":"bank_transfer","frequency":"recurring","payment_date":"$due","reminder":"same_day","rec_unit":"month","rec_every":1,"rec_end":"never",
            "split":"equal","per_person":null,"tag_ids":[],"access":"joint"}""")
        feed.row("occurrence", """{"id":"o-1","user_id":"u-ana","planned_payment_id":"p-rent","due_date":"$due","state":"pending"}""")
        member("account", "a-house", "u-ana", "owner", joinedAt = 1)
        member("account", "a-house", "me", joinedAt = 2)
        download()
        source?.let { runBlocking { db.sharedPlans().upsertSettings(PlanMemberEntity("s-1", "p-rent", it, null, 1)) } }
    }

    private fun start() = show { SharedPlanRoute("p-rent", onSkip = { skipped += it }) }

    private fun sent(key: String) = api.payload().getValue(key).jsonPrimitive.content

    @Test
    fun `FR-PLN-010 the member chooses the account their share leaves`() {
        me()
        val wallet = ready(account("Wallet", balance = 20_000_000))
        rent()
        start()
        // Transferring the share first asks for the account.
        tap("share-confirm-o-1")
        tap("shared-source-$wallet")
        confirm(R.string.spl_source_saved)
        assertEquals(wallet, sent("sourceAccountId"))
    }

    @Test
    fun `AC-PLN-010-01 the share is transferred after confirming, and a refusal is told`() {
        me()
        val wallet = ready(account("Wallet", balance = 20_000_000))
        rent(wallet)
        start()
        tap("share-confirm-o-1")
        api.willAnswer(CommandResult.Rejected("BR-PLN-016", "msg.share_paid"))
        tap("confirm-yes")
        waitFor("a message") { notices.isNotEmpty() }
        assertTrue(notices.single().second)
        tap("share-confirm-o-1")
        confirm(R.string.spl_share_done)
        assertEquals("o-1", sent("occurrenceId"))
    }

    @Test
    fun `BR-PLN-010 from an account in another currency what leaves is proposed and can be changed`() {
        me()
        runBlocking {
            db.currencies().upsertCurrencies(listOf(CurrencyEntity("USD", "$", "US dollar", "Dólar", hasRates = true, owned = true, isLocal = false)))
            db.currencies().upsertRates(listOf(ExchangeRateEntity(LocalDate.now().toString(), "USD", "1", "test"), ExchangeRateEntity(LocalDate.now().toString(), "COP", "4000", "test")))
        }
        val dollars = ready(account("Dollars", balance = 100_000, currency = "USD"))
        rent(dollars)
        start()
        tap("share-confirm-o-1")
        amount("share-source-amount", "13")
        tap("share-source-save")
        told(R.string.spl_share_done, error = false)
        assertEquals("1300", sent("sourceAmountMinor"))
    }

    @Test
    fun `BR-PLN-016 any member pays the date with a category of their own`() {
        me()
        ready(account("Wallet"))
        rent()
        start()
        tap("shared-pay-o-1")
        amount("pay-shared-amount", "110000")
        tap("pay-shared-category")
        tap("pick-$groceries")
        tap("pay-shared-save")
        told(R.string.spl_pay_done, error = false)
        assertEquals(listOf(groceries, "11000000"), listOf(sent("categoryId"), sent("amountMinor")))
    }

    @Test
    fun `AC-PLN-009-02 the owner splits a new expense of the joint account from the form`() {
        me()
        val house = ready(account("House"))
        member("account", house, "me", "owner", joinedAt = 1)
        member("account", house, "u-luis", joinedAt = 2)
        show { EditPlannedRoute(null) }
        tap("pln-split")
        tap("pln-split-per-person")
        type("pln-name", "Rent")
        amount("pln-amount", "1000")
        tap("pln-category")
        tap("pick-$groceries")
        amount("pln-share-me", "600")
        amount("pln-share-u-luis", "300")
        // BR-PLN-015: the shares add up to the expense.
        tap("pln-save")
        waitFor("a refusal") { notices.isNotEmpty() }
        assertTrue(notices.single().second)
        amount("pln-share-u-luis", "400")
        tap("pln-save")
        confirm(Action.PLANNED_CREATED.done)
        assertEquals(listOf("CreatePlannedPayment", "per_person"), listOf(api.types().single(), sent("split")))
        assertTrue(outbox().isEmpty())
        assertEquals(1, backs)
    }

    @Test
    fun `BR-PLN-016 without an account to choose the user is told`() {
        me()
        rent()
        start()
        tap("shared-plan-choose")
        told(R.string.spl_source_empty)
    }
}
