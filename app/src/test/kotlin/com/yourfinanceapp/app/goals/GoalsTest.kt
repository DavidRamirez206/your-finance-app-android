package com.yourfinanceapp.app.goals

import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.rules.ledger.AccountType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Goals on the device (FR-GOL-001 to FR-GOL-005). */
class GoalsTest : SharedThingsTest() {
    private val goals by lazy { GoalUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db), online) }

    private fun input(vararg accounts: String, name: String = "Japan trip", target: Long = 1_000_000_000, desired: String = "2027-06-30", saved: Long = 0) =
        GoalInput(" $name ", " Spring ", target, "cop", saved, LocalDate.parse(desired), "#2e7d32", "goal_trip", accounts.toList())

    private fun types() = outbox().map { it.type }.filter { it.endsWith("Goal") }

    @Test
    fun `AC-GOL-001-01 a goal linked to a savings account shows the account's balance as saved`() = runBlocking {
        me()
        val fund = account("Trip fund", AccountType.SAVINGS, 200_000_000)
        val id = ok(goals.create(input(fund, saved = 5)))
        val progress = goals.progress(id)!!
        assertEquals(200_000_000L to 1_000_000_000L, progress.savedMinor to progress.targetMinor)
        val stored = goals.observe().first().single()
        assertEquals(listOf("Japan trip", "Spring", "COP", "#2E7D32", "2027-06-30"), listOf(stored.name, stored.description, stored.currency, stored.color, stored.desiredDate))
        // BR-GOL-003: the typed amount is not kept while an account is linked.
        assertEquals(0, stored.manualSavedMinor)
        assertEquals(false, goals.manualSavedEditable(id))
        val sent = Json.parseToJsonElement(outbox().last().payload).jsonObject
        assertEquals(listOf(fund), sent.getValue("accountIds").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("CreateGoal"), types())
    }

    @Test
    fun `AC-GOL-001-02 only the user's savings accounts that no other goal holds are offered`() = runBlocking {
        me()
        val fund = account("Trip fund", AccountType.SAVINGS)
        val second = account("Car fund", AccountType.SAVINGS)
        val checking = account("Checking", AccountType.CHECKING)
        // A joint savings account of someone else is not the user's to link.
        feed.row("account", """{"id":"a-house","user_id":"u-luis","name":"House","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":5,"access":"joint"}""")
        download()
        assertEquals(listOf("Car fund", "Trip fund"), goals.linkableAccounts(null).map { it.name })
        val trip = ok(goals.create(input(fund)))
        // AC-GOL-001-03, AC-GOL-004-02: an account in a goal is offered only to that goal.
        assertEquals(listOf("Car fund"), goals.linkableAccounts(null).map { it.name })
        assertEquals(listOf("Car fund", "Trip fund"), goals.linkableAccounts(trip).map { it.name })
        assertEquals("BR-GOL-002", rule(goals.create(input(fund, name = "Car"))))
        assertEquals("BR-GOL-002", rule(goals.create(input(checking, name = "Car"))))
        assertEquals("BR-XCT-008", rule(goals.create(input("a-house", name = "Car"))))
        ok(goals.update(trip, input(fund, second, second)))
        Unit
    }

    @Test
    fun `AC-GOL-001-04 the desired date is later than today and every required field is checked`() = runBlocking {
        me()
        // Today is 2026-03-10 on the device.
        assertEquals("BR-GOL-004", rule(goals.create(input(desired = "2026-03-10"))))
        ok(goals.create(input(desired = "2026-03-11")))
        assertEquals("BR-GOL-001", rule(goals.create(input(name = ""))))
        assertEquals("BR-GOL-001", rule(goals.create(input(target = 0))))
        assertEquals("BR-GOL-001", rule(goals.create(input().copy(currency = "EUR"))))
        assertEquals("BR-GOL-001", rule(goals.create(input().copy(color = "green"))))
        assertEquals("BR-GOL-001", rule(goals.create(input().copy(icon = " "))))
        assertEquals(1, goals.observe().first().size)
    }

    @Test
    fun `AC-GOL-001-05 declining the confirmation creates nothing`() = runBlocking {
        me()
        ok(goals.checkCreate(input()))
        // AC-GOL-002-01: without goals the list is empty, which the screens show as the welcome message.
        assertTrue(goals.observe().first().isEmpty())
        assertTrue(types().isEmpty())
    }

    @Test
    fun `AC-GOL-002-02 the nearest desired date is first`() = runBlocking {
        me()
        ok(goals.create(input(name = "Japan trip", desired = "2027-06-30")))
        ok(goals.create(GoalInput(name = "Car", targetMinor = 5, currency = "COP", desiredDate = LocalDate.parse("2026-12-31"), color = "#000000", icon = "goal_car")))
        assertEquals(listOf("Car", "Japan trip"), goals.observe().first().map { it.name })
    }

    @Test
    fun `AC-GOL-003-01 linked accounts in another currency count at the latest rate`() = runBlocking {
        me()
        db.currencies().upsertCurrencies(listOf(CurrencyEntity("USD", "US$", "US dollar", "Dólar", hasRates = true, owned = true, isLocal = false)))
        db.currencies().upsertRates(listOf(ExchangeRateEntity("2026-03-09", "COP", "4000", "test")))
        val pesos = account("Trip fund", AccountType.SAVINGS, 200_000_000)
        val dollars = account("USD savings", AccountType.SAVINGS, 50_000, "USD")
        val euros = account("Euros", AccountType.SAVINGS, 900_000, "EUR")
        val id = ok(goals.create(input(pesos, dollars, euros)))
        // 2,000,000 COP + 500.00 USD at 4,000.00 = 4,000,000 COP (40 %); the euros have no rate yet.
        assertEquals(400_000_000, goals.progress(id)!!.savedMinor)
        assertNull(goals.progress("g-none"))
        // AC-GOL-003-04: and the goal says so.
        assertEquals(listOf("EUR"), goals.withoutRate(id))
        ok(goals.update(id, input(pesos, dollars)))
        assertEquals(emptyList(), goals.withoutRate(id) + goals.withoutRate("g-none"))
    }

    @Test
    fun `AC-GOL-003-02 without linked accounts the user types the amount saved`() = runBlocking {
        me()
        val id = ok(goals.create(input(target = 300_000_000, saved = 150_000_000)))
        assertEquals(150_000_000, goals.progress(id)!!.savedMinor)
        // AC-GOL-003-03: it is typed only while no account is linked.
        assertEquals(true, goals.manualSavedEditable(id))
    }

    @Test
    fun `AC-GOL-004-01 changing the target changes the progress`() = runBlocking {
        me()
        val fund = account("Trip fund", AccountType.SAVINGS, 400_000_000)
        val id = ok(goals.create(input(fund)))
        ok(goals.update(id, input(fund, target = 800_000_000).copy(description = "  ")))
        assertEquals(800_000_000, goals.progress(id)!!.targetMinor)
        assertNull(goals.observe().first().single().description)
        assertEquals(listOf("CreateGoal", "UpdateGoal"), types())
        assertEquals("BR-XCT-008", rule(goals.update("g-none", input())))
    }

    @Test
    fun `AC-GOL-004-03 cancelling an edit changes nothing`() = runBlocking {
        me()
        val id = ok(goals.create(input()))
        ok(goals.checkUpdate(id, input(name = "Car", target = 5)))
        assertEquals("Japan trip", goals.observe().first().single().name)
        assertEquals(listOf("CreateGoal"), types())
    }

    @Test
    fun `AC-GOL-005-01 deleting a goal releases its accounts and changes none`() = runBlocking {
        me()
        val fund = account("Trip fund", AccountType.SAVINGS, 5_000)
        val id = ok(goals.create(input(fund)))
        // AC-GOL-005-02: declined, it still exists.
        ok(goals.checkDelete(id))
        assertEquals(1, goals.observe().first().size)
        ok(goals.delete(id))
        assertTrue(goals.observe().first().isEmpty())
        assertEquals(5_000, balance(fund))
        assertEquals(listOf("Trip fund"), goals.linkableAccounts(null).map { it.name })
        assertEquals("BR-XCT-008", rule(goals.delete(id)))
    }

    @Test
    fun `ADR-0002 goals come from the change feed with their linked accounts`() = runBlocking {
        me()
        val fund = account("Trip fund", AccountType.SAVINGS, 100)
        feed.row("goal", """{"id":"g-1","user_id":"me","name":"Car","description":null,"target_minor":1000,"currency":"COP ","manual_saved_minor":0,"desired_date":"2027-01-01","color":"#000000","icon":"goal_car","account_ids":["$fund"]}""")
        download()
        assertEquals(100, goals.progress("g-1")!!.savedMinor)
        // A goal with a change of its own still waiting keeps what the user has.
        ok(goals.update("g-1", input(name = "Bike")))
        feed.row("goal", """{"id":"g-1","user_id":"me","name":"Server","description":null,"target_minor":1000,"currency":"COP","manual_saved_minor":0,"desired_date":"2027-01-01","color":"#000000","icon":"goal_car","account_ids":[]}""")
        download()
        assertEquals("Bike", goals.observe().first().single().name)
        // The account goes: its link goes too. The goal goes: nothing of it stays.
        ok(goals.update("g-1", input(fund, name = "Bike")))
        db.outbox().deleteAll()
        feed.gone("account", fund)
        download()
        assertTrue(db.planning().goalAccounts("g-1").isEmpty())
        feed.gone("goal", "g-1")
        download()
        assertTrue(goals.observe().first().isEmpty())
    }

    // ---- shared goals (FR-GOL-007, FR-GOL-008) ----

    private fun sharedGoal(owner: String, account: String, version: String = "Trip") = feed.row(
        "goal",
        """{"id":"g-trip","user_id":"$owner","name":"$version","description":null,"target_minor":300000000,"currency":"COP","manual_saved_minor":0,"desired_date":"2027-01-01",
           "color":"#000000","icon":"goal_trip","account_ids":["$account"]${if (owner == "me") "" else ""","access":"joint""""}}""",
    )

    private fun transferIn(id: String, account: String, user: String, name: String?, amount: Long) = feed.row(
        "transaction",
        """{"id":"$id","user_id":"$user","author_id":${if (name == null && user != "me") "null" else "\"$user\""},"type":"transfer","amount_minor":$amount,"currency":"COP","account_id":null,
           "source_account_id":null,"destination_account_id":"$account","destination_amount_minor":null,"category_id":null,"note":null,"payment_method":"bank_transfer","group_id":null,
           "origin":"manual","recorded_at":"2026-03-09T10:00:00Z","recorded_zone":"UTC","deleted":false${if (user == "me") "" else ""","access":"joint","author_name":${name?.let { "\"$it\"" }}"""}}""",
    )

    @Test
    fun `AC-GOL-007-01 a member sees the shared goal with the joint account's balance as saved`() = runBlocking {
        me()
        feed.row("account", """{"id":"a-trip","user_id":"u-ana","name":"Trip","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":120000000,"access":"joint"}""")
        sharedGoal("u-ana", "a-trip")
        download()
        member("account", "a-trip", "u-ana", "owner")
        member("account", "a-trip", "me")
        val progress = goals.progress("g-trip")!!
        // 1,200,000.00 of 3,000,000.00 is 40 %.
        assertEquals(120_000_000L to 300_000_000L, progress.savedMinor to progress.targetMinor)
        // AC-GOL-007-02: only the owner changes it; for a member nothing is sent.
        assertEquals("BR-GOL-006", rule(goals.update("g-trip", input("a-trip", name = "Mine"))))
        assertEquals("BR-GOL-006", rule(goals.checkUpdate("g-trip", input("a-trip", name = "Mine"))))
        assertEquals("BR-GOL-006", rule(goals.delete("g-trip")))
        assertEquals("BR-GOL-006", rule(goals.checkDelete("g-trip")))
        assertTrue(api.sent.isEmpty())
        assertEquals("u-ana", goals.observe().first().single().ownerId)
    }

    @Test
    fun `AC-GOL-007-02 the owner changes a shared goal online, and never through the queue`() = runBlocking {
        me()
        val trip = account("Trip", AccountType.SAVINGS, 120_000_000)
        val other = account("Other fund", AccountType.SAVINGS)
        db.outbox().deleteAll()
        member("account", trip, "me", "owner")
        member("account", trip, "u-luis")
        // BR-GOL-005: a goal on a joint account is that account's alone.
        assertEquals("BR-GOL-005", rule(goals.create(input(trip, other))))
        val id = ok(goals.create(input(trip, name = "Trip")))
        assertEquals(listOf("CreateGoal"), api.types())
        assertTrue(outbox().isEmpty())
        // Stored only when the download brings it.
        assertTrue(goals.observe().first().isEmpty())
        sharedGoal("me", trip)
        download()
        ok(goals.update("g-trip", input(trip, name = "Japan")))
        ok(goals.delete("g-trip"))
        assertEquals(listOf("CreateGoal", "UpdateGoal", "DeleteGoal"), api.types())
        assertEquals("Trip", goals.observe().first().single().name)
        // Offline it is refused; with no answer it is not saved, and never queued.
        isOnline = false
        assertEquals("BR-XCT-009", rule(goals.update("g-trip", input(trip, name = "Japan"))))
        isOnline = true
        api.willAnswer(com.yourfinanceapp.app.core.sync.CommandResult.Rejected("BR-GOL-006", "error.br_gol_006"))
        assertEquals("BR-GOL-006", rule(goals.update("g-trip", input(trip, name = "Japan"))))
        api.willAnswer(com.yourfinanceapp.app.core.sync.CommandResult.TechnicalFailure("signed_out"))
        assertEquals("BR-XCT-009", rule(goals.update("g-trip", input(trip, name = "Japan"))))
        assertTrue(outbox().isEmpty())
        assertTrue(id.isNotEmpty())
    }

    @Test
    fun `AC-GOL-008-01 each member's part of a shared goal, with their name`() = runBlocking {
        me()
        val trip = account("Trip", AccountType.SAVINGS)
        db.outbox().deleteAll()
        member("account", trip, "me", "owner")
        member("account", trip, "u-luis")
        sharedGoal("me", trip)
        transferIn("t-1", trip, "me", null, 70_000_000)
        transferIn("t-2", trip, "u-luis", "Luis Gómez", 50_000_000)
        // AC-GOL-008-02: Marta left the account and a deleted user has no name; both still count.
        transferIn("t-3", trip, "u-marta", "Marta Ruiz", 30_000_000)
        transferIn("t-4", trip, "u-gone", null, 10_000_000)
        download()
        val parts = goals.contributions("g-trip")
        assertEquals(listOf("Ana Pérez" to 70_000_000L, "u-luis G" to 50_000_000L, "Marta Ruiz" to 30_000_000L, null to 10_000_000L), parts.map { it.name to it.amountMinor })
        assertEquals(listOf("me", "u-luis", "u-marta", null), parts.map { it.userId })
        // A goal that is not shared has no contributions to show.
        val own = ok(goals.create(input(name = "Bike")))
        assertTrue(goals.contributions(own).isEmpty())
        assertTrue(goals.contributions("g-none").isEmpty())
    }
}
