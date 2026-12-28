package com.yourfinanceapp.app.accounts

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.sync.OnlineState
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.asResult
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.sharing.domain.SharingUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.PlanSplit
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** BR-ACC-020, BR-XCT-009: the use cases the screens call send the changes of a joint account by themselves. */
class JointRoutingTest : SharedThingsTest() {
    private val routed by lazy { TransactionUseCases(db, Outbox(db.outbox()), clock, DefaultCategoryNames { null }, online) }

    private fun detail(result: RuleResult<*>): String = assertIs<RuleResult.Rejected>(result, result.toString()).violation.let { "${it.ruleId} ${it.detail}" }

    /** My joint account "House", with Luis when [shared], and nothing waiting to be uploaded. */
    private fun house(balance: Long = 50_000_000, shared: Boolean = true): String {
        me()
        val house = account("House", balance = balance)
        if (shared) {
            member("account", house, "me", "owner")
            member("account", house, "u-luis")
        }
        runBlocking { db.outbox().deleteAll() }
        return house
    }

    private fun expense(account: String, amount: Long = 1_000_000, id: String = "t-1") =
        TransactionInput(id = id, type = TransactionType.EXPENSE, amountMinor = amount, accountId = account, categoryId = groceries, paymentMethod = PaymentMethod.CASH)

    @Test
    fun `BR-ACC-020 an expense of a joint account goes to the server and nothing is written here`(): Unit = runBlocking {
        val house = house()
        assertEquals("t-1", ok(routed.record(expense(house))))
        assertEquals(listOf(OnlineCommands.jointAccount(house) to "RecordTransaction"), api.sent.map { it.first to it.second.type })
        assertNull(db.ledger().transaction("t-1"))
        assertEquals(50_000_000, balance(house))
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `BR-ACC-020 an account of the user alone is still written here and queued`(): Unit = runBlocking {
        val wallet = house(shared = false)
        ok(routed.record(expense(wallet)))
        assertEquals(49_000_000, balance(wallet))
        assertTrue(api.sent.isEmpty())
        assertEquals(listOf("RecordTransaction"), outbox().map { it.type })
    }

    @Test
    fun `BR-XCT-009 offline the change of a joint account is refused at once`(): Unit = runBlocking {
        val house = house()
        isOnline = false
        assertEquals("BR-XCT-009 offline", detail(routed.record(expense(house))))
        assertTrue(api.sent.isEmpty() && outbox().isEmpty())
    }

    @Test
    fun `BR-XCT-010 checking a change of a joint account sends nothing`(): Unit = runBlocking {
        val house = house()
        ok(db.dryRun { routed.record(expense(house)) })
        // The rules are the same in the check: more than the account holds is refused.
        assertEquals("BR-ACC-004", rule(db.dryRun { routed.record(expense(house, amount = 60_000_000)) }))
        assertTrue(api.sent.isEmpty() && outbox().isEmpty())
        assertNull(db.ledger().transaction("t-1"))
        assertEquals(50_000_000, balance(house))
    }

    @Test
    fun `AC-ACC-017-07 BR-ACC-019 an income straight in a joint account goes to the server at once`(): Unit = runBlocking {
        val house = house()
        val income = TransactionInput(type = TransactionType.INCOME, amountMinor = 100, accountId = house, categoryId = salary, paymentMethod = PaymentMethod.CASH)
        ok(routed.record(income))
        assertEquals(listOf(OnlineCommands.jointAccount(house) to "RecordTransaction"), api.sent.map { it.first to it.second.type })
        assertTrue(outbox().isEmpty())
        // Without a connection it is refused at once, as everything else in it.
        isOnline = false
        assertEquals("BR-XCT-009 offline", detail(routed.record(income)))
    }

    @Test
    fun `BR-ACC-020 editing, classifying and deleting a movement of a joint account go to the server`(): Unit = runBlocking {
        val house = house(shared = false)
        ok(routed.record(expense(house)))
        db.outbox().deleteAll()
        member("account", house, "me", "owner")
        member("account", house, "u-luis")
        ok(routed.reclassify("t-1", "Milk", restaurant, emptyList()))
        ok(routed.edit(expense(house, amount = 2_000_000)))
        ok(routed.delete("t-1"))
        assertEquals(listOf("ReclassifyTransaction", "EditTransaction", "DeleteTransaction"), api.types())
        assertTrue(api.sent.all { it.first == OnlineCommands.jointAccount(house) })
        assertEquals(49_000_000, balance(house))
    }

    @Test
    fun `DEC-140 a change without an answer is told, and goes again with the same id or is given up`(): Unit = runBlocking {
        val house = house()
        api.willAnswer(*Array(12) { CommandResult.TechnicalFailure("down") })
        assertEquals("BR-XCT-009 not_saved", detail(routed.record(expense(house))))
        assertEquals(OnlineState.NotSaved, online.state.value)
        online.giveUp()
        assertEquals(OnlineState.Idle, online.state.value)
        assertEquals(1, api.sent.map { it.second.commandId }.toSet().size)
    }

    @Test
    fun `BR-XCT-009 every answer of the server is told like any other result`() {
        assertEquals(RuleResult.ok("x"), SocialAnswer.Done("x").asResult())
        assertEquals("BR-ACC-004 balance", detail(SocialAnswer.Refused("BR-ACC-004", "balance").asResult()))
        assertEquals("BR-XCT-009 offline", detail((SocialAnswer.Offline as SocialAnswer<String>).asResult()))
        assertEquals("BR-XCT-009 not_saved", detail((SocialAnswer.NoConnection as SocialAnswer<String>).asResult()))
    }

    @Test
    fun `AC-PLN-009-01 a shared fixed expense made in the planned payments form is sent online`(): Unit = runBlocking {
        val house = house()
        val plans = PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, routed, online = online)
        val input = PlannedPaymentInput(id = "p-rent", type = TransactionType.EXPENSE, name = "Rent", categoryId = groceries, accountId = house, amountMinor = 10_000_000, currency = "COP",
            paymentMethod = PaymentMethod.BANK_TRANSFER, paymentDate = LocalDate.parse("2026-04-01"), split = PlanSplit.EQUAL)
        ok(plans.create(input))
        assertEquals(listOf("CreatePlannedPayment"), api.types())
        assertNull(db.plans().payment("p-rent"))
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `AC-SHR-001-01 the first invitation to an account of the user alone, once it is uploaded`(): Unit = runBlocking {
        me()
        val house = account("House")
        val calls = mutableListOf<String>()
        val sharing = SharingUseCases(db, object : com.yourfinanceapp.app.sharing.data.SharingApi {
            override suspend fun invite(kind: String, thingId: String, userIds: List<String>): SocialAnswer<List<String>> { calls += "$kind $userIds"; return SocialAnswer.Done(listOf("i-1")) }
            override suspend fun answer(invitationId: String, accept: Boolean) = SocialAnswer.Done(Unit)
            override suspend fun cancel(invitationId: String) = SocialAnswer.Done(Unit)
            override suspend fun leave(kind: String, thingId: String) = SocialAnswer.Done(Unit)
            override suspend fun remove(kind: String, thingId: String, userId: String) = SocialAnswer.Done(Unit)
        }, { true }) { }
        db.social().upsertFriend(FriendEntity("f-1", "u-luis", "luis.x", "Luis", "G", "avatar_fox", null, 0))
        // The server does not know the account yet.
        assertEquals("BR-XCT-005", (sharing.invite("account", house, listOf("u-luis")) as SocialAnswer.Refused).ruleId)
        db.outbox().deleteAll()
        assertIs<SocialAnswer.Done<*>>(sharing.invite("account", house, listOf("u-luis")))
        assertEquals(listOf("account [u-luis]"), calls)
        // Someone else's account is not the user's to share.
        assertIs<SocialAnswer.Refused>(sharing.invite("account", "a-other", listOf("u-luis")))
    }

    @Test
    fun `BR-ACC-020 closing a joint account goes to the server, and never waits in the queue`(): Unit = runBlocking {
        val house = house(balance = 0)
        assertEquals("BR-ACC-020", rule(accounts.disable(house)))
        assertEquals("BR-ACC-020", rule(accounts.delete(house)))
        val closing = AccountUseCases(db, Outbox(db.outbox()), clock, online = online)
        ok(closing.disable(house))
        ok(closing.delete(house))
        assertEquals(listOf("DisableAccount", "DeleteAccount"), api.sent.map { it.second.type })
        assertTrue(outbox().isEmpty())
        assertEquals(false, db.ledger().account(house)!!.disabled)
        isOnline = false
        assertEquals("BR-XCT-009 offline", detail(closing.disable(house)))
    }

    @Test
    fun `AC-ACC-021-01 a member does not edit, close or open again the account of another`(): Unit = runBlocking {
        val house = house(balance = 0)
        db.ledger().updateAccount(db.ledger().account(house)!!.copy(ownerId = "u-luis"))
        assertEquals("BR-SHR-001", rule(accounts.update(AccountInput(id = house, name = "Mine", description = "", type = AccountType.CASH, currency = "COP", color = "#000000"))))
        assertEquals("BR-SHR-001", rule(accounts.delete(house)))
        assertEquals("BR-SHR-001", rule(accounts.disable(house)))
        assertEquals("BR-SHR-001", rule(accounts.enable(house)))
        assertTrue(outbox().isEmpty())
    }
}
