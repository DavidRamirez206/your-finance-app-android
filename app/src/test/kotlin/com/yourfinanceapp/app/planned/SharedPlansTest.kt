package com.yourfinanceapp.app.planned

import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.planned.domain.SharedPlanUseCases
import com.yourfinanceapp.app.planned.domain.ShareStatus
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.PlanShare
import com.yourfinanceapp.rules.planned.PlanSplit
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Shared fixed expenses on the device (FR-PLN-009 to FR-PLN-011): what touches the joint account goes online. */
class SharedPlansTest : SharedThingsTest() {
    private val planned by lazy { PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions) }
    private val plans by lazy { SharedPlanUseCases(db, online, planned) }

    private fun refused(answer: SocialAnswer<*>): String = assertIs<SocialAnswer.Refused>(answer, answer.toString()).let { "${it.ruleId} ${it.reason}" }

    private fun <T> done(answer: SocialAnswer<T>): T = assertIs<SocialAnswer.Done<T>>(answer, answer.toString()).value

    private fun detail(result: com.yourfinanceapp.rules.RuleResult<*>): String =
        assertIs<com.yourfinanceapp.rules.RuleResult.Rejected>(result, result.toString()).violation.let { "${it.ruleId} ${it.detail}" }

    private fun input(account: String, split: PlanSplit? = PlanSplit.EQUAL, perPerson: Map<String, Long>? = null, id: String = "p-rent", amount: Long = 150_000_000, currency: String = "COP", type: TransactionType = TransactionType.EXPENSE) =
        PlannedPaymentInput(
            id = id, type = type, name = "Rent", categoryId = if (type == TransactionType.EXPENSE) groceries else salary, accountId = account, amountMinor = amount, currency = currency,
            paymentMethod = PaymentMethod.BANK_TRANSFER, paymentDate = LocalDate.parse("2026-04-01"), recurrence = RecurrenceSpec("month", end = "never"),
            split = split, perPerson = perPerson,
        )

    /** The user's own account "House", shared with Luis (joined first) and Marta. */
    private fun myHouse(): String {
        me()
        val house = account("House")
        member("account", house, "me", role = "owner", joinedAt = 30)
        member("account", house, "u-luis", joinedAt = 10)
        member("account", house, "u-marta", joinedAt = 20)
        return house
    }

    /** Ana's shared fixed expense on her joint account "House", as the download brings it to a member. */
    private fun anasPlan(split: String = "equal", perPerson: String = "null", amount: Long = 150_000_000) {
        me()
        feed.row(
            "account",
            """{"id":"a-house","user_id":"u-ana","name":"House","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":0,
               "excluded_from_statistics":false,"min_alert_enabled":false,"max_alert_enabled":false,"last_sequence":0,"access":"joint"}""",
        )
        feed.row("planned_payment", """{"id":"p-rent","user_id":"u-ana","type":"expense","name":"Rent","category_id":null,"account_id":"a-house","amount_minor":$amount,"currency":"COP ",
            "payment_method":"bank_transfer","frequency":"recurring","payment_date":"2026-04-01","reminder":"same_day","rec_unit":"month","rec_every":1,"rec_end":"never",
            "split":"$split","per_person":$perPerson,"tag_ids":[],"access":"joint"}""")
        feed.row("occurrence", """{"id":"o-apr","user_id":"u-ana","planned_payment_id":"p-rent","due_date":"2026-04-01","state":"pending"}""")
        feed.row("occurrence", """{"id":"o-mar","user_id":"u-ana","planned_payment_id":"p-rent","due_date":"2026-03-01","state":"skipped"}""")
        member("account", "a-house", "u-ana", role = "owner", joinedAt = 30)
        member("account", "a-house", "me", joinedAt = 10)
        member("account", "a-house", "u-marta", joinedAt = 20)
        download()
    }

    @Test
    fun `AC-PLN-009-01 the owner creates it online, and each member has an equal part`() = runBlocking {
        val house = myHouse()
        db.outbox().deleteAll()
        assertEquals("p-rent", done(plans.create(input(house))))
        assertEquals("CreatePlannedPayment", api.types().single())
        assertEquals(OnlineCommands.jointAccount(house), api.sent.single().first)
        val sent = api.payload()
        assertEquals(listOf("equal", "same_day"), listOf("split", "reminder").map { sent.getValue(it).jsonPrimitive.content })
        assertTrue(outbox().isEmpty())
        // Stored when the download brings it.
        assertNull(db.plans().payment("p-rent"))
        // Outside the online path it is refused.
        assertEquals("BR-ACC-020", rule(planned.create(input(house))))
        // A personal planned payment stays as it was.
        assertEquals("p-own", ok(planned.create(input(house, split = null, id = "p-own"))))
        isOnline = false
        assertEquals(SocialAnswer.Offline, plans.create(input(house)))
    }

    @Test
    fun `AC-PLN-009-02 amounts per person add up to the expense`() = runBlocking {
        val house = myHouse()
        assertEquals("BR-PLN-015 sum", refused(plans.create(input(house, PlanSplit.PER_PERSON, mapOf("me" to 70_000_000, "u-luis" to 50_000_000, "u-marta" to 20_000_000)))))
        assertEquals("BR-PLN-015 not_member", refused(plans.create(input(house, PlanSplit.PER_PERSON, mapOf("u-pedro" to 150_000_000)))))
        done(plans.create(input(house, PlanSplit.PER_PERSON, mapOf("me" to 80_000_000, "u-luis" to 50_000_000, "u-marta" to 20_000_000))))
        assertEquals(50_000_000, api.payload().getValue("perPerson").jsonObject.getValue("u-luis").jsonPrimitive.content.toLong())
        // Only an expense of the owner's joint account, in its currency.
        assertEquals("BR-PLN-015 expense", refused(plans.create(input(house, type = TransactionType.INCOME))))
        assertEquals("BR-PLN-015 currency", refused(plans.create(input(house, currency = "USD"))))
        val alone = account("Wallet")
        assertEquals("BR-PLN-015 not_joint", refused(plans.create(input(alone))))
        assertEquals("BR-PLN-015 sum", refused(plans.create(input(house, PlanSplit.PER_PERSON, null))))
        assertEquals("BR-XCT-008 the account no longer exists", refused(plans.create(input("a-none"))))
    }

    @Test
    fun `AC-PLN-009-08 a member is not offered changing it`() = runBlocking {
        anasPlan()
        assertFalse(plans.canChange("p-rent"))
        assertFalse(plans.canChange("p-none"))
        assertEquals("BR-PLN-017 owner_only", refused(plans.update(input("a-house"))))
        assertEquals("BR-PLN-017 owner_only", refused(plans.delete("p-rent")))
        assertEquals("BR-XCT-008 not_found", refused(plans.delete("p-none")))
        assertEquals("BR-PLN-017", rule(planned.skip("o-apr")))
        // Not offered to create on someone else's account either.
        assertEquals("BR-PLN-017 owner_only", refused(plans.create(input("a-house", id = "p-mine"))))
        // Nobody shares the account any more: the owner is left alone with it.
        listOf("u-ana", "me", "u-marta").forEach { db.sharing().deleteMember("m-account-a-house-$it") }
        assertEquals(listOf(PlanShare("u-ana", 150_000_000)), plans.shares("p-rent"))
        // A plan of someone else is never extended on this device.
        assertEquals(0, planned.completeHorizon())
        assertTrue(api.sent.isEmpty())
    }

    @Test
    fun `AC-PLN-009-04 the owner changes and deletes it online, and it stays shared`() = runBlocking {
        val house = myHouse()
        feed.row("planned_payment", """{"id":"p-rent","user_id":"me","type":"expense","name":"Rent","category_id":"$groceries","account_id":"$house","amount_minor":150000000,"currency":"COP",
            "payment_method":"bank_transfer","frequency":"recurring","payment_date":"2026-04-01","reminder":"same_day","rec_unit":"month","rec_every":1,"rec_end":"never",
            "split":"equal","per_person":null,"tag_ids":[]}""")
        download()
        assertTrue(plans.canChange("p-rent"))
        done(plans.update(input(house, amount = 180_000_000)))
        assertEquals("UpdatePlannedPayment", api.types().last())
        assertEquals("BR-PLN-017 shared", refused(plans.update(input(house, split = null))))
        assertEquals("BR-PLN-017 account", refused(plans.update(input(account("Other")))))
        // The owner skips a date of it.
        feed.row("occurrence", """{"id":"o-apr","user_id":"me","planned_payment_id":"p-rent","due_date":"2026-04-01","state":"pending"}""")
        download()
        assertEquals("BR-ACC-020", rule(planned.skip("o-apr")))
        assertEquals("pending", db.plans().occurrence("o-apr")!!.state)
        done(plans.delete("p-rent"))
        assertEquals("DeletePlannedPayment", api.types().last())
        assertEquals("BR-ACC-020", rule(planned.delete("p-rent")))
        // A personal planned payment does not become a shared one.
        ok(planned.create(input(house, split = null, id = "p-own")))
        assertEquals("BR-PLN-017 shared", refused(plans.update(input(house, id = "p-own"))))
    }

    @Test
    fun `AC-PLN-010-03 the member chooses the source account, and can change it`() = runBlocking {
        anasPlan()
        val bank = account("Bank", balance = 100_000_000)
        val savings = account("Savings")
        done(plans.acceptShare("p-rent", bank))
        done(plans.acceptShare("p-rent", savings))
        assertEquals(savings, db.sharedPlans().settings("p-rent")!!.sourceAccountId)
        assertEquals(2, api.types().count { it == "AcceptPlanShare" })
        assertEquals(OnlineCommands.jointAccount("a-house"), api.sent.last().first)
        assertTrue(outbox().none { it.type == "AcceptPlanShare" })
        assertEquals("BR-PLN-015 source", refused(plans.acceptShare("p-rent", "a-house")))
        assertEquals("BR-XCT-008 not_found", refused(plans.acceptShare("p-rent", "a-none")))
        assertEquals("BR-XCT-008 not_found", refused(plans.acceptShare("p-none", bank)))
        // The download confirms it.
        feed.row("plan_member", """{"id":"pm-1","plan_id":"p-rent","user_id":"me","source_account_id":"$bank","category_id":null}""")
        download()
        assertEquals(bank, db.sharedPlans().settings("p-rent")!!.sourceAccountId)
        feed.gone("plan_member", "pm-1")
        download()
        assertNull(db.sharedPlans().settings("p-rent"))
    }

    @Test
    fun `AC-PLN-010-04 the member confirms their share online and once`() = runBlocking {
        anasPlan()
        assertEquals(listOf(PlanShare("u-ana", 50_000_000), PlanShare("me", 50_000_000), PlanShare("u-marta", 50_000_000)), plans.shares("p-rent"))
        assertEquals("BR-PLN-015 not_accepted", refused(plans.confirmShare("o-apr")))
        done(plans.acceptShare("p-rent", account("Bank", balance = 100_000_000)))
        api.sent.clear()
        done(plans.confirmShare("o-apr"))
        assertEquals("ConfirmPlanShare", api.types().single())
        assertEquals(OnlineCommands.jointAccount("a-house"), api.sent.single().first)
        assertEquals(JsonNull, api.payload().getValue("sourceAmountMinor"))
        assertTrue(outbox().isEmpty())
        assertEquals("BR-PLN-015 skipped", refused(plans.confirmShare("o-mar")))
        assertEquals("BR-XCT-008 not_found", refused(plans.confirmShare("o-none")))
        // The download brings who paid; a share is confirmed once.
        feed.row("share_payment", """{"id":"t-1","occurrence_id":"o-apr","user_id":"me","amount_minor":50000000,"transaction_id":"t-1"}""")
        download()
        assertEquals("BR-PLN-015 confirmed", refused(plans.confirmShare("o-apr")))
        // The answer is lost: it is sent again with the same command, and nothing is queued.
        api.willAnswer(CommandResult.TechnicalFailure("signed_out"))
        assertEquals(SocialAnswer.NoConnection, plans.pay("o-apr", restaurant))
        isOnline = false
        assertEquals(SocialAnswer.Offline, plans.pay("o-apr", restaurant))
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `AC-PLN-011-01 who paid and who is pending`() = runBlocking {
        anasPlan()
        feed.row("share_payment", """{"id":"t-ana","occurrence_id":"o-apr","user_id":"u-ana","amount_minor":50000000,"transaction_id":"t-ana"}""")
        feed.row("share_payment", """{"id":"t-me","occurrence_id":"o-apr","user_id":"me","amount_minor":50000000,"transaction_id":"t-me"}""")
        // Someone who left keeps what they paid.
        feed.row("share_payment", """{"id":"t-old","occurrence_id":"o-apr","user_id":"u-old","amount_minor":1000,"transaction_id":"t-old"}""")
        download()
        assertEquals(
            listOf(
                ShareStatus("u-ana", "u-ana G", 50_000_000, paid = true), ShareStatus("me", "me G", 50_000_000, paid = true),
                ShareStatus("u-marta", "u-marta G", 50_000_000, paid = false), ShareStatus("u-old", null, 1_000, paid = true),
            ),
            plans.whoPaid("o-apr"),
        )
        assertEquals(emptyList(), plans.whoPaid("o-none"))
        // A share that is no longer paid, an occurrence and a plan that go.
        feed.gone("share_payment", "t-old")
        download()
        assertEquals(3, plans.whoPaid("o-apr").size)
        feed.gone("occurrence", "o-apr")
        download()
        assertTrue(db.sharedPlans().paid("o-apr").isEmpty())
        feed.gone("planned_payment", "p-rent")
        download()
        assertTrue(plans.shares("p-rent").isEmpty())
    }

    @Test
    fun `AC-PLN-009-05 amounts per person of someone who left pass to the owner`() = runBlocking {
        anasPlan(split = "per_person", perPerson = """{"u-ana":80000000,"me":50000000,"u-gone":20000000}""")
        assertEquals(listOf(PlanShare("u-ana", 100_000_000), PlanShare("me", 50_000_000)), plans.shares("p-rent"))
    }

    @Test
    fun `AC-PLN-009-09 another member pays with a category of their own, remembered`() = runBlocking {
        anasPlan()
        assertNull(plans.proposedCategory("p-rent"))
        assertNull(plans.proposedCategory("p-none"))
        assertEquals("BR-PLN-016 category", refused(plans.pay("o-apr")))
        done(plans.pay("o-apr", restaurant))
        assertEquals("PaySharedOccurrence", api.types().single())
        assertEquals(restaurant, api.payload().getValue("categoryId").jsonPrimitive.content)
        // The download brings the remembered category, proposed again in May.
        feed.row("plan_member", """{"id":"pm-1","plan_id":"p-rent","user_id":"me","source_account_id":null,"category_id":"$restaurant"}""")
        download()
        assertEquals(restaurant, plans.proposedCategory("p-rent"))
        done(plans.pay("o-apr"))
        assertEquals(JsonNull, api.payload().getValue("categoryId"))
        // AC-PLN-009-10: paid once, for everyone.
        feed.row("occurrence", """{"id":"o-apr","user_id":"u-ana","planned_payment_id":"p-rent","due_date":"2026-04-01","state":"confirmed","transaction_id":"t-x"}""")
        download()
        assertEquals("BR-PLN-016 paid", refused(plans.pay("o-apr")))
        assertEquals("BR-XCT-008 not_found", refused(plans.pay("o-none")))
        // The personal confirmation does not pay a shared one.
        assertEquals("BR-PLN-016", rule(planned.confirm("o-apr")))
    }

    @Test
    fun `AC-PLN-009-07 the owner pays with the plan's category`() = runBlocking {
        val house = myHouse()
        feed.row("planned_payment", """{"id":"p-rent","user_id":"me","type":"expense","name":"Rent","category_id":"$groceries","account_id":"$house","amount_minor":150000000,"currency":"COP",
            "payment_method":"bank_transfer","frequency":"one_time","payment_date":"2026-04-01","reminder":"same_day","split":"equal","per_person":null,"tag_ids":[]}""")
        feed.row("occurrence", """{"id":"o-apr","user_id":"me","planned_payment_id":"p-rent","due_date":"2026-04-01","state":"pending"}""")
        download()
        assertEquals(groceries, plans.proposedCategory("p-rent"))
        done(plans.pay("o-apr"))
        assertEquals(OnlineCommands.jointAccount(house), api.sent.last().first)
        assertEquals("PaySharedOccurrence", api.types().last())
        // An account nobody shares any more leaves the owner alone with the whole amount.
        db.sharing().deleteMember("m-account-$house-u-luis")
        db.sharing().deleteMember("m-account-$house-u-marta")
        db.sharing().deleteMember("m-account-$house-me")
        assertEquals(listOf(PlanShare("me", 150_000_000)), plans.shares("p-rent"))
    }

    @Test
    fun `AC-PLN-010-05 without a connection accepting a share saves and queues nothing`() = runBlocking {
        anasPlan()
        val bank = account("Bank")
        isOnline = false
        assertEquals(SocialAnswer.Offline, plans.acceptShare("p-rent", bank))
        assertNull(db.sharedPlans().settings("p-rent"))
        assertTrue(outbox().none { it.type == "AcceptPlanShare" })
        assertTrue(api.types().none { it == "AcceptPlanShare" })
        // Back online, it is accepted; changing it offline leaves the choice as it was.
        isOnline = true
        done(plans.acceptShare("p-rent", bank))
        isOnline = false
        assertEquals(SocialAnswer.Offline, plans.acceptShare("p-rent", account("Savings")))
        assertEquals(bank, db.sharedPlans().settings("p-rent")!!.sourceAccountId)
    }

    @Test
    fun `AC-PLN-009-13 the expense passed to me without a category asks me for one`() = runBlocking {
        anasPlan()
        assertFalse(plans.canChange("p-rent"))
        assertFalse(plans.needsCategory("p-rent"))
        // AC-PLN-009-12: Ana left; "Rent" is now mine, without a category.
        feed.row("planned_payment", """{"id":"p-rent","user_id":"me","type":"expense","name":"Rent","category_id":null,"account_id":"a-house","amount_minor":150000000,"currency":"COP",
            "payment_method":"bank_transfer","frequency":"one_time","payment_date":"2026-04-01","reminder":"same_day","split":"equal","per_person":null,"tag_ids":[]}""")
        download()
        assertTrue(plans.canChange("p-rent"))
        assertTrue(plans.needsCategory("p-rent"))
        assertNull(plans.proposedCategory("p-rent"))
        assertEquals("BR-PLN-016 category", refused(plans.pay("o-apr")))
        done(plans.pay("o-apr", restaurant))
        assertEquals(restaurant, api.payload().getValue("categoryId").jsonPrimitive.content)
        // The category I paid it with is proposed again.
        feed.row("plan_member", """{"id":"pm-1","plan_id":"p-rent","user_id":"me","source_account_id":null,"category_id":"$restaurant"}""")
        download()
        assertEquals(restaurant, plans.proposedCategory("p-rent"))
    }

    @Test
    fun `AC-PLN-008-03 skipping a date of a shared one needs a connection`() = runBlocking {
        val house = myHouse()
        feed.row("planned_payment", """{"id":"p-rent","user_id":"me","type":"expense","name":"Rent","category_id":"$groceries","account_id":"$house","amount_minor":150000000,"currency":"COP",
            "payment_method":"bank_transfer","frequency":"recurring","payment_date":"2026-04-01","reminder":"same_day","rec_unit":"month","rec_every":1,"rec_end":"never",
            "split":"equal","per_person":null,"tag_ids":[]}""")
        feed.row("occurrence", """{"id":"o-apr","user_id":"me","planned_payment_id":"p-rent","due_date":"2026-04-01","state":"pending"}""")
        download()
        db.outbox().deleteAll()
        val routed = PlannedPaymentUseCases(db, Outbox(db.outbox()), clock, transactions, online)
        isOnline = false
        assertEquals("BR-XCT-009", rule(routed.skip("o-apr")))
        assertTrue(api.sent.isEmpty() && db.outbox().all().isEmpty())
        isOnline = true
        assertEquals("o-apr", ok(routed.skip("o-apr")))
        assertEquals("SkipOccurrence", api.types().last())
        // The device learns it from the download, not before.
        assertEquals("pending", db.plans().occurrence("o-apr")!!.state)
        assertTrue(db.outbox().all().isEmpty())
    }
}
