package com.yourfinanceapp.app.ui.components

import com.yourfinanceapp.app.R
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.money.NumberFormat
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** DEC-275: rates as banks publish them, with four decimals and with a dot or a comma. */
class RateInputTest {
    @Test
    fun `AC-ACC-011-05 a rate is typed with a dot or a comma in any number format, and keeps four decimals`() {
        for (format in NumberFormat.entries) for (typed in listOf("29.2230", "29,2230", "29.22304")) {
            val text = RateInput.clean(typed, format)
            assertEquals("29${format.decimal}2230", text)
            assertEquals(0, BigDecimal("29.223").compareTo(RateInput.value(text, format)))
            assertNull(RateInput.problem(text, format))
        }
    }

    @Test
    fun `BR-ACC-010 a rate still being typed is not wrong, and one out of range is`() {
        val format = NumberFormat.DOT_COMMA
        assertNull(RateInput.problem("", format))
        assertNull(RateInput.problem("2,", format))
        assertEquals(R.string.rate_malformed, RateInput.problem(",", format))
        assertEquals(R.string.rate_too_high, RateInput.problem("100,0001", format))
        assertEquals(R.string.rate_too_low, RateInput.problem("0,9999", format, BigDecimal.ONE))
    }

    @Test
    fun `BR-ACC-012 a rate is also said in the other way the bank gives it`() {
        val format = NumberFormat.DOT_COMMA
        assertEquals("29,22", RateInput.equivalent("2,1594", RateType.MV, format))
        assertEquals("2,1594", RateInput.equivalent("29,2230", RateType.EA, format))
        assertEquals("2", RateInput.equivalent("24", RateType.NAMV, format))
        assertEquals("0", RateInput.equivalent("0", RateType.EA, format))
        listOf(RateInput.equivalent("24", null, format), RateInput.equivalent("", RateType.EA, format), RateInput.equivalent("101", RateType.EA, format)).forEach(::assertNull)
    }

    @Test
    fun `AC-ACC-011-05 a stored rate is typed back without the zeros the server adds`() {
        assertEquals(listOf("24", "24,5", "2,1594", "0", "100"), listOf("24.0000", "24.5000", "2.1594", "0.0000", "100.0000").map { RateInput.text(BigDecimal(it), NumberFormat.DOT_COMMA) })
    }
}
