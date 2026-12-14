package com.yourfinanceapp.app.ui.components

import androidx.compose.ui.text.AnnotatedString
import com.yourfinanceapp.rules.money.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Test

/** BR-XCT-002: amounts show their thousands separators while typed; what is stored never has them. */
class AmountGroupingTest {
    @Test
    fun `BR-XCT-002 thousands appear as the amount grows, in the user's format`() {
        assertEquals("1.234.567", AmountGrouping.group("1234567", NumberFormat.DOT_COMMA))
        assertEquals("1,234,567.5", AmountGrouping.group("1234567.5", NumberFormat.COMMA_DOT))
        assertEquals("123", AmountGrouping.group("123", NumberFormat.DOT_COMMA))
        // Decimals are never grouped; each number of an expression is grouped on its own.
        assertEquals("1.000,12345", AmountGrouping.group("1000,12345", NumberFormat.DOT_COMMA))
        assertEquals("1.500+20.000", AmountGrouping.group("1500+20000", NumberFormat.DOT_COMMA))
        assertEquals("", AmountGrouping.group("", NumberFormat.DOT_COMMA))
    }

    @Test
    fun `BR-XCT-002 a separator typed by the user is not stored, and the cursor keeps its place`() {
        assertEquals("1234567", AmountGrouping.clean("1.234.567", NumberFormat.DOT_COMMA))
        val shown = AmountGrouping.transformation(NumberFormat.DOT_COMMA).filter(AnnotatedString("12345"))
        assertEquals("12.345", shown.text.text)
        assertEquals(6, shown.offsetMapping.originalToTransformed(5))
        assertEquals(3, shown.offsetMapping.originalToTransformed(2))
        assertEquals(2, shown.offsetMapping.transformedToOriginal(3))
        assertEquals(5, shown.offsetMapping.transformedToOriginal(6))
    }
}
