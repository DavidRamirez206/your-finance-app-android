package com.yourfinanceapp.app.ui.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.core.db.OutboxState
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.notifications.domain.UnsyncedNotifier
import com.yourfinanceapp.app.notifications.push.PushChannel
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
import org.robolectric.Shadows.shadowOf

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

    private val phone = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val manager = phone.getSystemService(NotificationManager::class.java)

    /** The settings screen under a lifecycle of its own, to leave it and come back as the user does. */
    private fun showSettings(): LifecycleRegistry {
        me()
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        show { CompositionLocalProvider(LocalLifecycleOwner provides owner) { NotificationSettingsRoute(model) } }
        node("nt-budgets")
        return owner.registry
    }

    @Test
    fun `AC-NOT-008-01 AC-NOT-008-02 blocked by the phone it is said with a way to its settings, and no longer once allowed there`() {
        shadowOf(manager).setNotificationsEnabled(false)
        val screen = showSettings()
        node("nt-blocked")
        tap("nt-phone-settings")
        val asked = shadowOf(phone).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS to phone.packageName, asked.action to asked.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        compose.runOnUiThread { screen.currentState = Lifecycle.State.STARTED }
        shadowOf(manager).setNotificationsEnabled(true)
        compose.runOnUiThread { screen.currentState = Lifecycle.State.RESUMED }
        waitFor("the notice to leave") { !exists("nt-blocked") }
        assertTrue(notices.isEmpty() && outbox().isEmpty())
    }

    @Test
    fun `AC-NOT-008-01 the app allowed but its only channel silenced is also blocked`() {
        manager.createNotificationChannel(NotificationChannel(PushChannel.ID, "Notifications", NotificationManager.IMPORTANCE_NONE))
        showSettings()
        node("nt-blocked")
    }

    @Test
    fun `AC-NOT-008-03 allowed by the phone nothing is said`() {
        PushChannel.create(phone)
        showSettings()
        assertTrue(!exists("nt-blocked"))
    }

    @Test
    fun `FR-NOT-008 a phone without that screen says it could not be opened`() {
        shadowOf(manager).setNotificationsEnabled(false)
        shadowOf(phone).checkActivities(true)
        showSettings()
        tap("nt-phone-settings")
        told(R.string.not_blocked_unopened)
    }
}
