package com.yourfinanceapp.app.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.auth.SignOutResult
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
class SignOutDialogsTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private var asking by mutableStateOf(true)
    private var answer: ((SignOutResult) -> Unit)? = null

    private fun show() = compose.setContent {
        AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            if (asking) SignOutDialogs(
                signOut = { confirmed, done -> calls += "leave $confirmed"; answer = done },
                onDone = { asking = false; calls += "done" }, onDismiss = { asking = false; calls += "stays" }, onSeeChanges = { asking = false; calls += "changes" },
            )
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun answers(result: SignOutResult) {
        compose.runOnUiThread { answer!!(result) }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { @Suppress("DEPRECATION") ShadowDialog.getShownDialogs().last { it.isShowing }.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun `FR-AUT-006 with nothing to upload one question is enough, and nothing can be touched meanwhile`() {
        show()
        compose.onNodeWithText("Your data stays in your account").assertExists()
        tap("confirm-yes")
        compose.onNodeWithTag("signing-out").assertExists()
        back()
        compose.onNodeWithTag("signing-out").assertExists()
        answers(SignOutResult.SignedOut)
        assertEquals(listOf("leave false", "done"), calls)
        compose.onNodeWithTag("signing-out").assertDoesNotExist()
    }

    @Test
    fun `FR-AUT-006 saying no, or going back, leaves the session open`() {
        show()
        tap("confirm-no")
        asking = true
        compose.waitForIdle()
        back()
        assertEquals(listOf("stays", "stays"), calls)
    }

    @Test
    fun `AC-AUT-006-02 with changes still to upload it asks again before losing them`() {
        show()
        tap("confirm-yes")
        answers(SignOutResult.ConfirmLoss(2))
        compose.onNodeWithText("Unsent changes will be lost").assertExists()
        tap("confirm-yes")
        answers(SignOutResult.SignedOut)
        assertEquals(listOf("leave false", "leave true", "done"), calls)
    }

    @Test
    fun `BR-XCT-005 the changes can be looked at first, and going back only cancels`() {
        show()
        tap("confirm-yes")
        answers(SignOutResult.ConfirmLoss(2))
        compose.onNodeWithText("Changes to upload").assertExists()
        tap("confirm-no")
        assertEquals("changes", calls.last())
        asking = true
        compose.waitForIdle()
        tap("confirm-yes")
        answers(SignOutResult.ConfirmLoss(2))
        back()
        assertEquals("stays", calls.last())
    }
}
