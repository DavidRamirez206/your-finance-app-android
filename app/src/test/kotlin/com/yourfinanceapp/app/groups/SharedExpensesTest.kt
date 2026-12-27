package com.yourfinanceapp.app.groups

import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.updateTransaction
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.groups.domain.GroupUseCases
import com.yourfinanceapp.app.groups.domain.ShareInput
import com.yourfinanceapp.app.groups.domain.SharedExpenseUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.group.SplitMode
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.statistics.CashLine
import com.yourfinanceapp.rules.statistics.CashStatements
import com.yourfinanceapp.rules.time.Period
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/** Of a shared expense each one counts their part (BR-GRP-006), also with people without the app (FR-GRP-008). */
class SharedExpensesTest : SharedThingsTest() {
    private val shared by lazy { SharedExpenseUseCases(db, Outbox(db.outbox()), clock, GroupUseCases(db, online, DeviceRates(db), clock)) }
    private val source by lazy { StatisticsSource(db, DeviceRates(db), clock) }
    private val due = LocalDate.parse("2026-04-30")
    private lateinit var wallet: String

    private fun refused(answer: SocialAnswer<*>): String = assertIs<SocialAnswer.Refused>(answer, answer.toString()).let { "${it.ruleId} ${it.reason}" }

    private fun reason(result: RuleResult<*>): String = assertIs<RuleResult.Rejected>(result, result.toString()).violation.let { "${it.ruleId} ${it.detail}" }

    private fun done(answer: SocialAnswer<*>) { assertIs<SocialAnswer.Done<*>>(answer, answer.toString()) }

    private fun dinner(id: String? = null, amount: Long = 15_000_000) = TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH)
        .let { if (id == null) it else it.copy(id = id) }

    /** Ana pays 150,000.00 from "Wallet"; Marta has no app and Luis is a friend. */
    private fun paid(): String = runBlocking {
        me()
        db.counterparties().upsertRow(CounterpartyEntity("cp-marta", "Marta", "R"))
        db.counterparties().upsertRow(CounterpartyEntity("cp-pedro", "Pedro", ""))
        db.social().upsertFriend(FriendEntity("f-1", "u-luis", "luis.x", "Luis", "G", "avatar_fox", null, 0))
        wallet = account("Wallet", balance = 50_000_000)
        later()
        ok(transactions.record(dinner())).also { db.outbox().deleteAll() }
    }

    private suspend fun spent() = source.ownTransactions().filter { it.type == TransactionType.EXPENSE }.map { it.amountMinor }

    private val withMarta = listOf(ShareInput("me"), ShareInput("cp-marta", person = true))

    @Test
    fun `AC-GRP-008-01 the part of someone without the app is a debt, works offline and is not the user's expense`() = runBlocking {
        val expense = paid()
        isOnline = false
        done(shared.check(null, expense, SplitMode.EQUAL, withMarta, due))
        assertTrue(outbox().isEmpty())
        done(shared.split(null, expense, SplitMode.EQUAL, withMarta, due))
        val debt = db.debts().partsOf(expense).single()
        assertEquals(listOf<Any?>("lent", "cp-marta", wallet, 7_500_000L, 7_500_000L, "2026-04-30", null), listOf(debt.kind, debt.counterpartyId, debt.accountId, debt.outstandingMinor, debt.sharedMinor, debt.dueDate, debt.originTransactionId))
        assertEquals(35_000_000, balance(wallet))
        assertEquals(listOf(7_500_000L), spent())
        assertEquals(listOf("ShareWithPerson"), outbox().map { it.type })
        val view = shared.of(expense)!!
        assertEquals(7_500_000L to listOf(Triple("Marta R", 7_500_000L, debt.id)), view.ownMinor to view.parts.map { Triple(it.name, it.amountMinor, it.debtId) })
        // It is split once.
        assertEquals("BR-GRP-003 already_split", refused(shared.check(null, expense, SplitMode.EQUAL, withMarta, due)))
        assertEquals("BR-GRP-003 already_split", refused(shared.check(null, expense, SplitMode.EQUAL, listOf(ShareInput("me"), ShareInput("u-luis")), null)))
    }

    @Test
    fun `AC-GRP-008-04 with friends too, each friend is asked their part and the payer's carries the others'`() = runBlocking {
        val expense = paid()
        val people = listOf(ShareInput("me"), ShareInput("u-luis"), ShareInput("cp-marta", person = true))
        done(shared.split(null, expense, SplitMode.EQUAL, people, due))
        val sent = api.payload()
        assertEquals("amounts", sent.getValue("mode").jsonPrimitive.content)
        assertEquals(listOf("me 10000000", "u-luis 5000000"), sent.getValue("shares").jsonArray.map { it.jsonObject }.map { "${it.getValue("userId").jsonPrimitive.content} ${it.getValue("amountMinor").jsonPrimitive.content}" })
        assertEquals(5_000_000L, db.debts().partsOf(expense).single().sharedMinor)
    }

    @Test
    fun `AC-GRP-008-04 when the friends cannot be asked nobody owes anything`() = runBlocking {
        val expense = paid()
        isOnline = false
        assertEquals(SocialAnswer.Offline, shared.split(null, expense, SplitMode.EQUAL, listOf(ShareInput("me"), ShareInput("u-luis"), ShareInput("cp-marta", person = true)), due))
        assertTrue(db.debts().partsOf(expense).isEmpty())
    }

    @Test
    fun `AC-GRP-008-03 the parts add up, the people exist, the date is not past and the account is the user's`() = runBlocking {
        val expense = paid()
        fun amounts(own: Long, marta: Long) = listOf(ShareInput("me", own), ShareInput("cp-marta", marta, person = true))
        assertEquals("BR-GRP-003 sum", refused(shared.check(null, expense, SplitMode.AMOUNTS, amounts(1, 2), due)))
        assertTrue(refused(shared.check(null, expense, SplitMode.EQUAL, withMarta, LocalDate.parse("2020-01-01"))).startsWith("BR-DBT-005"))
        assertTrue(refused(shared.check(null, expense, SplitMode.EQUAL, withMarta, null)).startsWith("BR-DBT"))
        assertTrue(refused(shared.check(null, expense, SplitMode.EQUAL, listOf(ShareInput("me"), ShareInput("cp-none", person = true)), due)).startsWith("BR-DBT"))
        assertEquals("BR-XCT-008 not_found", refused(shared.split(null, "t-none", SplitMode.EQUAL, withMarta, due)))
        assertEquals("BR-GRP-003 too_many", refused(shared.check(null, expense, SplitMode.EQUAL, listOf(ShareInput("me")) + (1..10).map { ShareInput("cp-$it", person = true) }, due)))
        later()
        val income = ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 100, accountId = wallet, categoryId = salary, paymentMethod = PaymentMethod.CASH)))
        assertEquals("BR-GRP-003 not_expense", refused(shared.check(null, income, SplitMode.EQUAL, withMarta, due)))
        db.ledger().updateTransaction(db.ledger().transaction(expense)!!.copy(accountId = null))
        assertEquals("BR-GRP-003 joint_account", refused(shared.check(null, expense, SplitMode.EQUAL, withMarta, due)))
    }

    @Test
    fun `AC-GRP-006-13 an expense others owe a part of is not lowered below it, nor deleted`() = runBlocking {
        val expense = paid()
        done(shared.split(null, expense, SplitMode.EQUAL, withMarta, due))
        assertEquals("BR-GRP-006 amount", reason(transactions.edit(dinner(expense, 7_499_999))))
        assertEquals("BR-GRP-006 owed", reason(transactions.edit(dinner(expense).copy(type = TransactionType.INCOME, categoryId = salary))))
        assertEquals("BR-GRP-006 owed", reason(transactions.delete(expense)))
        ok(transactions.edit(dinner(expense, 7_500_000)))
        // The whole of it is Marta's now: the user spent nothing.
        assertEquals(emptyList(), spent())
        assertEquals(0L, shared.of(expense)!!.ownMinor)
    }

    @Test
    fun `AC-GRP-008-02 the user stops expecting a part while nothing of it was paid`() = runBlocking {
        val expense = paid()
        done(shared.split(null, expense, SplitMode.EQUAL, withMarta, due))
        val id = db.debts().partsOf(expense).single().id
        db.debts().upsertRecord(com.yourfinanceapp.app.core.db.DebtRecordEntity("r-1", id, "repay", wallet, 1, null, "t-x", 0))
        assertEquals("BR-GRP-006 has_records", reason(shared.giveUp(id)))
        db.debts().deleteRecord("r-1")
        ok(shared.giveUp(id))
        assertNull(shared.of(expense))
        assertEquals(listOf(15_000_000L), spent())
        assertEquals("GiveUpPart", outbox().last().type)
        assertEquals("BR-XCT-008 not_found", reason(shared.giveUp(id)))
        ok(transactions.delete(expense))
        Unit
    }

    @Test
    fun `AC-GRP-006-12 the part of an expense somebody else paid counts in its category and in the budgets, on the day of the expense`() = runBlocking {
        me()
        wallet = account("Wallet", balance = 50_000_000)
        feed.row("debt", """{"id":"d-1","kind":"borrowed","counterparty_id":"cp-ana","account_id":"$wallet","currency":"COP","principal_minor":5000000,"outstanding_minor":5000000,"due_date":"2026-04-30","status":"active",
            "origin_transaction_id":null,"created_at":"2026-03-10T10:00:00Z","shared_minor":5000000,"shared_transaction_id":null,"shared_at":"2026-03-08T20:00:00Z","shared_category_id":"$groceries"}""")
        download()
        val budgets = BudgetUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db), source)
        val budget = ok(budgets.create(BudgetInput(name = "Food", period = BudgetPeriod.MONTHLY, amountMinor = 8_000_000, currency = "COP", categoryIds = listOf(groceries))))
        val own = source.ownTransactions().single()
        assertEquals(listOf<Any?>("d-1", LocalDate.parse("2026-03-08"), 5_000_000L, groceries, true), listOf(own.id, own.date, own.amountMinor, own.categoryId, own.onCredit))
        assertEquals(5_000_000, budgets.status(budget)!!.progress.spentMinor)
        assertEquals("BR-CAT-008 type", reason(shared.classify("d-1", salary)))
        assertEquals("BR-XCT-008 not_found", reason(shared.classify("d-none", groceries)))
        ok(shared.classify("d-1", restaurant))
        assertEquals(restaurant, source.ownTransactions().single().categoryId)
        // A category with a part in it is in use.
        val categories = CategoryUseCases(db, Outbox(db.outbox()), clock, DefaultCategoryNames { it })
        val parties = ok(categories.create("Parties", "nav_spending", type = "expense"))
        ok(shared.classify("d-1", parties))
        assertEquals("BR-CAT-004", assertIs<RuleResult.Rejected>(categories.delete(parties)).violation.ruleId)
        ok(shared.classify("d-1", groceries))
        ok(categories.delete(parties))
        Unit
    }

    @Test
    fun `AC-GRP-006-16 in the detailed cash flow what others owe was lent, and the money still adds up`() = runBlocking {
        val expense = paid()
        done(shared.split(null, expense, SplitMode.AMOUNTS, listOf(ShareInput("me", 10_000_000), ShareInput("cp-marta", 5_000_000, person = true)), due))
        val march = Period(LocalDate.parse("2026-03-01"), LocalDate.parse("2026-03-31"))
        val money = source.everydayMoney(march)
        val statement = CashStatements.of(march, money.openingMinor, money.addedMinor, money.closingMinor, money.moves, 0)
        fun total(line: CashLine) = statement.lines.filter { it.line == line }.sumOf { it.amountMinor }
        assertEquals(-10_000_000, total(CashLine.EXPENSE))
        assertEquals(-5_000_000, total(CashLine.LENT))
        assertEquals(money.closingMinor, money.openingMinor + money.addedMinor + statement.lines.sumOf { it.amountMinor })
    }
}
