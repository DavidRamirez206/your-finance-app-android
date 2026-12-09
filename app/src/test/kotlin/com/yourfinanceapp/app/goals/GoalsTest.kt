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
    private val goals by lazy { GoalUseCases(db, Outbox(db.outbox()), clock, DeviceRates(db)) }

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
        // 2,000,000.00 COP + 500.00 USD at 4,000.00 = 4,000,000.00 COP (40 %); the euros have no rate yet.
        assertEquals(400_000_000, goals.progress(id)!!.savedMinor)
        assertNull(goals.progress("g-none"))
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
}
