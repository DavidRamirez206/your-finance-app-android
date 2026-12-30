package com.yourfinanceapp.app.e2e

import com.yourfinanceapp.app.core.sync.LiveSocket
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.debts.domain.NetSettled
import com.yourfinanceapp.app.debts.domain.NetSettlement
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.groups.domain.ShareInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.shopping.domain.ItemInput
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.group.SplitMode
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.PlanSplit
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Two people sharing things through a real server, each with the app's real data layer. It runs only with
 * `YFA_E2E_URL` (http://localhost:8080 while `scripts/local-server.sh start --fake` is on); otherwise it is skipped.
 */
@RunWith(RobolectricTestRunner::class)
class TwoPhonesTest {
    private val url = System.getenv("YFA_E2E_URL").orEmpty()
    private lateinit var ana: Device
    private lateinit var luis: Device
    private val due = LocalDate.now().plusDays(30)
    private var category = ""

    @Before
    fun friends() = runBlocking {
        assumeTrue("YFA_E2E_URL is not set", url.isNotBlank())
        ana = Device(url, "Ana").also { it.register() }
        luis = Device(url, "Luis").also { it.register() }
        done(ana.social.sendRequest(luis.userId))
        luis.sync()
        done(luis.social.accept(luis.social.received().first().single().id))
        ana.sync()
        assertEquals(listOf(luis.userId), ana.social.friends().first().map { it.userId })
    }

    @After
    fun close() = listOfNotNull(if (::ana.isInitialized) ana else null, if (::luis.isInitialized) luis else null).forEach { it.db.close() }

    private suspend fun share(kind: String, id: String) {
        done(ana.sharing.invite(kind, id, listOf(luis.userId)))
        luis.sync()
        done(luis.sharing.accept(luis.sharing.received().first().single().id))
        ana.sync()
    }

    @Test
    fun `a joint account is used by both, online, and only its owner closes it`(): Unit = runBlocking {
        val house = ana.account("House", 100_000_00)
        share("account", house)
        assertEquals(100_000_00, luis.balance(house))
        val lunch = ok(luis.expense(house, 10_000_00))
        assertEquals(90_000_00, luis.balance(house))
        ana.sync()
        assertEquals(90_000_00, ana.balance(house))
        assertEquals(luis.userId, ana.db.ledger().transaction(lunch)!!.recordedBy)
        // Only its author changes it; more than it holds is refused.
        assertTrue(refusal(ana.transactions.delete(lunch)).startsWith("BR-ACC-021"))
        assertTrue(refusal(ana.expense(house, 95_000_00)).startsWith("BR-ACC-004"))
        luis.connected = false
        assertEquals("BR-XCT-009 offline", refusal(luis.expense(house, 1_00)))
        luis.connected = true
        assertTrue(luis.db.outbox().all().isEmpty())
        // Closing it: not by a member, not with money, and then by its owner.
        assertTrue(refusal(luis.accounts.disable(house)).startsWith("BR-SHR-001"))
        assertTrue(refusal(ana.accounts.disable(house)).startsWith("BR-ACC-026"))
        ok(luis.expense(house, 90_000_00))
        ana.sync()
        ok(ana.accounts.disable(house))
        assertTrue(ana.db.ledger().account(house)!!.disabled)
        luis.sync()
        assertTrue(luis.db.ledger().account(house)!!.disabled)
    }

    @Test
    fun `an expense corrected out of the joint account is no longer seen by the other person`(): Unit = runBlocking {
        val house = ana.account("House", 100_000_00); val wallet = ana.account("Wallet", 50_000_00)
        share("account", house)
        val gift = ok(ana.expense(house, 20_000_00)); luis.sync()
        assertEquals(20_000_00L, luis.db.ledger().transaction(gift)!!.amountMinor)
        fun paidFrom(account: String) = TransactionInput(id = gift, type = TransactionType.EXPENSE, amountMinor = 20_000_00, accountId = account, categoryId = category, paymentMethod = PaymentMethod.CASH)
        category = ana.category(TransactionType.EXPENSE)
        ok(ana.transactions.edit(paidFrom(wallet))); ana.sync(); luis.sync()
        assertNull(luis.db.ledger().transaction(gift))
        assertEquals(100_000_00L, luis.balance(house)); assertEquals(30_000_00L, ana.balance(wallet))
        // And it comes back if it returns to the joint account.
        ok(ana.transactions.edit(paidFrom(house))); ana.sync(); luis.sync()
        assertEquals(house, luis.db.ledger().transaction(gift)!!.accountId)
        assertEquals(80_000_00L, luis.balance(house))
    }

    @Test
    fun `whoever leaves a joint account comes back when the one who stayed invites them, the owner too`(): Unit = runBlocking {
        val house = ana.account("House", 100_000_00)
        share("account", house)
        suspend fun leaves(phone: Device, stays: Device) {
            done(phone.sharing.leave("account", house))
            assertNull(phone.db.ledger().account(house))
            stays.sync()
            // DEC-107: it is now of the one who stayed.
            assertNull(stays.db.ledger().account(house)!!.ownerId)
            ok(stays.expense(house, 1_000_00)); stays.sync()
            // BR-ACC-025: an ordinary account again, that works without connection and takes pockets.
            assertEquals(emptyList(), stays.db.sharing().members("account", house))
            stays.connected = false; ok(stays.transactions.delete(ok(stays.expense(house, 1_00)))); stays.connected = true; stays.sync()
            done(stays.sharing.invite("account", house, listOf(phone.userId)))
            phone.sync()
            done(phone.sharing.accept(phone.sharing.received().first().single().id))
            stays.sync()
            assertEquals(stays.balance(house), phone.balance(house))
        }
        leaves(luis, stays = ana)
        leaves(ana, stays = luis)
        leaves(luis, stays = ana)
    }

    @Test
    fun `a change of one reaches the open app of the other`(): Unit = runBlocking {
        val house = ana.account("House", 100_000_00)
        share("account", house)
        val scope = CoroutineScope(Dispatchers.IO)
        val told = CompletableDeferred<Unit>()
        val socket = LiveSocket(ana.http, ana.endpoint, { "local" }, scope) { told.complete(Unit) }
        try {
            socket.start()
            kotlinx.coroutines.delay(1_500)
            ok(luis.expense(house, 1_000_00))
            withTimeout(10_000) { told.await() }
        } finally {
            socket.stop()
            scope.cancel()
        }
        ana.sync()
        assertEquals(99_000_00, ana.balance(house))
    }

    @Test
    fun `a shared fixed expense is split, paid by both and skipped online`(): Unit = runBlocking {
        val house = ana.account("House", 100_000_00)
        share("account", house)
        val start = LocalDate.now().plusDays(2)
        val rent = done(ana.plans.create(PlannedPaymentInput(
            type = TransactionType.EXPENSE, name = "Rent", categoryId = ana.category(TransactionType.EXPENSE), accountId = house, amountMinor = 60_000_00, currency = "COP",
            paymentMethod = PaymentMethod.CASH, paymentDate = start, recurrence = RecurrenceSpec("month", end = "never"), split = PlanSplit.EQUAL,
        )))
        luis.sync()
        val wallet = luis.account("Wallet", 50_000_00)
        assertEquals(listOf(30_000_00L, 30_000_00L), luis.plans.shares(rent).map { it.amountMinor })
        done(luis.plans.acceptShare(rent, wallet))
        val dates = luis.db.plans().observeOccurrences().first().filter { it.plannedPaymentId == rent }.sortedBy { it.dueDate }
        done(luis.plans.confirmShare(dates[0].id))
        assertEquals(20_000_00, luis.balance(wallet))
        assertEquals(130_000_00, luis.balance(house))
        ana.sync()
        assertEquals(setOf(luis.userId), ana.plans.whoPaid(dates[0].id).filter { it.paid }.map { it.userId }.toSet())
        done(ana.plans.pay(dates[0].id))
        assertEquals(70_000_00, ana.balance(house))
        // Paid by one while the other had it pending: the late one is told, and nothing stays in the queue.
        assertTrue(refusal(ana.planned.skip(dates[0].id)).isNotBlank())
        ok(ana.planned.skip(dates[1].id))
        assertEquals("skipped", ana.db.plans().occurrence(dates[1].id)!!.state)
        luis.sync()
        assertEquals("skipped", luis.db.plans().occurrence(dates[1].id)!!.state)
        assertTrue(refusal(luis.planned.skip(dates[2].id)).startsWith("BR-PLN-017"))
        assertTrue(ana.db.outbox().all().isEmpty())
    }

    @Test
    fun `the repayment of a split expense reaches the payer, who confirms or rejects it`(): Unit = runBlocking {
        val cash = ana.account("Cash", 100_000_00)
        val wallet = luis.account("Wallet", 50_000_00)
        val home = done(ana.groups.create("Home", "#2E7D32"))
        share("group", home)
        done(ana.groups.shareAccount(home, cash))
        val dinner = ok(ana.expense(cash, 40_000_00))
        ana.sync()
        done(ana.groups.attachExpense(dinner, home))
        done(ana.groups.proposeSplit(home, dinner, SplitMode.EQUAL, listOf(ShareInput(ana.userId), ShareInput(luis.userId))))
        luis.sync()
        val share = luis.db.groups().observePendingShares(luis.userId).first().single()
        assertEquals(20_000_00, share.amountMinor)
        val food = luis.db.ledger().categoryIdByKey("food_drinks_groceries")
        done(luis.groups.acceptShare(share.shareId, wallet, due, food))
        // BR-GRP-006: each one spent their half, and neither debt moved money.
        ana.sync()
        assertEquals(20_000_00, ana.db.debts().partsOf(dinner).single().sharedMinor)
        luis.db.planning().debts().single().let { assertEquals(listOf<Any?>(20_000_00L, food, true), listOf(it.sharedMinor, it.sharedCategoryId, it.sharedAt != null)) }
        val link = luis.links.observeLinks().first().single()
        assertEquals("accepted", link.state)
        fun repayment(amount: Long) = DebtRecordInput(debtId = link.borrowerDebtId!!, action = DebtAction.REPAY, accountId = wallet, amountMinor = amount)
        done(luis.links.repay(repayment(5_000_00)))
        assertEquals(45_000_00, luis.balance(wallet))
        ana.sync()
        done(ana.links.confirmRepayment(ana.links.observeEvents(link.id).first().single { it.state == "pending" }.id, cash))
        assertEquals(65_000_00, ana.balance(cash))
        done(luis.links.repay(repayment(15_000_00)))
        ana.sync()
        done(ana.links.rejectRepayment(ana.links.observeEvents(link.id).first().single { it.state == "pending" }.id))
        luis.sync()
        assertEquals(45_000_00, luis.balance(wallet))
        assertEquals(15_000_00, luis.db.debts().debt(link.borrowerDebtId!!)!!.outstandingMinor)
        assertEquals(15_000_00, ana.db.debts().debt(link.lenderDebtId)!!.outstandingMinor)
    }

    @Test
    fun `money lent to a friend is accepted, and its amount and date change when both agree`(): Unit = runBlocking {
        val cash = ana.account("Cash", 100_000_00)
        val wallet = luis.account("Wallet", 0)
        val contact = ok(ana.people.create("Luis", "Prueba"))
        ana.sync()
        assertTrue(ana.people.link(contact, luis.userId) is com.yourfinanceapp.app.counterparties.domain.LinkResult.Linked)
        ana.sync()
        done(ana.links.lend(DebtInput(kind = DebtKind.LENT, counterpartyId = contact, accountId = cash, amountMinor = 30_000_00, dueDate = due, linked = true)))
        assertEquals(70_000_00, ana.balance(cash))
        luis.sync()
        val link = luis.links.observeLinks().first().single()
        done(luis.links.accept(link.id, wallet))
        assertEquals(30_000_00, luis.balance(wallet))
        ana.sync()
        assertEquals("BR-DBT-013 both_agree", refusal(ana.debts.extend(link.lenderDebtId, due.plusDays(1))))
        done(ana.links.proposeAdjustment(link.id, -5_000_00))
        luis.sync()
        done(luis.links.answerChange(luis.links.observeEvents(link.id).first().single { it.state == "pending" }.id, accept = true))
        done(luis.links.proposeDueDate(link.id, due.plusDays(10)))
        ana.sync()
        done(ana.links.answerChange(ana.links.observeEvents(link.id).first().single { it.state == "pending" }.id, accept = true))
        luis.sync()
        val borrowed = luis.links.observeLinks().first().single().borrowerDebtId!!
        listOf(ana.db.debts().debt(link.lenderDebtId)!!, luis.db.debts().debt(borrowed)!!).forEach {
            assertEquals(25_000_00, it.outstandingMinor)
            assertEquals(due.plusDays(10).toString(), it.dueDate)
        }
    }

    @Test
    fun `a list and a goal are shared, and what someone leaves goes from their phone`(): Unit = runBlocking {
        val market = ok(ana.shopping.create("Market", null, "COP", listOf(ItemInput("Rice", 5_000_00))))
        ana.sync()
        share("list", market)
        ok(luis.shopping.addItem(market, ItemInput("Milk", 4_000_00)))
        ana.sync()
        val items = ana.shopping.observeItems(market).first()
        assertEquals(setOf("Rice", "Milk"), items.map { it.name }.toSet())
        ok(ana.shopping.check(items.first { it.name == "Milk" }.id, true))
        luis.sync()
        assertTrue(luis.shopping.observeItems(market).first().first { it.name == "Milk" }.bought)
        done(luis.sharing.leave("list", market))
        assertNull(luis.shopping.observeList(market).first())

        val trip = ana.account("Trip", 0, AccountType.SAVINGS)
        share("account", trip)
        val goal = ok(ana.goals.create(GoalInput(name = "Trip", targetMinor = 100_000_00, currency = "COP", desiredDate = due, color = "#2E7D32", icon = "cat_food_groceries", accountIds = listOf(trip))))
        val wallet = luis.account("Wallet", 50_000_00)
        ok(luis.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 20_000_00, sourceAccountId = wallet, destinationAccountId = trip, paymentMethod = PaymentMethod.CASH)))
        ana.sync()
        assertEquals(listOf(luis.userId to 20_000_00L), ana.goals.contributions(goal).filter { it.amountMinor != 0L }.map { it.userId to it.amountMinor })
        assertEquals(20_000_00, ana.goals.progress(goal)!!.savedMinor)

        // AC-SOC-005-02: once they are not friends, neither invites the other.
        done(ana.social.unfriend(luis.userId))
        val other = ana.account("Other", 0)
        assertTrue(refusal(ana.sharing.invite("account", other, listOf(luis.userId))).startsWith("BR-SHR"))
    }

    @Test
    fun `money in a pocket reaches the other phone of the person, saves for a goal and is not spent`(): Unit = runBlocking {
        val nequi = ana.account("Nequi", 500_000_00, AccountType.SAVINGS)
        val trip = ok(ana.pockets.create(PocketInput(nequi, "Trip", "#2e7d32", "cat_finance_savings")))
        ok(ana.pockets.put(trip, 200_000_00))
        ana.sync()
        val tablet = ana.anotherPhone()
        try {
            assertEquals(listOf("Trip" to 200_000_00L), tablet.pockets.observe(nequi).first()!!.pockets.map { it.name to it.amountMinor })
            assertEquals(listOf(200_000_00L), tablet.pockets.moves(trip).first().map { it.deltaMinor })
            assertEquals("BR-ACC-032 in_pockets", refusal(tablet.expense(nequi, 300_000_01)))
            ok(tablet.pockets.take(trip, 50_000_00))
            tablet.sync()
            ana.sync()
            assertEquals(150_000_00L, ana.db.pockets().pocket(trip)!!.amountMinor)
            val goal = ok(ana.goals.create(GoalInput("Japan", null, 1_000_000_00, "COP", 0, due, "#2e7d32", "cat_finance_savings", pocketIds = listOf(trip))))
            ana.sync()
            tablet.sync()
            assertEquals(150_000_00L, tablet.goals.progress(goal)!!.savedMinor)
            assertEquals("BR-ACC-032 goal", refusal(tablet.pockets.delete(trip)))
            ok(ana.goals.delete(goal))
            // DEC-279: with money it is not deleted; it goes back to the account first.
            assertEquals("BR-ACC-032 not_empty", refusal(ana.pockets.delete(trip)))
            ok(ana.pockets.take(trip, 150_000_00))
            ok(ana.pockets.delete(trip))
            ana.sync()
            tablet.sync()
            assertTrue(tablet.pockets.observe(nequi).first()!!.pockets.isEmpty())
            ok(tablet.expense(nequi, 500_000_00))
            tablet.sync()
        } finally {
            tablet.db.close()
        }
    }

    @Test
    fun `a salary goes straight into the joint account and both see it`(): Unit = runBlocking {
        val house = ana.account("House", 0)
        share("account", house)
        val salary = ok(luis.transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 40_000_00, accountId = house, categoryId = luis.category(TransactionType.INCOME), paymentMethod = PaymentMethod.CASH)))
        assertEquals(40_000_00L, luis.balance(house))
        ana.sync()
        assertEquals(40_000_00L, ana.balance(house))
        assertEquals(luis.userId, ana.db.ledger().transaction(salary)!!.recordedBy)
        // A joint account has no pockets, on the phone nor on the server.
        assertEquals("BR-ACC-032 joint", refusal(ana.pockets.create(PocketInput(house, "Trip", "#2e7d32", "cat_finance_savings"))))
    }

    @Test
    fun `two friends who owe each other settle it with one payment that the other confirms`(): Unit = runBlocking {
        val cash = ana.account("Cash", 100_000_00)
        val wallet = luis.account("Wallet", 100_000_00)
        val contact = ok(ana.people.create("Luis", "Prueba"))
        ana.sync()
        assertTrue(ana.people.link(contact, luis.userId) is com.yourfinanceapp.app.counterparties.domain.LinkResult.Linked)
        ana.sync()
        done(ana.links.lend(DebtInput(kind = DebtKind.LENT, counterpartyId = contact, accountId = cash, amountMinor = 20_000_00, dueDate = due, linked = true)))
        luis.sync()
        done(luis.links.accept(luis.links.observeLinks().first().single().id, wallet))
        ana.sync()
        ok(ana.debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = contact, accountId = cash, amountMinor = 15_000_00, dueDate = due)))
        ana.sync()
        assertEquals(5_000_00L, ana.nets.observe().first().single().net.netMinor)
        assertEquals(NetSettled(2, 2), ok(ana.nets.settle(NetSettlement(contact, "COP", cash, paid = true))))
        ana.sync()
        // 100,000 − 20,000 lent + 15,000 borrowed + 5,000 of the net.
        assertEquals(100_000_00L, ana.balance(cash))
        assertTrue(ana.nets.observe().first().isEmpty())
        luis.sync()
        val link = luis.links.observeLinks().first().single()
        done(luis.links.confirmRepayment(luis.links.observeEvents(link.id).first().single { it.state == "pending" }.id, wallet))
        assertEquals(100_000_00L, luis.balance(wallet))
    }

    @Test
    fun `friends compete to save, and one leaves`(): Unit = runBlocking {
        suspend fun goal(phone: Device, saved: Long): String {
            val fund = phone.account("Fund", saved, AccountType.SAVINGS)
            return ok(phone.goals.create(GoalInput("Trip", null, 100_000_00, "COP", 0, due, "#2E7D32", "cat_finance_savings", accountIds = listOf(fund)))).also { phone.sync() }
        }
        val mine = goal(ana, 10_000_00); val theirs = goal(luis, 40_000_00)
        val race = done(ana.challenges.create("Race", due, mine, listOf(luis.userId)))
        luis.sync()
        done(luis.challenges.join(luis.challenges.observeInvitations().first().single(), theirs))
        ana.sync()
        assertEquals(2, ana.challenges.observe().first().single().standings.size)
        // BR-GOL-008: what each one saves since they joined, of what they were missing: 45 of 90 and nothing of 60.
        val salary = TransactionInput(type = TransactionType.INCOME, amountMinor = 45_000_00, accountId = ana.db.ledger().observeAccountsOnce().single().id, categoryId = ana.category(TransactionType.INCOME), paymentMethod = PaymentMethod.CASH)
        ok(ana.transactions.record(salary)); ana.sync(); luis.sync(); ana.sync()
        for (phone in listOf(ana, luis)) assertEquals(listOf("Ana" to 50, "Luis" to 0), phone.challenges.observe().first().single().standings.map { it.row.firstName to it.row.percent })
        done(ana.challenges.rename(race, "Big race")); luis.sync()
        assertEquals("Big race", luis.challenges.observe().first().single().challenge.name)
        done(luis.challenges.leave(race))
        assertTrue(luis.challenges.observe().first().isEmpty())
        ana.sync()
        done(ana.challenges.cancel(race)); ana.sync()
        assertTrue(ana.challenges.observe().first().none { !it.closed })
    }

    @Test
    fun `a group has a budget that both follow`(): Unit = runBlocking {
        val cash = ana.account("Cash", 100_000_00)
        val home = done(ana.groups.create("Home", "#2E7D32")); share("group", home)
        done(ana.groups.shareAccount(home, cash))
        val food = com.yourfinanceapp.app.groups.domain.GroupBudgetInput("Food", null, com.yourfinanceapp.rules.budget.BudgetPeriod.MONTHLY, amountMinor = 50_000_00, currency = "COP")
        val budget = done(ana.groups.saveBudget(home, food))
        val lunch = ok(ana.expense(cash, 20_000_00)); ana.sync()
        done(ana.groups.attachExpense(lunch, home)); luis.sync(); ana.sync()
        assertEquals(20_000_00L, ana.groups.budgetProgress(budget)!!.spentMinor)
        assertEquals(ana.groups.budgetProgress(budget), luis.groups.budgetProgress(budget))
        done(ana.groups.saveBudget(home, food.copy(amountMinor = 10_000_00), budget)); luis.sync()
        assertEquals(10_000_00L, luis.groups.budgetProgress(budget)!!.amountMinor)
        done(ana.groups.deleteBudget(budget)); luis.sync()
        assertTrue(luis.groups.observeBudgets(home).first().isEmpty())
        done(luis.sharing.leave("group", home)); ana.sync()
        assertTrue(luis.groups.observeGroups().first().isEmpty())
        done(ana.groups.delete(home))
    }

    @Test
    fun `whoever joins last receives everything that was there`(): Unit = runBlocking {
        val eva = Device(url, "Eva").also { it.register() }
        try {
            done(ana.social.sendRequest(eva.userId)); eva.sync(); done(eva.social.accept(eva.social.received().first().single().id)); ana.sync()
            // A joint account with a shared fixed expense that Luis already paid his part of.
            val house = ana.account("House", 100_000_00); share("account", house); ok(ana.expense(house, 5_000_00))
            val rent = done(ana.plans.create(PlannedPaymentInput(
                type = TransactionType.EXPENSE, name = "Rent", categoryId = ana.category(TransactionType.EXPENSE), accountId = house, amountMinor = 60_000_00, currency = "COP",
                paymentMethod = PaymentMethod.CASH, paymentDate = LocalDate.now().plusDays(2), recurrence = RecurrenceSpec("month", end = "never"), split = PlanSplit.EQUAL,
            )))
            luis.sync(); done(luis.plans.acceptShare(rent, luis.account("Wallet", 50_000_00)))
            val first = luis.db.plans().observeOccurrences().first().filter { it.plannedPaymentId == rent }.minBy { it.dueDate }
            done(luis.plans.confirmShare(first.id)); ana.sync()
            // A group with an account, its movements, a budget and a lunch already split.
            val home = done(ana.groups.create("Home", "#2E7D32")); share("group", home)
            val cash = ana.account("Cash", 100_000_00); ok(ana.expense(cash, 7_000_00)); ana.sync()
            done(ana.groups.shareAccount(home, cash))
            done(ana.groups.saveBudget(home, com.yourfinanceapp.app.groups.domain.GroupBudgetInput("Food", null, com.yourfinanceapp.rules.budget.BudgetPeriod.MONTHLY, amountMinor = 50_000_00, currency = "COP")))
            val purse = ana.account("Purse", 40_000_00); val lunch = ok(ana.expense(purse, 20_000_00)); ana.sync()
            done(ana.groups.attachExpense(lunch, home))

            for ((kind, id) in listOf("account" to house, "group" to home)) {
                done(ana.sharing.invite(kind, id, listOf(eva.userId))); eva.sync()
                done(eva.sharing.accept(eva.sharing.received().first().single().id)); eva.sync()
            }
            assertEquals(setOf(luis.userId), eva.plans.whoPaid(first.id).filter { it.paid }.map { it.userId }.toSet())
            assertEquals(20_000_00L, eva.db.ledger().transaction(lunch)?.amountMinor ?: eva.groups.budgetProgress(eva.groups.observeBudgets(home).first().single().id)!!.spentMinor)
            val fresh = eva.anotherPhone(rates = false)
            try {
                val (had, whole) = eva.holds() to fresh.holds()
                for (table in had.keys - setOf("invitation")) assertEquals(whole[table]!!.keys, had[table]!!.keys, table)
            } finally { fresh.db.close() }
        } finally { eva.db.close() }
    }
}
