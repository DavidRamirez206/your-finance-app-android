package com.yourfinanceapp.app.ui.notifications

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.support.typeTime
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.notification.NotificationType
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class NotificationScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun content(language: String = "en", body: @Composable () -> Unit) = compose.setContent {
        Localized(language) { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() } }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** Types a time on the clock that [tag] opens, and saves it. */
    private fun chooseTime(tag: String, hour: String, minute: String) {
        tap(tag)
        compose.typeTime(hour, minute)
        tap("time-save")
    }

    private val inbox = listOf(
        NotificationEntity("n1", "budgets", "Food budget exceeded", "You spent 120 %", createdAt = 1_773_000_000_000),
        NotificationEntity("n2", "accounts", "Wallet is low", "Below 50.000,00", read = true, createdAt = 1_772_000_000_000),
    )

    @Test
    fun `FR-NOT-001 BR-NOT-004 unread entries are marked, opened one by one or all at once`() {
        content { NotificationsScreen(inbox, "UTC", onOpen = { calls += it }, onMarkAll = { calls += "all" }, onSettings = { calls += "settings" }) }
        compose.onNodeWithTag("not-unread-n1", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("not-unread-n2", useUnmergedTree = true).assertDoesNotExist()
        tap("not-n1")
        tap("not-mark-all")
        tap("not-settings")
        assertEquals(listOf("n1", "all", "settings"), calls)
    }

    @Test
    fun `AC-NOT-007-02 clearing asks first, declining keeps the entries`() {
        content { NotificationsScreen(inbox, "UTC", onOpen = {}, onMarkAll = {}, onSettings = {}, onClear = { calls += "clear" }) }
        tap("not-clear")
        tap("confirm-no")
        assertEquals(emptyList<String>(), calls)
        tap("not-clear")
        tap("confirm-yes")
        assertEquals(listOf("clear"), calls)
    }

    @Test
    fun `FR-NOT-001 without notifications a short note, and nothing to mark`() {
        content("es") { NotificationsScreen(emptyList(), "UTC", onOpen = {}, onMarkAll = {}, onSettings = {}) }
        compose.onNodeWithText("Sin notificaciones").assertExists()
        compose.onNodeWithTag("not-mark-all", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `FR-NOT-003 UI-NOT-002 AC-XCT-002-03 a switch applies at once, a reminder time is confirmed`() {
        val rows = listOf(
            PreferenceRow(NotificationType.USAGE_REMINDER, true, LocalTime.of(20, 0)),
            PreferenceRow(NotificationType.BUDGETS, true, null),
        )
        content { NotificationSettingsScreen(rows, onToggle = { t, on -> calls += "${t.code}:$on" }, onTime = { t, time -> calls += "${t.code}@$time" }) }
        compose.onNodeWithText("Time 8:00 PM").assertExists()
        compose.onNodeWithTag("nt-time-budgets", useUnmergedTree = true).assertDoesNotExist()
        tap("nt-budgets")
        chooseTime("nt-time-usage_reminder", "7", "15")
        // AC-XCT-002-04: the time asks first; declined, nothing is saved.
        assertEquals(listOf("budgets:false"), calls)
        compose.onNodeWithText("7:15 PM", substring = true).assertExists()
        tap("confirm-no")
        chooseTime("nt-time-usage_reminder", "7", "15")
        tap("confirm-yes")
        assertEquals(listOf("budgets:false", "usage_reminder@19:15"), calls)
    }

    @Test
    fun `FR-NOT-011 UI-NOT-008 the weekly summary says that it comes on Mondays, also when its time is confirmed`() {
        val rows = listOf(PreferenceRow(NotificationType.WEEKLY_SUMMARY, true, LocalTime.of(9, 0)))
        content("es") { NotificationSettingsScreen(rows, onToggle = { t, on -> calls += "${t.code}:$on" }, onTime = { t, time -> calls += "${t.code}@$time" }) }
        compose.onNodeWithText("Resumen de la semana").assertExists()
        compose.onNodeWithText("Cuánto gastaste la semana pasada y qué vence en esta").assertExists()
        compose.onNodeWithText("Lunes a las 9:00", substring = true).assertExists()
        chooseTime("nt-time-weekly_summary", "7", "30")
        compose.onNodeWithText("¿Enviarlo los lunes a las 7:30", substring = true).assertExists()
        tap("confirm-yes")
        tap("nt-weekly_summary")
        assertEquals(listOf("weekly_summary@07:30", "weekly_summary:false"), calls)
    }

    @Test
    fun `UI-NOT-002 every type has its name, when it comes and its icon in both themes`() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val types = NotificationType.entries
        assertEquals(types.size, types.map(::typeLabel).toSet().size)
        assertEquals(types.size, types.map(::typeAbout).toSet().size)
        for (type in types) for (feminine in listOf(false, true)) {
            val layers = com.yourfinanceapp.app.ui.components.IconResources.layers(app, typeIcon(type), feminine)
            assertTrue("${type.code} $feminine", layers != null && (!feminine || layers.accent != null))
        }
    }

    @Test
    fun `BR-NOT-005 the time it already has is not asked nor saved again`() {
        content { NotificationSettingsScreen(listOf(PreferenceRow(NotificationType.USAGE_REMINDER, true, LocalTime.of(2, 0))), onToggle = { _, _ -> }, onTime = { t, time -> calls += "${t.code}@$time" }) }
        tap("nt-time-usage_reminder")
        tap("time-save")
        compose.onNodeWithTag("confirm-yes").assertDoesNotExist()
        compose.onNodeWithTag("time-dialog", useUnmergedTree = true).assertDoesNotExist()
        // Leaving the clock changes nothing either.
        tap("nt-time-usage_reminder")
        tap("time-cancel")
        compose.onNodeWithTag("time-dialog", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `DEC-204 declining the question of the warranty reminders keeps them, and saving sends the ones chosen`() {
        val saved = mutableListOf<List<Int>>()
        content { NotificationSettingsScreen(listOf(PreferenceRow(NotificationType.WARRANTIES, true, LocalTime.of(9, 0), listOf(30))), onToggle = { _, _ -> }, onTime = { _, _ -> }, onDays = { saved += it }) }
        tap("nt-days-warranties")
        tap("war-reminder-0")
        tap("war-reminder-days-15")
        tap("war-reminders-save")
        tap("confirm-no")
        compose.onNodeWithTag("war-reminders").assertExists()
        assertEquals(emptyList<List<Int>>(), saved)
        tap("war-reminders-save")
        tap("confirm-yes")
        assertEquals(listOf(listOf(15)), saved)
        compose.onNodeWithTag("war-reminders").assertDoesNotExist()
    }

    @Test
    fun `DEC-204 warranty reminders are chosen, added and removed, then confirmed`() {
        val rows = listOf(PreferenceRow(NotificationType.WARRANTIES, true, LocalTime.of(9, 0), listOf(30)))
        val saved = mutableListOf<List<Int>>()
        content { NotificationSettingsScreen(rows, onToggle = { _, _ -> }, onTime = { _, _ -> }, onDays = { saved += it }) }
        compose.onNodeWithText("Remind 30 days before").assertExists()
        tap("nt-days-warranties")
        tap("war-reminder-add")
        tap("war-reminder-add")
        compose.onNodeWithTag("war-reminder-add", useUnmergedTree = true).assertDoesNotExist()
        tap("war-reminder-remove-1")
        tap("war-reminders-save")
        tap("confirm-yes")
        assertEquals(listOf(listOf(30, 15)), saved)
    }

    @Test
    fun `FR-XCT-007 the unsynced notice explains what failed, what holds the others and lets the stopped change go again`() {
        fun change(p: Long, state: com.yourfinanceapp.app.core.db.OutboxState, rule: String? = null) =
            com.yourfinanceapp.app.core.db.OutboxEntity(p, "c$p", "CreateTransaction", "e$p", "{}", 0, "UTC", state = state, failureRuleId = rule)
        val stopped = change(1, com.yourfinanceapp.app.core.db.OutboxState.FAILED, "BR-ACC-004")
        val retried = mutableListOf<Long>()
        val given = mutableListOf<Long>()
        var all = false
        var closed = false
        content { StuckUploadDialog(StuckUpload(stopped, stopped, 2), "UTC", onRetry = { retried += it }, onDiscard = { given += it }, onAll = { all = true }, onClose = { closed = true }) }
        compose.onNodeWithText("This change").assertExists()
        compose.onNodeWithTag("stuck-behind", useUnmergedTree = true).assertExists()
        tap("stuck-retry")
        tap("stuck-discard")
        assertEquals(listOf(1L) to listOf(1L), retried to given)
        tap("stuck-all")
        assertTrue(all)
        tap("stuck-close")
        assertTrue(closed)
    }

}
