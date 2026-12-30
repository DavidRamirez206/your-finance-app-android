package com.yourfinanceapp.app.pockets

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.cards.domain.CardUseCases
import com.yourfinanceapp.app.cards.domain.FeeInput
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.pockets.domain.PocketUseCases
import com.yourfinanceapp.app.sharing.domain.SharingUseCases
import com.yourfinanceapp.app.sharing.data.SharingApi
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.transactions.loadAccountOptions
import com.yourfinanceapp.app.ui.transactions.payer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.card.FeeFrequency
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.lang.reflect.Proxy
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/** Pockets on the device (DEC-253): the money set aside in an account, and what does not reach it. */
class PocketsTest : SharedThingsTest() {
    private val pockets by lazy { PocketUseCases(db, Outbox(db.outbox()), clock) }
    private val goals by lazy { GoalUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db), online) }
    private val statistics by lazy { StatisticsUseCases(StatisticsSource(db, DeviceRates(db), clock)) }

    private fun why(r: RuleResult<*>) = assertIs<RuleResult.Rejected>(r, r.toString()).violation.let { it.ruleId to it.detail }
    private fun input(account: String, name: String = "Trip", id: String? = null, color: String = "#2e7d32", icon: String = "cat_finance_savings") = PocketInput(account, name, color, icon, id)
    private suspend fun state(account: String) = pockets.observe(account).first()!!
    private fun sent(index: Int = outbox().lastIndex) = outbox()[index].let { it.type to Json.parseToJsonElement(it.payload).jsonObject.mapValues { (_, v) -> v.jsonPrimitive.content } }

    /** "Nequi" with 500,000.00 and the pocket "Trip" with 200,000.00. */
    private suspend fun nequi(): Pair<String, String> {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 500_000_00)
        val trip = ok(pockets.create(input(nequi)))
        ok(pockets.put(trip, 200_000_00))
        return nequi to trip
    }

    private fun spend(account: String, minor: Long, type: TransactionType = TransactionType.EXPENSE, id: String = "t-$minor") =
        TransactionInput(id = id, type = type, amountMinor = minor, accountId = account, categoryId = if (type == TransactionType.INCOME) salary else groceries, paymentMethod = PaymentMethod.BANK_TRANSFER)

    @Test
    fun `AC-ACC-027-01 a pocket is created, renamed and deleted, and its money is available again`() = runBlocking<Unit> {
        val (nequi, trip) = nequi()
        assertEquals("CreatePocket" to mapOf("id" to trip, "accountId" to nequi, "name" to "Trip", "color" to "#2E7D32", "icon" to "cat_finance_savings", "incomePercent" to "0"), sent(outbox().lastIndex - 1))
        ok(pockets.update(input(nequi, " Beach ", trip, color = "#1565c0", icon = "goal_trip")))
        assertEquals(listOf("Beach", "#1565C0", "goal_trip", "20000000"), db.pockets().pocket(trip)!!.let { listOf(it.name, it.color, it.icon, it.amountMinor.toString()) })
        assertEquals("UpdatePocket" to mapOf("id" to trip, "name" to "Beach", "color" to "#1565C0", "icon" to "goal_trip", "incomePercent" to "0"), sent())
        // AC-ACC-027-06: what it holds goes back to the account first.
        assertEquals("BR-ACC-032" to "not_empty", why(pockets.delete(trip)))
        ok(pockets.take(trip, 200_000_00))
        ok(pockets.delete(trip))
        assertEquals("DeletePocket" to mapOf("id" to trip, "onlyEmpty" to "true"), sent())
        assertEquals(500_000_00L to 0L, state(nequi).let { it.availableMinor to it.pocketedMinor })
        assertTrue(pockets.moves(trip).first().isEmpty())
        for (r in listOf(pockets.delete(trip), pockets.update(input(nequi, id = trip)), pockets.put(trip, 1), pockets.take(trip, 1), pockets.create(input("gone")))) assertEquals("BR-XCT-008", rule(r))
        assertNull(pockets.observe("gone").first())
    }

    @Test
    fun `AC-ACC-027-02 other types, joint, disabled and full accounts take no more pockets`() = runBlocking<Unit> {
        me()
        val fund = account("Fund", AccountType.INVESTMENT); val house = account("House", AccountType.SAVINGS); val nequi = account("Nequi", AccountType.SAVINGS); val old = account("Old", AccountType.CASH)
        member("account", house, "me", "owner"); member("account", house, "u-luis")
        ok(accounts.disable(old))
        assertEquals("BR-ACC-032" to "type", why(pockets.create(input(fund))))
        assertEquals("BR-ACC-032" to "joint", why(pockets.create(input(house))))
        assertEquals("BR-ACC-026" to "disabled", why(pockets.create(input(old))))
        repeat(10) { ok(pockets.create(input(nequi, "Pocket $it"))) }
        assertEquals("BR-ACC-032" to "too_many", why(pockets.create(input(nequi, "Another"))))
        val daily = account("Daily", AccountType.GENERAL)
        ok(pockets.create(input(daily)))
        assertEquals(listOf(false, false, true, true), listOf(fund, house, nequi, daily).map { state(it).accepts })
    }

    @Test
    fun `AC-ACC-027-03 the name is not repeated in the account, and every field is checked`() = runBlocking<Unit> {
        val (nequi, trip) = nequi()
        assertEquals("BR-ACC-032" to "duplicate", why(pockets.create(input(nequi, "trip"))))
        ok(pockets.create(input(account("Cash", AccountType.CASH), "trip")))
        ok(pockets.update(input(nequi, "TRIP", trip)))
        assertEquals("BR-ACC-032" to "required", why(pockets.create(input(nequi, " "))))
        assertEquals("BR-ACC-032" to "color", why(pockets.create(input(nequi, "Rent", color = "green"))))
        assertEquals("BR-ACC-032" to "icon", why(pockets.create(input(nequi, "Rent", icon = " "))))
    }

    @Test
    fun `AC-ACC-027-05 the account keeps what its pockets need, and takes them with it`() = runBlocking<Unit> {
        val (nequi, trip) = nequi()
        val same = AccountInput(id = nequi, name = "Nequi", description = "", type = AccountType.SAVINGS, currency = "COP", color = "#2E7D32", initialBalanceMinor = 500_000_00)
        assertEquals("BR-ACC-032" to "type", why(accounts.update(same.copy(type = AccountType.INVESTMENT))))
        assertEquals("BR-ACC-032" to "currency", why(accounts.update(same.copy(currency = "USD"))))
        assertEquals("BR-ACC-032" to "in_pockets", why(accounts.update(same.copy(initialBalanceMinor = 199_999_99))))
        ok(accounts.update(same.copy(type = AccountType.CHECKING, initialBalanceMinor = 200_000_00)))
        assertEquals(0L, state(nequi).availableMinor)
        // BR-ACC-018: it is not shared until its pockets are gone.
        val api = Proxy.newProxyInstance(SharingApi::class.java.classLoader, arrayOf(SharingApi::class.java)) { _, m, _ -> error("${m.name} is not asked") } as SharingApi
        db.outbox().deleteAll()
        assertEquals(SocialAnswer.Refused("BR-ACC-018", "pockets"), SharingUseCases(db, api, { true }) {}.invite("account", nequi, listOf("u-luis")))
        ok(accounts.delete(nequi))
        assertNull(db.pockets().pocket(trip))
        assertTrue(pockets.moves(trip).first().isEmpty())
    }

    @Test
    fun `AC-ACC-028-01 AC-ACC-028-02 money goes in and out with its history, and the balance stays`() = runBlocking<Unit> {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 500_000_00)
        val trip = ok(pockets.create(input(nequi)))
        assertEquals("BR-ACC-032" to "not_available", why(pockets.put(trip, 500_000_01)))
        assertEquals("BR-TRX-001", rule(pockets.put(trip, 0)))
        ok(pockets.put(trip, 200_000_00))
        assertEquals(listOf(500_000_00L, 300_000_00L, 200_000_00L), state(nequi).let { listOf(balance(nequi), it.availableMinor, it.pocketedMinor) })
        val put = sent()
        assertEquals(listOf("MovePocketMoney", trip, "20000000"), listOf(put.first, put.second["pocketId"], put.second["deltaMinor"]))
        later()
        ok(pockets.take(trip, 50_000_00))
        assertEquals("-5000000", sent().second["deltaMinor"])
        assertEquals("BR-ACC-032" to "not_in_pocket", why(pockets.take(trip, 150_000_01)))
        assertEquals(listOf(-50_000_00L to 150_000_00L, 200_000_00L to 200_000_00L), pockets.moves(trip).first().map { it.deltaMinor to it.amountAfterMinor })
        assertEquals(150_000_00L, db.pockets().pocket(trip)!!.amountMinor)
    }

    @Test
    fun `AC-ACC-028-03 what is in a pocket is not spent until it is taken out`() = runBlocking<Unit> {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS); val cash = account("Cash")
        ok(transactions.record(spend(nequi, 500_000_00, TransactionType.INCOME, "pay")))
        val trip = ok(pockets.create(input(nequi)))
        ok(pockets.put(trip, 200_000_00))
        assertEquals("BR-ACC-032" to "in_pockets", why(transactions.record(spend(nequi, 300_000_01))))
        assertEquals("BR-ACC-004", rule(transactions.record(spend(nequi, 500_000_01))))
        assertEquals("BR-ACC-032" to "in_pockets", why(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 300_000_01, sourceAccountId = nequi, destinationAccountId = cash, paymentMethod = PaymentMethod.BANK_TRANSFER))))
        assertEquals("BR-ACC-032" to "in_pockets", why(transactions.delete("pay")))
        assertEquals("BR-ACC-032" to "in_pockets", why(transactions.edit(spend(nequi, 199_999_99, TransactionType.INCOME, "pay"))))
        ok(pockets.take(trip, 1))
        ok(transactions.record(spend(nequi, 300_000_01)))
        assertEquals(0L, state(nequi).availableMinor)
    }

    @Test
    fun `AC-ACC-028-04 the available money leaves the pockets out, the net worth does not`() = runBlocking<Unit> {
        val (nequi, _) = nequi()
        assertEquals(300_000_00L, statistics.available())
        assertEquals(500_000_00L, statistics.netWorth().netMinor)
        val option = loadAccountOptions(db).single { it.id == nequi }
        assertEquals(listOf(500_000_00L, 200_000_00L, 300_000_00L, 300_000_00L), listOf(option.balanceMinor, option.pocketedMinor, option.availableMinor, option.payableMinor))
        // BR-ACC-028: a card is not proposed to be paid with what is set aside.
        val payroll = account("Payroll", AccountType.SAVINGS, 400_000_00)
        assertEquals(payroll, loadAccountOptions(db).payer("COP", 400_000_00, usualId = nequi))
        ok(pockets.take(state(nequi).pockets.single().id, 100_000_00))
        assertEquals(nequi, loadAccountOptions(db).payer("COP", 400_000_00, usualId = nequi))
    }

    @Test
    fun `BR-ACC-031 the fee of a card is not paid with what is in a pocket`() = runBlocking<Unit> {
        me()
        val planned = PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions, online)
        val cards = CardUseCases(db, Outbox(db.outbox()), clock, planned)
        val bank = account("Bank", AccountType.SAVINGS, 20_000_00)
        val visa = ok(cards.createDebit("Visa", bank, FeeInput("Fee", 15_000_00, LocalDate.parse("2026-03-10"), FeeFrequency.MONTHLY)))
        val rent = ok(pockets.create(input(bank, "Rent")))
        ok(pockets.put(rent, 10_000_00))
        assertTrue(cards.observe().first().single { it.id == visa }.owed!!.covered.isEmpty())
        assertEquals("BR-ACC-031" to "not_enough", why(cards.payOwed(visa)))
        ok(pockets.take(rent, 5_000_00))
        assertEquals(1, ok(cards.payOwed(visa)).paid)
    }

    @Test
    fun `AC-GOL-001-06 a goal saves in a pocket and follows it`() = runBlocking<Unit> {
        val (nequi, trip) = nequi()
        fun goal(accounts: List<String> = emptyList(), pocketIds: List<String> = emptyList(), name: String = "Japan trip") =
            GoalInput(name, null, 1_000_000_00, "COP", 5, LocalDate.parse("2027-06-30"), "#2e7d32", "goal_trip", accounts, pocketIds)
        assertEquals(listOf("Trip" to "Nequi"), goals.linkablePockets(null).map { it.pocket.name to it.account.name })
        assertEquals("BR-GOL-009" to "account_linked", why(goals.create(goal(listOf(nequi), listOf(trip)))))
        assertEquals("BR-XCT-008", rule(goals.create(goal(pocketIds = listOf("gone")))))
        val japan = ok(goals.create(goal(pocketIds = listOf(trip, trip))))
        assertEquals(listOf(trip), Json.parseToJsonElement(outbox().last().payload).jsonObject.getValue("pocketIds").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(200_000_00L, goals.progress(japan)!!.savedMinor)
        assertEquals(false, goals.manualSavedEditable(japan))
        ok(pockets.put(trip, 100_000_00))
        assertEquals(300_000_00L, goals.progress(japan)!!.savedMinor)
        // Neither the pocket nor its whole account saves for another one.
        assertTrue(goals.linkablePockets(null).isEmpty())
        assertEquals(1, goals.linkablePockets(japan).size)
        assertEquals("BR-GOL-009" to "linked", why(goals.create(goal(pocketIds = listOf(trip), name = "Car"))))
        assertEquals("BR-GOL-009" to "pocket_linked", why(goals.create(goal(listOf(nequi), name = "Car"))))
        assertEquals("BR-ACC-032" to "goal", why(pockets.delete(trip)))
        assertEquals("BR-ACC-009", rule(accounts.delete(nequi)))
        // It can save in the whole account instead, and then the pocket is free to go.
        ok(goals.update(japan, goal(listOf(nequi))))
        assertEquals(500_000_00L, goals.progress(japan)!!.savedMinor)
        ok(goals.delete(japan))
        ok(pockets.take(trip, held(trip)))
        ok(pockets.delete(trip))
    }

    private suspend fun held(pocket: String) = db.pockets().pocket(pocket)!!.amountMinor
    private suspend fun saver(account: String, percent: String, name: String = "Trip") = ok(pockets.create(input(account, name).copy(incomePercent = java.math.BigDecimal(percent))))
    private fun income(account: String, minor: Long, id: String = "t-in") = spend(account, minor, TransactionType.INCOME, id)

    @Test
    fun `AC-ACC-031-01 a new income leaves its part in the pockets, also offline`() = runBlocking<Unit> {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 0)
        val trip = saver(nequi, "10"); val rent = saver(nequi, "33.33", "Rent"); val still = ok(pockets.create(input(nequi, "Still")))
        ok(transactions.record(income(nequi, 1_000_000_00)))
        assertEquals(listOf(100_000_00L, 333_300_00L, 0L), listOf(held(trip), held(rent), held(still)))
        assertEquals(1_000_000_00L to 566_700_00L, state(nequi).let { it.account.balanceMinor to it.availableMinor })
        val move = pockets.moves(trip).first().single()
        assertEquals(listOf("t-in", "10.00", com.yourfinanceapp.rules.account.Pockets.moveId("t-in", trip, 0)), listOf(move.transactionId, move.incomePercent, move.id))
        // The form says so before recording.
        assertEquals(listOf("Rent", "Trip"), loadAccountOptions(db).single { it.id == nequi }.incomeShares.map { it.first })
        assertEquals("BR-ACC-032" to "in_pockets", why(transactions.record(spend(nequi, 600_000_00))))
        ok(transactions.record(spend(nequi, 500_000_00)))
        assertEquals(100_000_00L, held(trip))
    }

    @Test
    fun `AC-ACC-031-02 the percentage is valid and the pockets of an account take 100 at most`() = runBlocking<Unit> {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 0)
        val trip = saver(nequi, "60")
        assertEquals("60.00", sent().second["incomePercent"])
        assertEquals("BR-ACC-035" to "total", why(pockets.create(input(nequi, "Rent").copy(incomePercent = java.math.BigDecimal("40.01")))))
        assertEquals("BR-ACC-035" to "percent", why(pockets.create(input(nequi, "Rent").copy(incomePercent = java.math.BigDecimal("101")))))
        ok(pockets.update(input(nequi, id = trip)))
        assertEquals("0" to null, sent().second["incomePercent"] to db.pockets().pocket(trip)!!.incomePercent)
        ok(transactions.record(income(nequi, 1_000)))
        assertEquals(0L, held(trip))
    }

    @Test
    fun `AC-ACC-031-03 correcting or deleting the income corrects what it left in the pocket`() = runBlocking<Unit> {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 0); val cash = account("Cash", AccountType.CASH, 0)
        ok(transactions.record(income(nequi, 100_000, "t-old")))
        val trip = saver(nequi, "10")
        ok(transactions.edit(income(nequi, 200_000, "t-old")))
        assertEquals(0L, held(trip))
        ok(transactions.record(income(nequi, 100_000)))
        ok(pockets.update(input(nequi, id = trip).copy(incomePercent = java.math.BigDecimal("50"))))
        ok(transactions.edit(income(nequi, 300_000)))
        assertEquals(30_000L, held(trip))
        ok(transactions.edit(income(cash, 300_000)))
        assertEquals(0L, held(trip))
        ok(transactions.edit(income(nequi, 50_000)))
        assertEquals(5_000L, held(trip))
        ok(transactions.edit(spend(nequi, 50_000, id = "t-in")))
        assertEquals(0L, held(trip))
        ok(transactions.edit(income(nequi, 50_000)))
        ok(pockets.take(trip, 2_000))
        ok(transactions.delete("t-in"))
        assertEquals(0L to 200_000L, held(trip) to state(nequi).availableMinor)
    }

    private fun pocketRow(name: String = "Trip", amount: Long = 100) = feed.row("pocket", """{"id":"p-1","user_id":"me","account_id":"a-1","name":"$name","color":"#2E7D32","icon":"goal_trip","amount_minor":$amount}""")

    @Test
    fun `AC-ACC-027-01 what another device did with a pocket arrives, and a change waiting here is kept`() = runBlocking<Unit> {
        me()
        feed.row("account", """{"id":"a-1","user_id":"me","name":"Nequi","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":500,"balance_minor":500}""")
        pocketRow()
        feed.row("pocket_move", """{"id":"m-1","pocket_id":"p-1","delta_minor":100,"amount_after_minor":100,"recorded_at":"2026-03-10T14:00:00Z"}""")
        feed.row("goal", """{"id":"g-1","user_id":"me","name":"Japan","description":null,"target_minor":1000,"currency":"COP","manual_saved_minor":0,"desired_date":"2027-01-01","color":"#2E7D32","icon":"goal_trip","account_ids":[],"pocket_ids":["p-1"]}""")
        download()
        assertEquals(listOf("Trip" to 100L), state("a-1").pockets.map { it.name to it.amountMinor })
        assertEquals(listOf(100L), pockets.moves("p-1").first().map { it.deltaMinor })
        assertEquals(100L, goals.progress("g-1")!!.savedMinor)
        // Money put in here and not uploaded yet is not undone by what arrives, whose history does come.
        ok(pockets.put("p-1", 50))
        pocketRow("Beach", 120)
        feed.row("pocket_move", """{"id":"m-2","pocket_id":"p-1","delta_minor":20,"amount_after_minor":120,"recorded_at":"2026-03-10T14:30:00Z"}""")
        download()
        assertEquals("Trip" to 150L, db.pockets().pocket("p-1")!!.let { it.name to it.amountMinor })
        assertNotNull(db.pockets().move("m-2"))
        db.outbox().deleteAll()
        feed.gone("goal", "g-1"); feed.gone("pocket", "p-1")
        download()
        assertTrue(state("a-1").pockets.isEmpty() && pockets.moves("p-1").first().isEmpty() && db.pockets().ofGoal("g-1").isEmpty())
        // The account goes with its pockets.
        pocketRow(); feed.gone("account", "a-1")
        download()
        assertTrue(db.pockets().all().isEmpty())
    }

    @Test
    fun `BR-XCT-005 a pocket the server refuses can be given up, and the device goes back to what the server has`() = runBlocking<Unit> {
        me()
        feed.row("account", """{"id":"a-1","user_id":"me","name":"Nequi","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":500,"balance_minor":500}""")
        feed.row("category", """{"id":"$groceries","type":"expense","name":"Groceries","icon":"cat_food_snacks","visible":true}""")
        pocketRow()
        download()
        ok(pockets.put("p-1", 50))
        api.willAnswer(CommandResult.Rejected("BR-ACC-032", "error.br_acc_032.not_available"))
        uploader.upload()
        assertTrue(uploader.discard(outbox().single().position))
        download()
        assertEquals(100L, db.pockets().pocket("p-1")!!.amountMinor)
        assertTrue(pockets.moves("p-1").first().isEmpty())
        // A new one that is refused goes at once.
        val rent = ok(pockets.create(input("a-1", "Rent")))
        api.willAnswer(CommandResult.Rejected("BR-ACC-032", "error.br_acc_032.too_many"))
        uploader.upload()
        assertTrue(uploader.discard(outbox().single().position))
        assertNull(db.pockets().pocket(rent))
        // What was paid after taking money out depends on it: it is not given up without saying so (DEC-286).
        ok(pockets.take("p-1", 100)); later()
        ok(transactions.record(spend("a-1", 450)))
        api.willAnswer(CommandResult.Rejected("BR-ACC-032", "error.br_acc_032.not_in_pocket"))
        uploader.upload()
        assertEquals(false, uploader.discard(outbox().first().position))
    }

    @Test
    fun `AC-ACC-031-03 BR-XCT-005 an income the server refused and is corrected leaves its part once, or none`() = runBlocking<Unit> {
        me()
        val nequi = account("Nequi", AccountType.SAVINGS, 0)
        val trip = saver(nequi, "10")
        uploader.upload(); later()
        suspend fun refused(id: String) {
            ok(transactions.record(income(nequi, 100_000, id)))
            api.willAnswer(CommandResult.Rejected("BR-TRX-007", "error.br_trx_007"))
            uploader.upload()
        }
        refused("t-1")
        ok(transactions.edit(income(nequi, 300_000, "t-1")))
        // The server sees it once, already corrected: so does the history of the pocket.
        val move = pockets.moves(trip).first().single()
        assertEquals(listOf(30_000L, 30_000L, com.yourfinanceapp.rules.account.Pockets.moveId("t-1", trip, 0)), listOf(move.deltaMinor, move.amountAfterMinor, move.id))
        assertEquals(30_000L, held(trip))
        uploader.retry(outbox().single().position); uploader.upload(); later()
        refused("t-2")
        ok(transactions.edit(spend(nequi, 50_000, id = "t-2")))
        assertEquals(30_000L, held(trip))
        assertEquals(listOf("t-1"), pockets.moves(trip).first().map { it.transactionId })
    }
}
