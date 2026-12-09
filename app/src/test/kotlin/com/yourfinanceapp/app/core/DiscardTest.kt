package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.rules.debt.DebtKind
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Giving up or retrying a stopped change (BR-XCT-005), also for debts and for what is not stopped. */
class DiscardTest : DatabaseTest() {
    private val api = com.yourfinanceapp.app.support.FakeCommandApi()
    private val uploader by lazy { OutboxUploader(db, api, com.yourfinanceapp.app.support.RecordingNotifier()) }
    private val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }

    @Test
    fun `BR-XCT-005 a refused loan is given up and its movement, its debt and the balance go back`() = runBlocking {
        val wallet = account("Wallet", balance = 10_000_000)
        db.counterparties().upsert(CounterpartyEntity("cp-luis", "Luis", "Gómez"))
        db.outbox().deleteAll()
        later()
        val debt = ok(debts.create(DebtInput(kind = DebtKind.LENT, counterpartyId = "cp-luis", accountId = wallet, amountMinor = 3_000_000, dueDate = LocalDate.parse("2026-04-30"))))
        assertEquals(7_000_000, balance(wallet))
        api.willAnswer(CommandResult.Rejected("BR-ACC-004", "error.br_acc_004"))
        uploader.upload()
        val stopped = db.outbox().all().single()
        uploader.discard(stopped.position)
        assertEquals(10_000_000, balance(wallet))
        assertNull(db.debts().debt(debt))
        assertEquals(0, db.outbox().count())
    }

    @Test
    fun `BR-XCT-005 retrying or giving up what is not stopped, or no longer there, changes nothing`() = runBlocking {
        account("Wallet")
        val waiting = db.outbox().all().single()
        uploader.retry(waiting.position)
        uploader.discard(waiting.position)
        uploader.retry(999)
        uploader.discard(999)
        assertEquals(listOf(waiting.commandId), db.outbox().all().map { it.commandId })
    }
}
