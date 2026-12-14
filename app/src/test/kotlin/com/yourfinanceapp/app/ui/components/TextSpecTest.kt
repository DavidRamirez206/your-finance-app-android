package com.yourfinanceapp.app.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** BR-XCT-004, BR-XCT-018 to BR-XCT-020: every field checks what is typed as the save would. */
@RunWith(RobolectricTestRunner::class)
class TextSpecTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `BR-XCT-019 a long paste is cut at the limit without splitting an emoji`() {
        val name = TextSpec.name()
        assertEquals(30, name.accept("a".repeat(5000)).length)
        val emojis = "😀".repeat(40)
        val kept = name.accept(emojis)
        assertEquals(30, kept.codePointCount(0, kept.length))
        assertEquals("😀".repeat(30), kept)
    }

    @Test
    fun `BR-XCT-020 a one-line name loses its line breaks and a note keeps them`() {
        assertEquals("Mercado del mes", TextSpec.name().accept("Mercado\ndel mes"))
        assertEquals("line 1\nline 2", TextSpec.note().accept("line 1\nline 2"))
    }

    @Test
    fun `BR-XCT-018 markup, an empty required name and numbers out of range are named`() {
        assertEquals(R.string.msg_rule_xct_018, TextSpec.name().problem("<script>")?.first)
        assertEquals(R.string.field_required, TextSpec.name().problem("   ")?.first)
        assertNull(TextSpec.person(required = false).problem(""))
        val term = TextSpec.number(3, 1..480)
        assertEquals("480", term.accept("48x0999"))
        assertEquals(R.string.field_between to 480, term.problem("999"))
        assertEquals(R.string.field_between to 480, term.problem("0"))
        assertNull(term.problem("12"))
        // A password keeps any character; only its length is limited.
        assertEquals("<a>", TextSpec.secret().accept("<a>"))
        assertNull(TextSpec.secret().problem("<a>"))
        assertEquals(64, TextSpec.secret().accept("x".repeat(500)).length)
    }

    @Test
    fun `BR-XCT-018 the field says what is wrong while typing, not before`() {
        compose.setContent { Localized("es") { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
            var value by remember { mutableStateOf("") }
            AppTextField(value, { value = it }, "Nombre", text = TextSpec.name())
        } } }
        compose.onNodeWithText("Obligatorio").assertDoesNotExist()
        compose.onNodeWithText("Nombre").performTextInput("<b>")
        compose.onNodeWithTag("field-message", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Nombre").performTextReplacement("")
        compose.onNodeWithText("Obligatorio", useUnmergedTree = true).assertExists()
    }
}
