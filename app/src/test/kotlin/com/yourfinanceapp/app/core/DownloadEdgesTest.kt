package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Rows of the change feed with fields left out, rows the device cannot read, and rows of changes still waiting here (ADR-0002). */
class DownloadEdgesTest : SharedThingsTest() {
    @Test
    fun `ADR-0002 fields left out take their defaults`() = runBlocking {
        me()
        val wallet = account("Wallet")
        db.outbox().deleteAll()
        feed.row("category", """{"id":"c-new","parent_id":null,"type":"expense","name":"Snacks","default_key":null,"icon":"cat_food_snacks","visible":true}""")
        feed.row(
            "planned_payment",
            """{"id":"p-1","type":"expense","name":"Gym","category_id":"$restaurant","account_id":"$wallet","amount_minor":100,"currency":"COP","payment_method":"cash","payment_date":"2026-03-20",
               "rec_unit":"month","rec_every":1,"rec_weekdays":3,"rec_monthly_mode":"day","rec_month_day":20,"rec_ordinal":2,"rec_weekday":1,"rec_end":"never","rec_until":null}""",
        )
        feed.row("occurrence", """{"id":"o-1","planned_payment_id":"p-1","due_date":"2026-03-20"}""")
        feed.row("account", """{"id":"a-loan","user_id":"me","name":"Loan","type":"loan","currency":"COP","color":"#000000","initial_balance_minor":0,"balance_minor":0,"interest_rate":"18.5","rate_type":"ea","term_months":12}""")
        feed.row("account", """{"id":"a-bank","user_id":"me","name":"Bank","type":"savings","currency":"COP","color":"#000000","initial_balance_minor":0,"balance_minor":0}""")
        feed.row("card", """{"id":"k-visa","user_id":"me","kind":"debit","name":"Visa debit","account_id":"a-bank","credit_account_id":null}""")
        feed.row(
            "transaction",
            """{"id":"t-1","user_id":"me","author_id":"me","type":"expense","amount_minor":100,"currency":"COP","account_id":"$wallet","category_id":"$restaurant","payment_method":"cash","recorded_at":"2026-03-09T12:00:00Z","recorded_zone":"America/Bogota","deleted":false,"warranty_months":12,"warranty_product":"Blender"}""",
        )
        download()
        assertEquals("none", db.ledger().category("c-new")!!.nature)
        assertEquals("one_time" to "none", db.plans().payment("p-1")!!.let { it.frequency to it.reminder })
        assertEquals(2, db.plans().payment("p-1")!!.recOrdinal)
        assertEquals("pending", db.plans().occurrence("o-1")!!.state)
        assertEquals("18.5", db.ledger().account("a-loan")!!.interestRate)
        // DEC-247: a debit card and the account it spends from.
        assertEquals(listOf("debit", "Visa debit", "a-bank"), db.cards().card("k-visa")!!.let { listOf(it.kind, it.name, it.accountId) })
        assertEquals("manual" to 12, db.ledger().transaction("t-1")!!.let { it.origin to it.warrantyMonths })
    }

    @Test
    fun `DEC-311 the time of the reminders of a payment comes with it, and one changed here and not uploaded yet stays as it is`() = runBlocking {
        me()
        val wallet = account("Wallet")
        db.outbox().deleteAll()
        fun row(name: String, more: String) = """{"id":"p-1","type":"expense","name":"$name","category_id":"$restaurant","account_id":"$wallet","amount_minor":100,"currency":"COP","payment_method":"cash","payment_date":"2026-03-20",
            "frequency":"one_time","reminder":"same_day"$more}"""
        feed.row("planned_payment", row("Gym", ""","remind_at":"07:45:00","remind_set_at":"2026-03-09T12:00:00+00:00""""))
        feed.row("transaction", """{"id":"t-1","user_id":"me","author_id":"me","type":"expense","amount_minor":100,"currency":"COP","account_id":"$wallet","category_id":"$restaurant","payment_method":"cash",
            "recorded_at":"2026-03-01T12:00:00Z","recorded_zone":"America/Bogota","warranty_months":12,"warranty_set_at":"2026-03-09T12:00:00Z"}""")
        download()
        val set = java.time.Instant.parse("2026-03-09T12:00:00Z").toEpochMilli()
        assertEquals("07:45" to set, db.plans().payment("p-1")!!.let { it.remindAt to it.remindSetAt })
        assertEquals(set, db.ledger().transaction("t-1")!!.warrantySetAt)
        // Changed here, waiting to be uploaded: what the server still has does not undo it.
        db.outbox().insert(com.yourfinanceapp.app.core.db.OutboxEntity(commandId = "c-1", type = "UpdatePlannedPayment", entityId = "p-1", payload = "{}", recordedAt = 0, recordedZone = "UTC"))
        feed.row("planned_payment", row("Gym of the server", ""))
        download()
        assertEquals("Gym" to "07:45", db.plans().payment("p-1")!!.let { it.name to it.remindAt })
    }

    @Test
    fun `ADR-0002 a row the device cannot read is skipped and the rest goes on`() = runBlocking {
        me()
        feed.row("account", """{"id":"a-bad","name":"Bad","type":"cash","currency":"COP","color":"#000000","initial_balance_minor":"many","balance_minor":0}""")
        feed.row("transaction", """{"id":"t-bad","type":"expense","amount_minor":1,"currency":"COP","recorded_at":"yesterday","recorded_zone":"America/Bogota"}""")
        feed.row("category", """{"id":"c-ok","type":"expense","name":"Ok","icon":"cat_food_snacks","visible":true,"nature":"want"}""")
        download()
        assertNull(db.ledger().account("a-bad"))
        assertNull(db.ledger().transaction("t-bad"))
        assertNotNull(db.ledger().category("c-ok"))
        Unit
    }

    @Test
    fun `BR-NOT-004 an entry read here stays read, and a change waiting here is not overwritten`() = runBlocking {
        me()
        val wallet = account("Wallet", balance = 10_000)
        db.notifications().upsert(NotificationEntity("n-1", "accounts", "T", "B", read = true, createdAt = 1))
        feed.row("notification", """{"id":"n-1","type":"accounts","title":"T","body":"B","read":false,"created_at":"2026-03-09T12:00:00Z"}""")
        later()
        val mine = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        feed.row("transaction", """{"id":"$mine","user_id":"me","author_id":"me","type":"expense","amount_minor":999,"currency":"COP","account_id":"$wallet","category_id":"$restaurant","payment_method":"cash","recorded_at":"2026-03-09T12:00:00Z","recorded_zone":"America/Bogota","deleted":false}""")
        feed.row("account_entry", """{"id":"e-x","account_id":"$wallet","sequence":1,"transaction_id":"$mine","delta_minor":-999,"balance_after_minor":0,"recorded_at":"2026-03-09T12:00:00Z","deleted":false}""")
        feed.gone("transaction", mine)
        download()
        assertTrue(db.notifications().notification("n-1")!!.read)
        assertEquals(100, db.ledger().transaction(mine)!!.amountMinor)
        assertEquals(9_900, balance(wallet))
    }
}
