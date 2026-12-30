package com.yourfinanceapp.app.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.core.db.ProfileEntity
import com.yourfinanceapp.app.settings.domain.DeletionScope
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ProfileAndPrivacyTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val profile = ProfileEntity(userId = "u1", username = "ana", firstName = "Ana", lastName = "Ruiz", email = "ana@example.com", country = "CO", profileIcon = "avatar_fox", photoVersion = null)

    private fun content(language: String = "en", body: @Composable () -> Unit) = compose.setContent {
        Localized(language) { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() } }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private val actions = ProfileActions(
        onNames = { f, l -> calls += "names:$f $l" }, onUsername = { calls += "user:$it" }, onEmail = { calls += "email:$it" },
        onIcon = { calls += "icon:$it" }, onLanguage = { calls += "lang:$it" },
    )

    @Test
    fun `FR-AUT-008 FR-AUT-009 names, username and email are changed one at a time`() {
        content { ProfileScreen(profile, "en", actions) }
        compose.onNodeWithText("@ana").assertExists()
        compose.onNodeWithTag("profile-last").performTextClearance()
        compose.onNodeWithTag("profile-last").performTextInput("Gómez")
        tap("profile-save-names")
        tap("confirm-yes")
        compose.onNodeWithTag("profile-username").performTextInput("1")
        tap("profile-save-username")
        // AC-XCT-002-04: declined, the username stays.
        tap("confirm-no")
        tap("profile-save-username")
        tap("confirm-yes")
        compose.onNodeWithTag("profile-save-email").assertIsNotEnabled()
        assertEquals(listOf("names:Ana Gómez", "user:1ana"), calls)
    }

    @Test
    fun `FR-AUT-010 FR-AUT-011 AC-XCT-002-03 the icon is confirmed and the language applies at once`() {
        content { ProfileScreen(profile, "en", actions) }
        // 6.1: the circle opens the photo, its pencil the options, one of them the icons.
        tap("profile-avatar")
        tap("photo-viewer-back")
        compose.onNodeWithTag("photo-viewer").assertDoesNotExist()
        tap("profile-avatar")
        tap("photo-viewer-edit")
        tap("photo-option-icon")
        tap("avatar-avatar_owl")
        tap("confirm-yes")
        // AC-XCT-002-03: the language applies at once.
        tap("profile-language-es")
        tap("profile-language-en")
        assertEquals(listOf("icon:avatar_owl", "lang:es"), calls)
    }

    @Test
    fun `FR-SET-008 FR-SET-009 FR-SET-010 AC-XCT-002-04 optional emails are confirmed, and the two deletions`() {
        content("es") { PrivacyScreen(false, onOptOut = { calls += "optout:$it" }, onDelete = { calls += it.code }) }
        compose.onNodeWithText("Borrar todos mis datos").assertExists()
        tap("privacy-emails")
        tap("confirm-no")
        tap("privacy-emails")
        tap("confirm-yes")
        tap("privacy-delete-data")
        tap("privacy-delete-profile")
        assertEquals(listOf("optout:true", DeletionScope.DATA.code, DeletionScope.PROFILE.code), calls)
    }

    @Test
    fun `ADR-0025 deleting asks for the password before anything is sent`() {
        content { PasswordSheet(onConfirm = { calls += it }, onDismiss = {}) }
        compose.onNodeWithTag("password").performTextInput("s3cret-pass")
        // What is typed is seen only when it is asked for (NFR-SEC-005).
        fun typed() = compose.onNodeWithTag("password").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        assertEquals("•".repeat(11), typed())
        tap("show-password")
        assertEquals("s3cret-pass", typed())
        tap("password-confirm")
        assertEquals(listOf("s3cret-pass"), calls)
    }
}
