package com.yourfinanceapp.app.ui.components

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
}
