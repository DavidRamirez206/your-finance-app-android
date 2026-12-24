package com.yourfinanceapp.app.ui.debts

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.core.db.SplitEntity
import com.yourfinanceapp.app.core.db.SplitShareEntity
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.catalog.ContactLink
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.counterparties.data.LinkAnswer
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** FR-DBT-011 to FR-DBT-013, FR-CPT-005 and DEC-209 from the first touch to the server and the message. */
class LinkedDebtRouteTest : RouteTest() {
    private fun link(state: String, lender: String, debt: String? = null) {
        val other = if (lender == "me") "u-luis" else "me"
        val mine = debt?.let { "\"$it\"" }
        feed.row("debt_link", """{"id":"l-1","lender_id":"$lender","borrower_id":"$other","lender_debt_id":${if (lender == "me") mine else "\"d-x\""},"borrower_debt_id":${if (lender == "me") "null" else mine ?: "null"},
            "currency":"COP","amount_minor":20000000,"due_date":"2026-04-30","state":"$state"}""")
    }

    private fun event(id: String, kind: String, author: String, amount: Long? = 5_000_000, due: String? = null) = feed.row("debt_link_event",
        """{"id":"$id","link_id":"l-1","kind":"$kind","author_id":"$author","amount_minor":$amount,"due_date":${due?.let { "\"$it\"" }},"state":"pending","created_at":"2026-03-10T10:00:00Z"}""")

    private fun debt(kind: String, account: String) = runBlocking {
        db.debts().upsert(DebtEntity("d-1", kind, "cp-luis", account, "COP", 20_000_000, 20_000_000, "2026-04-30", "active", "t-1", 0))
    }

    private fun sent(key: String) = api.payload().getValue(key).jsonPrimitive.content

    @Test
    fun `AC-DBT-011-01 an offer is accepted into an account after confirming`() {
        me()
        friend()
        val bank = ready(account("Bank"))
        link("pending", "u-luis")
        download()
        show { LinkedDebtsRoute() }
        tap("linked-yes-l-1")
        tap("money-in-save")
        assertTrue(api.types().isEmpty())
        confirm(R.string.lnk_done_accept)
        assertEquals(listOf("true", bank), listOf(sent("accept"), sent("accountId")))
    }

    @Test
    fun `AC-DBT-011-04 into an account in another currency its amount is asked, proposed at the rate of the day`() {
        me()
        friend()
        runBlocking {
            db.currencies().upsertCurrencies(listOf(CurrencyEntity("USD", "$", "US dollar", "Dólar", hasRates = true, owned = true, isLocal = false)))
            db.currencies().upsertRates(listOf(ExchangeRateEntity(LocalDate.now().toString(), "USD", "1", "test"), ExchangeRateEntity(LocalDate.now().toString(), "COP", "4000", "test")))
        }
        val dollars = ready(account("Dollars", currency = "USD"))
        link("pending", "u-luis")
        download()
        show { LinkedDebtsRoute() }
        tap("linked-yes-l-1")
        tap("money-in-account")
        tap("money-in-accounts-$dollars")
        amount("money-in-amount", "49,5")
        tap("money-in-save")
        confirm(R.string.lnk_done_accept)
        assertEquals("4950", sent("accountAmountMinor"))
    }

    @Test
    fun `AC-DBT-011-02 an offer is declined, and without accounts accepting says what is missing`() {
        me()
        friend()
        link("pending", "u-luis")
        download()
        show { LinkedDebtsRoute() }
        tap("linked-yes-l-1")
        told(R.string.spl_source_empty)
        tap("linked-no-l-1")
        confirm(R.string.lnk_done_decline)
        assertEquals("false", sent("accept"))
    }

    @Test
    fun `AC-DBT-012-01 the lender receives a repayment, or says it did not arrive`() {
        me()
        friend()
        val bank = ready(account("Bank"))
        debt("lent", bank)
        link("accepted", "me", "d-1")
        event("e-1", "repayment", "u-luis")
        event("e-2", "repayment", "u-luis")
        download()
        show { LinkedDebtsRoute() }
        tap("linked-yes-e-1")
        tap("money-in-save")
        confirm(R.string.lnk_done_receive)
        assertEquals(bank, sent("accountId"))
        tap("linked-no-e-2")
        confirm(R.string.lnk_done_reject)
    }

    @Test
    fun `AC-DBT-013-01 a change is proposed and answered in the debt itself`() {
        me()
        friend()
        val bank = ready(account("Bank"))
        debt("borrowed", bank)
        link("accepted", "u-luis", "d-1")
        event("e-1", "adjustment", "u-luis")
        event("e-2", "due_date", "u-luis", amount = null, due = "2026-06-30")
        download()
        show { LinkedDebtsRoute("d-1") }
        tap("linked-yes-e-1")
        confirm(R.string.lnk_done_change)
        tap("linked-no-e-2")
        confirm(R.string.lnk_done_change_no)
        tap("linked-adjust")
        tap("adjust-less")
        amount("adjust-amount", "100")
        tap("adjust-save")
        confirm(R.string.lnk_done_propose)
        assertEquals("-10000", sent("amountMinor"))
        tap("linked-due")
        compose.onNodeWithText("Save").performClick()
        // The date it already has is not a later one (BR-DBT-005).
        confirm(R.string.msg_c_due_not_later, error = true)
    }

    @Test
    fun `AC-DBT-010-01 money lent to a friend is offered to them`() {
        me()
        friend()
        contact("luis.x")
        val wallet = ready(account("Wallet", balance = 50_000_000))
        show { NewDebtRoute("lent") }
        waitFor("the options") { runCatching { tap("debt-person"); node("debt-people-cp-luis") }.isSuccess }
        tap("debt-people-cp-luis")
        tap("debt-share")
        tap("debt-account")
        tap("debt-accounts-$wallet")
        amount("debt-amount", "2000")
        tap("debt-save")
        confirm(R.string.lnk_done_offer)
        assertEquals(listOf("CreateDebt", "true", "200000"), listOf(api.types().single(), sent("linked"), sent("amountMinor")))
        assertEquals(1, backs)
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `BR-DBT-014 the borrower's repayment goes to the lender, and never more than what is owed`() {
        me()
        friend()
        contact("luis.x")
        val bank = ready(account("Bank", balance = 50_000_000))
        debt("borrowed", bank)
        link("accepted", "u-luis", "d-1")
        download()
        show { DebtsRoute() }
        tap("debt-record-d-1")
        assertFalse(exists("record-increase"))
        amount("record-amount", "300000")
        tap("record-save")
        waitFor("a refusal") { notices.isNotEmpty() }
        assertTrue(notices.single().second)
        amount("record-amount", "50000")
        tap("record-save")
        confirm(R.string.lnk_done_repay)
        assertEquals("5000000", sent("amountMinor"))
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `BR-DBT-014 the lender is told that only the borrower records repayments`() {
        me()
        friend()
        contact("luis.x")
        debt("lent", ready(account("Bank")))
        link("accepted", "me", "d-1")
        download()
        show { DebtsRoute() }
        tap("debt-record-d-1")
        told(R.string.lnk_only_borrower)
        tap("debt-d-1")
        tap("debts-new")
        tap("debts-lent")
        assertEquals(listOf<Route>(Route.DebtDetail("d-1"), Route.NewDebt("lent")), opened)
    }

    @Test
    fun `BR-DBT-013 a linked debt offers no date of its own, and an unlinked one moves it after confirming`() {
        me()
        contact("luis.x")
        val bank = ready(account("Bank"))
        debt("lent", bank)
        link("accepted", "me", "d-1")
        download()
        show { DebtDetailRoute("d-1") }
        node("linked-debt")
        assertFalse(exists("debt-extend"))
        // The other person deleted their data: the debt is the user's alone again.
        feed.gone("debt_link", "l-1")
        download()
        tap("debt-extend")
        compose.onNodeWithText("Save").performClick()
        // The same date is not a later one.
        waitFor("a refusal") { notices.isNotEmpty() }
        assertTrue(notices.single().second)
    }

    private fun share() = runBlocking {
        db.groups().upsertSplit(SplitEntity("sp-1", "u-luis", null, "t-luis", "equal", currency = "COP"))
        db.groups().upsertShareOfSplit(SplitShareEntity("sh-1", "sp-1", "me", 2_000_000, "pending"))
    }

    @Test
    fun `AC-GRP-006-02 a share is accepted with an account and a date, or declined`() {
        me()
        friend()
        val bank = ready(account("Bank"))
        val cash = ready(account("Cash"))
        share()
        show { PendingShares() }
        tap("share-accept-sh-1")
        tap("share-account")
        tap("share-accounts-$cash")
        tap("share-due")
        compose.onNodeWithText("Save").performClick()
        tap("share-accept-save")
        told(R.string.share_accepted, error = false)
        assertEquals(listOf("AnswerSplitShare", cash), listOf(api.types().single(), sent("accountId")))
        assertTrue(cash != bank)
        tap("share-decline-sh-1")
        confirm(R.string.share_declined)
    }

    @Test
    fun `DEC-209 without an account the user is taken to create one`() {
        me()
        friend()
        share()
        show { PendingShares() }
        tap("share-accept-sh-1")
        tap("confirm-yes")
        assertEquals(listOf<Route>(Route.EditAccount()), opened)
        assertTrue(api.types().isEmpty())
    }

    private fun contact(linked: String? = null) = runBlocking { db.counterparties().upsertRow(CounterpartyEntity("cp-luis", "Luis", "G", linkedUsername = linked)) }

    @Test
    fun `AC-CPT-005-01 a contact is linked to a friend after confirming, and a failure is told`() {
        me()
        friend()
        contact()
        contactAnswer = LinkAnswer.NoConnection
        show { ContactLink("cp-luis") }
        tap("contact-link-choose")
        tap("contact-friends-u-luis")
        tap("confirm-yes")
        waitFor("a message") { notices.isNotEmpty() }
        assertTrue(notices.single().second)
        contactAnswer = LinkAnswer.Linked("luis.x")
        tap("contact-link-choose")
        tap("contact-friends-u-luis")
        tap("confirm-yes")
        waitFor("a message") { notices.size == 2 }
        assertFalse(notices.last().second)
        node("contact-unlink")
    }

    @Test
    fun `AC-CPT-005-02 the link is removed after confirming`() {
        me()
        contact("luis.x")
        show { ContactLink("cp-luis") }
        tap("contact-unlink")
        tap("confirm-yes")
        waitFor("a message") { notices.isNotEmpty() }
        assertFalse(notices.single().second)
        assertEquals(null, runBlocking { db.counterparties().counterparty("cp-luis")!!.linkedUsername })
    }

    @Test
    fun `DEC-209 an expense is split with friends by amounts, and a missing value is told`() {
        me()
        friend()
        friend("u-marta", "Marta")
        val wallet = account("Wallet", balance = 10_000_000)
        later()
        val spent = runBlocking { ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH))) }
        ready(wallet)
        var closed = false
        show { SplitWithFriends(spent, 1_000_000, "COP", onDone = { closed = true }) }
        tap("split-friend-u-luis")
        tap("split-mode-amounts")
        amount("split-value-me", "6000")
        tap("split-save")
        told(R.string.split_missing_value)
        // BR-GRP-003: the parts add up to the expense.
        amount("split-value-u-luis", "3000")
        tap("split-save")
        waitFor("a refusal") { notices.size == 2 }
        assertTrue(notices.last().second)
        amount("split-value-u-luis", "4000")
        tap("split-save")
        confirm(R.string.split_sent)
        assertEquals("ProposeSplit", api.types().single())
        assertTrue(closed)
    }
}
