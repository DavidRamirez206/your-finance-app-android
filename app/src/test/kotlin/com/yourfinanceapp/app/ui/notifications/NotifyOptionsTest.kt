package com.yourfinanceapp.app.ui.notifications

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.notifications.push.NoticeChannel
import com.yourfinanceapp.app.notifications.push.NotifyState
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.accounts.EditAccountRoute
import com.yourfinanceapp.app.ui.planned.EditPlannedRoute
import com.yourfinanceapp.app.ui.planning.EditBudgetRoute
import com.yourfinanceapp.app.ui.settings.SettingsScreen
import com.yourfinanceapp.app.ui.sharing.PeopleRoute
import com.yourfinanceapp.app.ui.sync.GiveUpQuestion
import com.yourfinanceapp.app.ui.warranties.WarrantiesRoute
import com.yourfinanceapp.app.ui.warranties.WarrantiesViewModel
import com.yourfinanceapp.app.warranties.domain.WarrantyUseCases
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.ledger.AccountType
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * AC-NOT-008-06, DEC-314: while the phone does not let the app notify, no option about notifications can be used on any screen;
 * each one says why, leads to turn them on and keeps what the user had chosen.
 */
class NotifyOptionsTest : RouteTest() {
    private val state = mutableStateOf(NotifyState(allowed = false))
    private var asked = 0

    private fun open(screen: @Composable () -> Unit) = show { CompositionLocalProvider(LocalNotify provides NotifyOptions(state.value, activate = { asked++ })) { screen() } }

    /** [options] cannot be used and the way to turn the notifications on is there; allowed, they can and nothing is said. */
    private fun unusable(vararg options: String) {
        options.forEach { node(it).assertIsNotEnabled() }
        tap("notify-off-act")
        assertEquals(1, asked)
        compose.runOnIdle { state.value = NotifyState() }
        waitFor("the reason to leave") { !exists("notify-off") }
        options.forEach { node(it).assertIsEnabled() }
    }

    /** What [option] opens, in the [list] it may be far down, closes by itself if the phone stops letting the app notify meanwhile. */
    private fun closes(option: String, opened: String, list: String? = null) {
        compose.runOnIdle { state.value = NotifyState() }
        waitFor("the reason to leave") { !exists("notify-off") }
        list?.let { node(it).performScrollToNode(hasTestTag(option)) }
        tap(option)
        node(opened)
        compose.runOnIdle { state.value = NotifyState(allowed = false) }
        waitFor("$opened to close") { !exists(opened) }
    }

    private fun settings() = NotificationsViewModel(db, NotificationUseCases(db, Outbox(db.outbox()), clock), uploader, GiveUpQuestion(db, uploader, names))

    @Test
    fun `AC-NOT-008-06 the alerts of an account cannot be set, keep what was chosen and the account is saved all the same`() {
        me()
        val wallet = runBlocking {
            ok(accounts.create(AccountInput(name = "Wallet", description = "Cash", type = AccountType.CASH, currency = "COP", color = "#2E7D32", minAlertEnabled = true, minAlertThresholdMinor = 50_000)))
        }
        open { EditAccountRoute(ready(wallet)) }
        waitFor("the account") { shown("Wallet") }
        node("acc-min-alert").assertIsOn()
        type("acc-name", "Pocket money")
        tap("acc-save")
        confirm(Action.ACCOUNT_UPDATED.done)
        assertEquals(listOf<Any?>("Pocket money", true, 50_000L), runBlocking { db.ledger().account(wallet)!! }.let { listOf(it.name, it.minAlertEnabled, it.minAlertThresholdMinor) })
        unusable("acc-min-alert", "acc-min-threshold", "acc-max-alert")
    }

    @Test
    fun `AC-NOT-008-06 the alerts of a budget cannot be set`() {
        me()
        val food = runBlocking {
            ok(budgets.create(BudgetInput("Food", null, BudgetPeriod.MONTHLY, amountMinor = 31_000_000, currency = "COP", categoryIds = listOf(groceries), tendencyAlert = true, exceededAlert = false)))
        }
        open { EditBudgetRoute(food) }
        waitFor("the budget") { shown("Food") }
        node("bud-tendency").assertIsOn()
        unusable("bud-tendency", "bud-exceeded")
    }

    @Test
    fun `AC-NOT-008-06 the reminders of a planned payment and their time cannot be set, and it says nothing of when they come`() {
        me()
        account("Checking", AccountType.CHECKING)
        open { EditPlannedRoute(null) }
        node("pln-reminder-same_day").assertIsNotEnabled()
        assertTrue(!exists("pln-next-reminder"))
        unusable("pln-reminder-none", "pln-reminder-same_day", "pln-reminder-one_day", "pln-reminder-three_days", "pln-reminder-one_week", "pln-remind-at")
        node("pln-next-reminder")
        closes("pln-remind-at", "time-dialog")
    }

    @Test
    fun `AC-NOT-008-06 the reminders of the warranties cannot be changed`() {
        me()
        open { WarrantiesRoute(WarrantiesViewModel(db, WarrantyUseCases(db, clock)), settings()) }
        unusable("war-reminders-open")
        closes("war-reminders-open", "war-reminders")
    }

    @Test
    fun `AC-NOT-008-06 what was open to change a type closes when the phone stops letting it notify`() {
        me()
        open { NotificationSettingsRoute(settings()) }
        closes("nt-time-planned_payments", "time-dialog", list = "notification-settings")
        closes("nt-days-warranties", "war-reminders", list = "notification-settings")
    }

    @Test
    fun `AC-NOT-008-06 a member cannot set the alerts of a joint account`() {
        feed.row(
            "account",
            """{"id":"a-house","user_id":"u-ana","name":"House","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":100,
               "excluded_from_statistics":false,"min_alert_enabled":false,"max_alert_enabled":false,"last_sequence":0,"access":"joint"}""",
        )
        me()
        download()
        member("account", "a-house", "u-ana", "owner")
        member("account", "a-house", "me")
        open { PeopleRoute("account", "a-house") }
        node("people-alerts")
        tap("notify-off-act")
        // Touching the card opens nothing: it is not a button now.
        assertTrue(runCatching { tap("people-alerts") }.isFailure && !exists("alerts-sheet"))
        compose.runOnIdle { state.value = NotifyState() }
        waitFor("the reason to leave") { !exists("notify-off") }
        closes("people-alerts", "alerts-sheet")
    }

    @Test
    fun `AC-NOT-008-07 only the options of the kind silenced on the phone are off`() {
        me()
        account("Checking", AccountType.CHECKING)
        state.value = NotifyState(silenced = setOf(NoticeChannel.ALERTS))
        open { EditPlannedRoute(null) }
        node("pln-reminder-same_day").assertIsEnabled()
        assertTrue(!exists("notify-off"))
        compose.runOnIdle { state.value = NotifyState(silenced = setOf(NoticeChannel.REMINDERS)) }
        waitFor("which kind it is") { shown("Reminders", substring = true) && exists("notify-off") }
        node("pln-reminder-same_day").assertIsNotEnabled()
    }

    @Test
    fun `FR-NOT-008 the settings say from their list that the notifications are off on the phone`() {
        open { SettingsScreen(onOpen = { opened += it }) }
        waitFor("it to be said") { shown("Off on this phone") }
        // Its page still opens: the way to turn them on is there.
        tap("settings-notifications")
        assertEquals(1, opened.size)
        compose.runOnIdle { state.value = NotifyState() }
        waitFor("the usual description") { shown("What to be notified about and when") && !shown("Off on this phone") }
    }
}
