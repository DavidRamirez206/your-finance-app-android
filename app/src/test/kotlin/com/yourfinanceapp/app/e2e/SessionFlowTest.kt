package com.yourfinanceapp.app.e2e

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.auth.EndedSession
import com.yourfinanceapp.app.auth.SessionKeeper
import com.yourfinanceapp.app.auth.SignOut
import com.yourfinanceapp.app.core.sync.UploadOutcome
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What waits on the phone when the connection or the session is lost: it arrives once, and only to whom it belongs. */
@RunWith(RobolectricTestRunner::class)
class SessionFlowTest : MirroredTest() {
    private val ended = EndedSession(ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("e2e-session", Context.MODE_PRIVATE))
    private val keeper by lazy { SessionKeeper(ana.db, ended, { ana.uid != null }) { SignOut(ana.db) {}.clearDevice() } }

    /** An account the server knows, and three changes it does not know yet. */
    private suspend fun waiting(): String {
        val nequi = open("Nequi", 900_000_00)
        mirrored("an account")
        ok(ana.expense(nequi, 10_000_00))
        ok(ana.transactions.record(movement(TransactionType.INCOME, nequi, 40_000_00)))
        ok(ana.tags.create("Trip", "#112233"))
        assertEquals(3, ana.db.outbox().all().size)
        return nequi
    }

    private suspend fun sessionEnds() {
        ana.uid = null
        // Nothing is refused for good: it is worth trying again with a session.
        assertEquals(UploadOutcome.RETRY, ana.upload())
        keeper.lost()
        assertEquals(ana.userId, ended.userId.value)
        assertEquals(3, ana.db.outbox().all().size)
    }

    @Test
    fun `the session ends with changes waiting, and they arrive when the same person is back`(): Unit = runBlocking {
        val uid = ana.uid
        val nequi = waiting()
        sessionEnds()
        ana.uid = uid
        assertTrue(keeper.entered(ana.userId))
        mirrored("back again")
        assertEquals(930_000_00L, tablet.balance(nequi))
        assertEquals(0, ana.db.outbox().all().size)
    }

    @Test
    fun `the session ends with changes waiting, and another person finds nothing of them nor sends them`(): Unit = runBlocking {
        val luis = Device(url, "Luis").also { it.register() }
        val his = luis.account("Payroll", 70_000_00)
        val nequi = waiting()
        sessionEnds()
        assertTrue(keeper.entered(luis.userId))
        ana.uid = luis.uid
        ana.sync()
        compare("the phone is of Luis now", luis.holds(), ana.holds())
        assertEquals(listOf(his), ana.db.ledger().observeAccountsOnce().map { it.id })
        ok(ana.expense(his, 5_000_00)); ana.sync(); luis.sync()
        assertEquals(65_000_00L, luis.balance(his))
        // On the other phone of Ana everything is as the server knew it.
        tablet.sync()
        assertEquals(900_000_00L, tablet.balance(nequi))
        assertEquals(emptyList(), tablet.db.ledger().tags())
        luis.db.close()
    }

    @Test
    fun `an answer that never arrives does not record anything twice`(): Unit = runBlocking {
        val nequi = open("Nequi", 900_000_00); val gold = card()
        mirrored("two accounts")
        ok(ana.expense(nequi, 10_000_00))
        ok(ana.transactions.record(movement(TransactionType.EXPENSE, gold, 300_000_00, PaymentMethod.CREDIT_CARD) { it.copy(installments = 3) }))
        val market = ok(ana.shopping.create("Market", null, "COP", emptyList()))
        repeat(3) {
            ana.answersLost = 1
            assertEquals(UploadOutcome.RETRY, ana.upload())
        }
        mirrored("sent again")
        assertEquals(890_000_00L to -300_000_00L, tablet.balance(nequi) to tablet.balance(gold))
        assertEquals(3, tablet.db.plans().pending().size)
        assertEquals(setOf(market), tablet.holds().getValue("shopping_list").keys.map { it.substringBefore('.') }.toSet())
    }
}
