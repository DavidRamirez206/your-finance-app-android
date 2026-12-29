package com.yourfinanceapp.app.ui.notifications

import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.notifications.domain.UnsyncedNotifier
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.sync.GiveUpQuestion
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The bell: what each entry opens and what stays afterwards. */
class NotificationsRouteTest : RouteTest() {
    private val model by lazy { NotificationsViewModel(db, NotificationUseCases(db, Outbox(db.outbox()), clock), uploader, GiveUpQuestion(db, uploader, names)) }

    private fun arrived(id: String, targetType: String?, targetId: String?) = runBlocking {
        db.notifications().upsert(NotificationEntity(id, "accounts", "Title $id", "Body", read = false, createdAt = 1_000, targetType = targetType, targetId = targetId))
    }

    private fun unread() = runBlocking { db.notifications().inbox().filter { !it.read }.map { it.id } }

    private fun start(vararg accounts: Pair<String, String>) {
        me()
        accounts.forEach { (id, account) -> arrived(id, "account", account) }
        runBlocking { db.outbox().deleteAll() }
        show { NotificationsRoute(model) }
    }

    @Test
    fun `BR-NOT-004 touching an entry opens what it is about and only that one is read`() {
        me()
        val wallet = account("Wallet")
        start("n-1" to wallet, "n-2" to wallet)
        tap("not-n-1")
        waitFor("the account") { opened == listOf<Route>(Route.AccountDetail(wallet)) }
        assertEquals(listOf("n-2"), unread())
        assertTrue(notices.isEmpty())
        assertEquals(listOf("MarkNotificationsRead"), outbox().map { it.type })
    }

    @Test
    fun `FR-NOT-001 an entry about something deleted says so and opens nothing`() {
        start("n-1" to "a-gone")
        tap("not-n-1")
        told(R.string.msg_rule_xct_008_not_found)
        assertTrue(opened.isEmpty())
        assertTrue(unread().isEmpty())
    }

    @Test
    fun `BR-NOT-004 all are read at once, and the option goes away`() {
        start("n-1" to "a-1", "n-2" to "a-2")
        tap("not-mark-all")
        waitFor("nothing unread") { unread().isEmpty() && !exists("not-mark-all") }
        assertEquals(listOf("MarkNotificationsRead"), outbox().map { it.type })
    }

    @Test
    fun `FR-NOT-007 clearing leaves the bell empty and says so, and the settings are one touch away`() {
        start("n-1" to "a-1")
        tap("not-clear")
        confirm(R.string.not_cleared)
        waitFor("the empty bell") { !exists("not-n-1") && !exists("not-clear") }
        tap("not-settings")
        assertEquals(listOf<Route>(Route.NotificationSettings), opened)
    }

    @Test
    fun `FR-XCT-007 an entry about a stopped change says which one it is, and giving it up there is told`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext())
        me()
        val wallet = ready(account("Wallet", balance = 50_00))
        runBlocking {
            ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 10_00, accountId = wallet, categoryId = groceries, note = "Shoes", paymentMethod = PaymentMethod.CASH)))
            db.outbox().update(outbox().single().copy(state = OutboxState.FAILED, failureRuleId = "BR-ACC-004"))
        }
        arrived("n-1", UnsyncedNotifier.TARGET, outbox().single().commandId)
        show { NotificationsRoute(model) }
        tap("not-n-1")
        waitFor("the name of the change") { shown("Shoes", substring = true) }
        tap("stuck-discard")
        confirm(R.string.pending_discarded)
        waitFor("the window to close") { !exists("stuck-dialog") }
        assertTrue(outbox().none { it.type == "RecordTransaction" } && opened.isEmpty())
    }
}
