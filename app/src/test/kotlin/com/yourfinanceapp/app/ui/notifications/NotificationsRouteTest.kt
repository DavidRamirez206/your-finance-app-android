package com.yourfinanceapp.app.ui.notifications

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.notifications.domain.UnsyncedNotifier
import com.yourfinanceapp.app.notifications.push.NoticeChannel
import com.yourfinanceapp.app.notifications.push.NotifyState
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

    private fun settings(notify: NotifyOptions = NotifyOptions()) {
        me()
        show { CompositionLocalProvider(LocalNotify provides notify) { NotificationSettingsRoute(model) } }
        node("nt-budgets")
    }

    @Test
    fun `AC-NOT-008-01 AC-NOT-008-06 off on the phone the settings say so, lead to turn them on and none of them can be changed`() {
        var asked = 0
        runBlocking { ok(NotificationUseCases(db, Outbox(db.outbox()), clock).setEnabled("budgets", false)); db.outbox().deleteAll() }
        settings(NotifyOptions(NotifyState(allowed = false), activate = { asked++ }))
        tap("notify-off-act")
        assertEquals(1, asked)
        listOf("usage_reminder", "accounts", "unsynced", "budgets", "planned_payments", "debts", "goals", "warranties").forEach { type ->
            compose.onNodeWithTag("notification-settings").performScrollToNode(hasTestTag("nt-$type"))
            node("nt-$type").assertIsNotEnabled()
        }
        listOf("nt-days-warranties", "nt-time-warranties", "nt-time-debts", "nt-time-planned_payments", "nt-time-usage_reminder").forEach {
            compose.onNodeWithTag("notification-settings").performScrollToNode(hasTestTag(it))
            node(it).assertIsNotEnabled()
        }
        // What the user had chosen is still what they chose.
        compose.onNodeWithTag("notification-settings").performScrollToNode(hasTestTag("nt-budgets"))
        node("nt-budgets").assertIsOff()
        assertTrue(!exists("notify-test") && !exists("notify-exact"))
        assertTrue(notices.isEmpty() && outbox().isEmpty())
    }

    @Test
    fun `AC-NOT-008-03 allowed by the phone nothing is said and everything can be changed`() {
        settings()
        assertTrue(!exists("notify-off") && !exists("notify-exact"))
        tap("nt-budgets")
        told(R.string.msg_done_not_saved, error = false)
        assertEquals("UpdateNotificationPreferences", outbox().single().type)
    }

    @Test
    fun `AC-NOT-008-07 one kind silenced on the phone stops only its options, and says which one it is`() {
        val asked = mutableListOf<NoticeChannel?>()
        settings(NotifyOptions(NotifyState(silenced = setOf(NoticeChannel.ALERTS)), activate = { asked += it }))
        node("nt-usage_reminder").assertIsEnabled()
        node("nt-budgets").assertIsNotEnabled()
        waitFor("which kind it is") { shown("Alerts", substring = true) }
        // It leads to turn on that one, not all of them.
        compose.onAllNodesWithTag("notify-off-act", useUnmergedTree = true)[0].performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf<NoticeChannel?>(NoticeChannel.ALERTS), asked)
        compose.onNodeWithTag("notification-settings").performScrollToNode(hasTestTag("nt-planned_payments"))
        node("nt-planned_payments").assertIsEnabled()
    }

    @Test
    fun `AC-NOT-008-09 a test notification is sent, and one that the phone does not show is said`() {
        var shows = true
        settings(NotifyOptions(test = { shows }))
        compose.onNodeWithTag("notification-settings").performScrollToNode(hasTestTag("notify-test"))
        tap("notify-test")
        told(R.string.notify_test_sent, error = false)
        shows = false
        tap("notify-test")
        told(R.string.notify_test_failed, before = 1)
        assertTrue(outbox().isEmpty())
    }

    @Test
    fun `AC-NOT-008-11 restricted while it is closed it is said with the way to change it, and otherwise where it would be`() {
        var opened = 0
        settings(NotifyOptions(NotifyState(restricted = true), allowBackground = { opened++ }))
        tap("notify-restricted-act")
        assertEquals(1, opened)
        // Everything can be set all the same: the notifications of the server still arrive.
        node("nt-budgets").assertIsEnabled()
        compose.onNodeWithTag("notification-settings").performScrollToNode(hasTestTag("notify-test"))
        assertTrue(!exists("notify-battery"))
    }

    @Test
    fun `AC-NOT-008-11 where the phone says nothing the settings always tell where to allow it`() {
        var opened = 0
        settings(NotifyOptions(allowBackground = { opened++ }))
        assertTrue(!exists("notify-restricted"))
        compose.onNodeWithTag("notification-settings").performScrollToNode(hasTestTag("notify-battery"))
        tap("notify-battery")
        assertEquals(1, opened)
    }

    @Test
    fun `AC-NOT-008-10 without the leave for exact alarms it is said with the way to give it`() {
        var asked = 0
        settings(NotifyOptions(NotifyState(exact = false), allowExact = { asked++ }))
        tap("notify-exact-act")
        assertEquals(1, asked)
        // The reminders can be set all the same.
        node("nt-time-usage_reminder").assertIsEnabled()
    }

    @Test
    fun `FR-NOT-001 the bell can be read without notifications on the phone, and says that they only come there`() {
        var asked = 0
        me()
        arrived("n-1", null, null)
        show { CompositionLocalProvider(LocalNotify provides NotifyOptions(NotifyState(allowed = false), activate = { asked++ })) { NotificationsRoute(model) } }
        node("not-n-1")
        tap("notify-off-act")
        assertEquals(1, asked)
        tap("not-n-1")
        waitFor("it to be read") { unread().isEmpty() }
    }
}
