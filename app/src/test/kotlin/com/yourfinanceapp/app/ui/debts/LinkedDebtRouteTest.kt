package com.yourfinanceapp.app.ui.debts

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.DebtEntity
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
    fun `AC-DBT-011-04 into an account in another currency enters what the rate of the day says`() {
        me()
        friend()
        currencies("USD" to "1", "COP" to "4000")
        val dollars = ready(account("Dollars", currency = "USD"))
        link("pending", "u-luis")
        download()
        show { LinkedDebtsRoute() }
        tap("linked-yes-l-1")
        tap("money-in-account")
        tap("money-in-accounts-$dollars")
        waitFor("the converted amount") { exists("money-in-converted-amount") }
        declined("money-in-save", "money-in-converted-amount")
        tap("money-in-save")
        confirm(R.string.lnk_done_accept)
        assertEquals("5000", sent("accountAmountMinor"))
        closed("money-in")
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
    fun `FR-DBT-012 the lender receives a repayment, or says it did not arrive`() {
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
    fun `AC-DBT-012-07 the borrower confirms from which account they paid`() {
        me()
        friend()
        val bank = ready(account("Bank"))
        debt("borrowed", bank)
        link("accepted", "u-luis", "d-1")
        event("e-1", "repayment", "u-luis")
        download()
        show { LinkedDebtsRoute() }
        tap("linked-yes-e-1")
        assertTrue(shown("The money leaves the account you choose"))
        tap("money-in-save")
        confirm(R.string.lnk_done_receive)
        assertEquals(bank, sent("accountId"))
    }

    @Test
    fun `AC-GRP-006-12 the user's part of an expense says how it counts, and its category is changed`() {
        me()
        friend()
        contact("luis.x")
        val bank = ready(account("Bank"))
        runBlocking { db.debts().upsert(DebtEntity("d-1", "borrowed", "cp-luis", bank, "COP", 2_000_000, 2_000_000, "2026-04-30", "active", null, 0, sharedMinor = 2_000_000, sharedAt = 0)) }
        show { DebtDetailRoute("d-1") }
        node("debt-part")
        assertTrue(shown("Your part of a shared expense: 20.000 COP count as your expense in no category"))
        tap("debt-part-category")
        waitFor("the categories") { exists("category-picker") }
        category()
        confirm(R.string.part_category_done)
        assertEquals("ClassifyPart", outbox().single().type)
    }

    @Test
    fun `AC-GRP-008-02 a part of someone without the app is given up from its debt`() {
        me()
        contact()
        val bank = ready(account("Bank"))
        runBlocking { db.debts().upsert(DebtEntity("d-1", "lent", "cp-luis", bank, "COP", 2_000_000, 2_000_000, "2026-04-30", "active", null, 0, sharedMinor = 2_000_000, sharedTransactionId = "t-1")) }
        val movements = mutableListOf<String>()
        show { androidx.compose.runtime.CompositionLocalProvider(com.yourfinanceapp.app.ui.transactions.LocalOpenTransaction provides { id: String -> movements += id }) { DebtDetailRoute("d-1") } }
        tap("debt-part-expense")
        assertEquals(listOf("t-1"), movements)
        tap("debt-part-give-up")
        confirm(R.string.part_given_up)
        assertEquals("GiveUpPart", outbox().single().type)
        waitFor("the debt closes") { backs == 1 }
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
        val restore = showRestorable { LinkedDebtsRoute("d-1") }
        tap("linked-yes-e-1")
        confirm(R.string.lnk_done_change)
        tap("linked-no-e-2")
        confirm(R.string.lnk_done_change_no)
        tap("linked-adjust")
        tap("adjust-less")
        tap("adjust-more")
        tap("adjust-less")
        amount("adjust-amount", "100")
        // Android closes the app in the background: the sheet is still open with what was typed.
        restore()
        declined("adjust-save", "adjust-sheet")
        tap("adjust-save")
        confirm(R.string.lnk_done_propose)
        closed("adjust-sheet")
        assertEquals("-10000", sent("amountMinor"))
        tap("linked-due")
        // The calendar starts on the first date later than the one it has (BR-DBT-005).
        tap("day-save")
        confirm(R.string.lnk_done_propose)
        assertEquals("2026-05-01", sent("dueDate"))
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
    fun `AC-DBT-012-07 the lender records that they were paid, once the friend accepted the debt`() {
        me()
        friend()
        contact("luis.x")
        debt("lent", ready(account("Bank")))
        link("pending", "me", "d-1")
        download()
        show { DebtsRoute() }
        tap("debt-record-d-1")
        told(R.string.msg_dbt_linked_pending)
        feed.row("debt_link", """{"id":"l-1","lender_id":"me","borrower_id":"u-luis","lender_debt_id":"d-1","borrower_debt_id":"d-2","currency":"COP","amount_minor":20000000,"due_date":"2026-04-30","state":"accepted"}""")
        download()
        tap("debt-record-d-1")
        amount("record-amount", "50000")
        tap("record-save")
        confirm(R.string.lnk_done_repay)
        assertEquals("5000000", sent("amountMinor"))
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
        // The calendar starts on the first date later than the one it had.
        val before = java.time.LocalDate.parse(runBlocking { db.debts().debt("d-1")!!.dueDate!! })
        tap("day-save")
        confirm(com.yourfinanceapp.app.core.Action.DEBT_EXTENDED.done)
        assertEquals(before.plusDays(1).toString(), runBlocking { db.debts().debt("d-1")!!.dueDate })
    }

    /** Picks an expense category in the open picker. */
    private fun category(): String {
        val id = runBlocking { groceries }
        type("category-search", "Grocer")
        tap("pick-$id")
        return id
    }

    private fun share() = runBlocking {
        db.groups().upsertSplit(SplitEntity("sp-1", "u-luis", null, "t-luis", "equal", currency = "COP"))
        db.groups().upsertShareOfSplit(SplitShareEntity("sh-1", "sp-1", "me", 2_000_000, "pending"))
    }

    @Test
    fun `FR-GRP-006 a share is accepted with an account and a date, or declined`() {
        me()
        friend()
        val bank = ready(account("Bank"))
        val cash = ready(account("Cash"))
        share()
        val restore = showRestorable { PendingShares() }
        tap("share-accept-sh-1")
        tap("share-account")
        tap("share-accounts-$cash")
        restore()
        tap("share-due")
        compose.onNodeWithText("Save").performClick()
        tap("share-category")
        waitFor("the categories") { exists("category-picker") }
        val chosen = category()
        declined("share-accept-save", "share-accept-save")
        assertTrue(api.types().isEmpty())
        tap("share-accept-save")
        confirm(R.string.share_accepted)
        closed("share-accept-save")
        assertEquals(listOf("AnswerSplitShare", cash, chosen), listOf(api.types().single(), sent("accountId"), sent("categoryId")))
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
    fun `FR-CPT-005 a contact is linked to a friend after confirming, and a failure is told`() {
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
    fun `FR-CPT-005 the link is removed after confirming`() {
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

    @Test
    fun `AC-GRP-008-01 an expense is split with someone without the app, and nobody is asked`() {
        me()
        contact()
        val wallet = account("Wallet", balance = 10_000_000)
        later()
        val spent = runBlocking { ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH))) }
        ready(wallet)
        runBlocking { db.outbox().deleteAll() }
        var closed = false
        show { SplitWithFriends(spent, 1_000_000, "COP", onDone = { closed = true }) }
        tap("split-person-add")
        tap("split-people-cp-luis")
        tap("split-person-remove-cp-luis")
        tap("split-person-add")
        tap("split-people-cp-luis")
        tap("split-due")
        compose.onNodeWithText("Save").performClick()
        tap("split-save")
        confirm(R.string.split_done)
        assertTrue(closed)
        assertTrue(api.types().isEmpty())
        assertEquals("ShareWithPerson", outbox().single().type)
        assertEquals(500_000L, runBlocking { db.debts().partsOf(spent).single().sharedMinor })
    }

    @Test
    fun `AC-GRP-008-01 the detail of a split expense says who owes the rest, and each part opens its debt`() {
        me()
        contact()
        val wallet = account("Wallet", balance = 10_000_000)
        later()
        val spent = runBlocking { ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH))) }
        val splitting = androidx.compose.runtime.mutableStateOf(true)
        show {
            if (splitting.value) SplitWithFriends(spent, 1_000_000, "COP", onDone = { splitting.value = false })
            else com.yourfinanceapp.app.ui.transactions.TransactionDetail(spent, androidx.lifecycle.viewmodel.compose.viewModel()) { }
        }
        tap("split-person-add")
        tap("split-people-cp-luis")
        tap("split-save")
        confirm(R.string.split_done)
        val debt = runBlocking { db.debts().partsOf(spent).single().id }
        waitFor("the parts") { exists("transaction-parts") }
        tap("transaction-part-$debt")
        waitFor("the debt") { opened.isNotEmpty() }
        assertEquals(com.yourfinanceapp.app.ui.shell.Route.DebtDetail(debt), opened.last())
    }
}
