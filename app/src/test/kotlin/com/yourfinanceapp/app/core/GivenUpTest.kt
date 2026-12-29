package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/** After giving up a refused change, the device is what the server says and nothing else (BR-XCT-005, DEC-285). */
class GivenUpTest : SharedThingsTest() {
    private val tags by lazy { TagUseCases(db, Outbox(db.outbox()), clock) }

    private fun row(id: String, name: String, balance: Long) = feed.row(
        "account",
        """{"id":"$id","user_id":"me","name":"$name","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":100000,"balance_minor":$balance,"access":"owner"}""",
    )

    @Test
    fun `DEC-285 a tag the server refused leaves the device when it is given up`() = runBlocking {
        me()
        val trip = ok(tags.create("Trip", "#2E7D32"))
        api.willAnswer(CommandResult.Rejected("BR-TAG-001", "error.br_tag_001"))
        uploader.upload()
        uploader.discard(db.outbox().all().single().position)
        download()
        assertNull(db.ledger().tag(trip))
        assertEquals(false, db.sync().get()!!.resyncNeeded)
    }

    @Test
    fun `DEC-285 the balance is the one of the server although a movement was left marked as failed`() = runBlocking {
        me()
        val fund = account("Fund", AccountType.SAVINGS, 100_000)
        uploader.upload(); row(fund, "Fund", 100_000); download()
        later()
        val income = TransactionInput(type = TransactionType.INCOME, amountMinor = 5_000, accountId = fund, categoryId = salary, paymentMethod = PaymentMethod.BANK_TRANSFER)
        ok(transactions.record(income))
        api.willAnswer(CommandResult.Rejected("BR-TRX-012", "error.br_trx_012"))
        uploader.upload()
        uploader.discard(db.outbox().all().single().position)
        // What an earlier version left behind: a movement nobody waits for any more.
        db.ledger().transaction(income.id)?.let { db.ledger().updateTransactionRow(it.copy(deleted = false, syncState = com.yourfinanceapp.app.core.db.SyncState.FAILED)) }
        row(fund, "Fund", 72_000)
        download()
        assertEquals(72_000, balance(fund))
        assertNull(db.ledger().transaction(income.id))
    }

    @Test
    fun `BR-ACC-025 when the last person leaves a joint account it is an ordinary one again on the phone of who stays`() = runBlocking {
        me()
        val house = account("House", AccountType.SAVINGS); val home = account("Home", AccountType.SAVINGS)
        for (id in listOf(house, home)) { member("account", id, "me", role = "owner"); member("account", id, "u-luis") }
        assertEquals(true, db.sharing().isJoint(house))
        // What the server tells who stays: only that their own membership ended.
        feed.gone("membership", "m-account-$house-me")
        download()
        assertEquals(listOf(false, true), listOf(db.sharing().isJoint(house), db.sharing().isJoint(home)))
    }

    @Test
    fun `BR-XCT-005 FR-XCT-007 an account the server refused is corrected by changing it, and what waits behind goes on`() = runBlocking {
        me()
        val fund = account("Fund", AccountType.SAVINGS, 100_000)
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.INCOME, amountMinor = 5_000, accountId = fund, categoryId = salary, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        api.willAnswer(CommandResult.Rejected("BR-ACC-001", "error.br_acc_001.duplicate"))
        uploader.upload()
        val refused = db.outbox().head()!!
        // What came to it goes with it, once the user has seen it (DEC-286).
        assertEquals(false, uploader.discard(refused.position))
        val input = AccountInput(id = fund, name = "Fund 2", description = "", type = AccountType.SAVINGS, currency = "COP", color = "#2E7D32", initialBalanceMinor = 100_000)
        ok(accounts.update(input.copy(excludedFromStatistics = true)))
        assertEquals(listOf("CreateAccount", "RecordTransaction"), db.outbox().all().map { it.type })
        uploader.upload()
        assertEquals(listOf("CreateAccount", "CreateAccount", "RecordTransaction"), api.types())
        assertEquals("Fund 2", api.payload(1).getValue("name").jsonPrimitive.content)
        assertNotEquals(refused.commandId, api.sent[1].second.commandId)
        assertEquals(0, db.outbox().count())
    }
}
