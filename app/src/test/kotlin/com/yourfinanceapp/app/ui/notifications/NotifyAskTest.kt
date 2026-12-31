package com.yourfinanceapp.app.ui.notifications

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.notifications.push.NoticeChannel
import com.yourfinanceapp.app.notifications.push.NotifyState
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** FR-NOT-008, DEC-314: the question of each entry to the app while the phone does not let it notify. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class NotifyAskTest {
    @get:Rule
    val compose = createComposeRule()

    private val ask = NotifyAsk()

    /** The app goes to the background and comes back, as with the home button; [redrawing] when Android only draws it again. */
    private fun leaveAndEnter(redrawing: Boolean = false) {
        ask.stopped(redrawing)
        ask.started()
        ask.resumed()
    }

    @Test
    fun `AC-NOT-008-04 AC-NOT-008-05 it is asked each time the user enters, and closing it lasts until the next one`() {
        assertFalse(ask.asking)
        ask.started(); ask.resumed()
        assertTrue(ask.asking)
        ask.close()
        assertFalse(ask.asking)
        leaveAndEnter()
        assertTrue(ask.asking)
    }

    @Test
    fun `AC-NOT-008-04 coming back from what the app itself opened is not entering, nor is a change of language or mode`() {
        ask.started(); ask.resumed(); ask.close()
        // The camera, or the photos of the phone.
        ask.opening()
        leaveAndEnter()
        assertFalse(ask.asking)
        leaveAndEnter(redrawing = true)
        assertFalse(ask.asking)
        // The next time they leave and come back it is.
        leaveAndEnter()
        assertTrue(ask.asking)
        // Something opened over the app without leaving it does not count for later either.
        ask.close()
        ask.opening(); ask.resumed()
        leaveAndEnter()
        assertTrue(ask.asking)
    }

    @Test
    fun `AC-NOT-008-09 when the user turns them on from the app one shows how they arrive, once`() {
        ask.started()
        assertFalse(ask.takeActivated(NotifyState()))
        ask.activating(refused = false)
        assertFalse(ask.asking)
        assertFalse(ask.takeActivated(NotifyState(allowed = false)))
        assertTrue(ask.takeActivated(NotifyState()))
        assertFalse(ask.takeActivated(NotifyState()))
        // Closed meanwhile, turning them on later in the phone shows nothing.
        ask.activating(refused = false)
        ask.close()
        assertFalse(ask.takeActivated(NotifyState()))
    }

    @Test
    fun `AC-NOT-008-07 of one kind silenced, one shows how it arrives only when that kind is on`() {
        val silenced = NotifyState(silenced = setOf(NoticeChannel.ALERTS))
        ask.activating(refused = false, only = NoticeChannel.ALERTS)
        assertFalse(ask.takeActivated(silenced))
        assertTrue(ask.takeActivated(NotifyState()))
        assertEquals(NoticeChannel.ALERTS, ask.channel)
        // Turning on the rest does not wait for the one the user silenced on purpose.
        ask.activating(refused = false)
        assertTrue(ask.takeActivated(silenced))
        assertEquals(null, ask.channel)
    }

    @Test
    fun `AC-NOT-008-02 the settings of the phone open only when it no longer asks`() {
        // The first time it asks: whatever the user answers, they saw the question.
        ask.activating(refused = false)
        assertFalse(ask.onlySettings(granted = true, refusedNow = false))
        assertFalse(ask.onlySettings(granted = false, refusedNow = true))
        // Refused for the second time: they saw it too.
        ask.activating(refused = true)
        assertFalse(ask.onlySettings(granted = false, refusedNow = false))
        // From then on the phone answers by itself.
        ask.activating(refused = false)
        assertTrue(ask.onlySettings(granted = false, refusedNow = false))
    }

    private fun dialog(language: String, calls: MutableList<String>) = compose.setContent {
        Localized(language) { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { NotifyAskDialog({ calls += "on" }, { calls += "close" }) } }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `AC-NOT-008-04 AC-NOT-008-05 the question says why and has a way to turn them on and one to close it`() {
        val calls = mutableListOf<String>()
        dialog("en", calls)
        compose.onNodeWithText("Turn on notifications").assertExists()
        tap("notify-ask-activate")
        tap("notify-ask-close")
        assertEquals(listOf("on", "close"), calls)
    }

    @Test
    fun `ADR-0013 the question speaks the language of the app`() {
        dialog("es", mutableListOf())
        compose.onNodeWithText("Activa las notificaciones").assertExists()
        compose.onNodeWithText("Activar").assertExists()
        compose.onNodeWithText("Cerrar").assertExists()
    }
}
