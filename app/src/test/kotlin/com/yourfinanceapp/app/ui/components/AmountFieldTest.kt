package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsNotEnabled
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.support.RouteTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/** The calculator that every amount of the app is typed on (FR-XCT-001). */
class AmountFieldTest : RouteTest() {
    private var value by mutableStateOf("")

    private fun field() = showRestorable { Column { AmountField(value, { value = it }, "Amount", Modifier.testTag("amount"), currency = "COP") } }

    private fun word(id: Int) = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(id)

    private fun keys(text: String) = text.forEach { tap("calc-$it") }

    @Test
    fun `FR-XCT-001 a sum is typed, its result is seen and only the result is kept, also after a restore`() {
        val restore = field()
        tap("amount")
        keys("1200+300")
        assertTrue(shown("= 1.500", substring = true))
        assertEquals("", value)
        restore()
        assertTrue(shown("= 1.500", substring = true))
        tap("amount-save")
        assertEquals("1500", value)
        closed("amount-keypad")
        assertTrue(shown("1.500"))
    }

    @Test
    fun `BR-XCT-001 what cannot be an amount is named while typing and cannot be saved`() {
        field()
        tap("amount")
        keys("5÷0")
        assertTrue(shown(word(R.string.amount_division_by_zero)))
        node("amount-save").assertIsNotEnabled()
        tap("calc-C")
        keys("5−9")
        assertTrue(shown(word(R.string.amount_negative)))
        node("amount-save").assertIsNotEnabled()
        tap("calc-C")
        keys("999999999+1")
        assertTrue(shown(word(R.string.amount_too_big)))
        node("amount-save").assertIsNotEnabled()
        tap("amount-cancel")
        closed("amount-keypad")
        assertEquals("", value)
    }

    @Test
    fun `FR-XCT-001 an emptied amount is saved empty, and cancelling keeps the one there was`() {
        value = "1500"
        field()
        tap("amount")
        tap("calc-C")
        tap("amount-cancel")
        assertEquals("1500", value)
        tap("amount")
        tap("calc-C")
        tap("amount-save")
        assertEquals("", value)
    }
}
