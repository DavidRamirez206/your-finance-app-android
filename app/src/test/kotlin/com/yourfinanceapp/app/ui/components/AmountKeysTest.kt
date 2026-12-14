package com.yourfinanceapp.app.ui.components

import org.junit.Assert.assertFalse
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.money.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** FR-XCT-001: every amount is typed on the calculator keys. */
class AmountKeysTest {
    private val f = NumberFormat.DOT_COMMA
    private fun type(keys: List<String>, start: String = "") = keys.fold(start) { text, key -> AmountKeys.press(text, key, f) }

    @Test
    fun `FR-XCT-001 an expression is typed, deleted, cleared and resolved`() {
        assertEquals("1500+200", type(listOf("1", "5", "0", "0", "+", "2", "0", "0")))
        assertEquals("1500+20", type(listOf(AmountKeys.DELETE), "1500+200"))
        assertEquals("", type(listOf(AmountKeys.CLEAR), "1500+200"))
        assertEquals("1700,00", type(listOf(AmountKeys.EQUALS), "1500+200"))
        assertEquals(RuleResult.ok(3_400_00L), AmountKeys.evaluate("(1500+200)×2", f))
    }

    @Test
    fun `FR-XCT-001 zero is a valid amount here, an unfinished expression is not`() {
        assertEquals(RuleResult.ok(0L), AmountKeys.evaluate("0", f))
        assertTrue(AmountKeys.evaluate("15+", f) is RuleResult.Rejected)
        assertEquals("12500,50", AmountKeys.plain(1_250_050, f))
    }

    @Test
    fun `BR-XCT-001 keys that would make an amount invalid are not taken`() {
        val f = com.yourfinanceapp.rules.money.NumberFormat.COMMA_DOT
        fun typed(keys: String) = keys.fold("") { acc, k -> AmountKeys.type(acc, k.toString(), f) }
        assertEquals("2.00", typed("2.000000"))
        assertEquals("2.5", typed("2..5"))
        assertEquals("999999999", typed("9999999999"))
        assertEquals("0.5", typed(".5"))
        assertEquals("5", typed("05"))
        assertEquals("2×3", typed("2+×3"))
        assertEquals("−2", typed("−2"))
        assertEquals("2", typed("+2"))
        assertEquals("(2+3)", typed("(2+3))"))
        assertEquals("1.25+3.50", typed("1.255+3.509"))
        // The comma is the decimal separator of the other format.
        assertEquals("2,00", "2,000".fold("") { acc, k -> AmountKeys.type(acc, k.toString(), com.yourfinanceapp.rules.money.NumberFormat.DOT_COMMA) })
        assertTrue(AmountKeys.accepts("1500.25", f))
        assertFalse(AmountKeys.accepts("1500.255", f))
    }
}

