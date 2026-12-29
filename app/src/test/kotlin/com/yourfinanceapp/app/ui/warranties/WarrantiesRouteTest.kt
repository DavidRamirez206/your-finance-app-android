package com.yourfinanceapp.app.ui.warranties

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.notifications.NotificationsViewModel
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.sync.GiveUpQuestion
import com.yourfinanceapp.app.warranties.domain.WarrantyUseCases
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** The warranties with the reminders of the user: chosen there while they are on. */
class WarrantiesRouteTest : RouteTest() {
    private val cases by lazy { NotificationUseCases(db, Outbox(db.outbox()), clock) }
    private val notifications by lazy { NotificationsViewModel(db, cases, uploader, GiveUpQuestion(db, uploader, names)) }
    private val model by lazy { WarrantiesViewModel(db, WarrantyUseCases(db, clock)) }

    @Test
    fun `DEC-204 the reminders are changed from the warranties, and saving the same ones asks nothing`() {
        me()
        show { WarrantiesRoute(model, notifications) }
        tap("war-reminders-open")
        tap("war-reminders-save")
        closed("war-reminders")
        assertTrue(!exists("confirm-yes") && outbox().isEmpty())
        tap("war-reminders-open")
        tap("war-reminder-add")
        tap("war-reminders-save")
        confirm(R.string.msg_done_not_saved)
        closed("war-reminders")
        waitFor("the new days") { shown("Remind 30 and 20 days before") }
        assertEquals("UpdateNotificationPreferences", outbox().single().type)
    }

    @Test
    fun `FR-NOT-003 with the warranty notifications off it says so and leads to turn them on`() {
        me()
        runBlocking { ok(cases.setEnabled("warranties", false)) }
        show { WarrantiesRoute(model, notifications) }
        waitFor("that they are off") { shown("Turned off. Touch to turn them on") }
        tap("war-reminders-open")
        assertEquals(listOf<Route>(Route.NotificationSettings), opened)
        assertTrue(!exists("war-reminders"))
    }
}
