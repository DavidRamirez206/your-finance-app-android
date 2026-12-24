package com.yourfinanceapp.app.ui.shell

import com.yourfinanceapp.rules.notification.NotificationType
import com.yourfinanceapp.app.ui.notifications.NotificationTargets
import com.yourfinanceapp.app.ui.notifications.SOCIAL_TYPES
import com.yourfinanceapp.app.ui.notifications.Target
import com.yourfinanceapp.app.support.DatabaseTest
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** DEC-218: the app has its social features; a build without them offers no way into them. */
class FirstReleaseTest : DatabaseTest() {
    @Test
    fun `DEC-218 without social features the menu has no friends entry, with them it has`() {
        assertTrue(menu(social = false).none { it.route == Route.GroupSharing })
        assertTrue(menu(social = true).any { it.route == Route.GroupSharing })
        assertEquals(MENU.size - 1, menu(social = false).size)
    }

    @Test
    fun `DEC-218 without social features their notifications open nothing, the rest still open`() = runBlocking {
        listOf("split", "challenge", "friend_request", "invitation", "group", "shared_plan").forEach { type ->
            assertEquals(Target.Nowhere, NotificationTargets.of(db, type, "x-1", social = false), type)
        }
        assertEquals(Target.Open(Route.Debts), NotificationTargets.of(db, "split", "x-1", social = true))
        assertEquals(Target.Open(Route.Warranties), NotificationTargets.of(db, "transaction", "t-1", social = false))
        assertEquals(Target.Open(Route.Debts), NotificationTargets.of(db, "debt_link", "l-1", social = false))
    }

    @Test
    fun `DEC-218 the notification settings about friends and shared things are the social ones`() {
        assertEquals(setOf(NotificationType.SHARING, NotificationType.JOINT_ACCOUNT_ACTIVITY, NotificationType.FRIENDS), SOCIAL_TYPES)
    }
}
