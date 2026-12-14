package com.yourfinanceapp.app.ui

import com.yourfinanceapp.app.ui.theme.Ink
import com.yourfinanceapp.app.ui.theme.Palettes
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** DEC-160: the palettes and the text rule, exactly as the product owner's color pages compute them. */
class InkTest {
    @Test
    fun `DEC-160 both palettes are complete with their values`() {
        assertEquals(20, Palettes.NEUTRAL.size)
        assertEquals(20, Palettes.FEMININE.size)
        assertEquals("#d73337" to "#b9bec4", Palettes.NEUTRAL.first().hex to Palettes.NEUTRAL.last().hex)
        assertEquals("#fda19a" to "#c94f7c", Palettes.FEMININE.first().hex to Palettes.FEMININE.last().hex)
        assertEquals(40, (Palettes.NEUTRAL + Palettes.FEMININE).map { it.key }.toSet().size)
        assertEquals(Palettes.FEMININE, Palettes.of(feminine = true))
    }

    @Test
    fun `DEC-160 neutral text is white except on Arena and Plata, also where contrast is low`() {
        val black = Palettes.NEUTRAL.filter { !Ink.choose(it.hex, feminine = false, whiteTextOption = false).white }.map { it.key }
        assertEquals(listOf("sand", "silver"), black)
        // Amber, Yellow and Lime keep white text: contrast is reported, never a filter.
        assertTrue(Ink.report("#e7c100", feminine = false, whiteTextOption = false) < Ink.MIN_CONTRAST)
        assertTrue(Ink.choose("#e7c100", feminine = false, whiteTextOption = false).white)
    }

    @Test
    fun `DEC-160 feminine text follows luminance 0_30, and 0_60 with a soft shadow under White text`() {
        val white = Palettes.FEMININE.filter { Ink.choose(it.hex, true, false).white }.map { it.hex }
        assertEquals(listOf("#985593", "#c94f7c"), white)
        val boosted = Palettes.FEMININE.filter { Ink.choose(it.hex, true, true).white }.map { it.hex }
        assertEquals(
            listOf("#fda19a", "#ffb286", "#7bd9e3", "#85cff3", "#8cbaf7", "#9dabf7", "#bda8fc", "#d79df0", "#f292d3", "#f6a0c1", "#c39b81", "#bbc5d5", "#985593", "#c94f7c"),
            boosted,
        )
        assertTrue(Ink.choose("#c94f7c", true, true).shadow)
        assertEquals(false, Ink.choose("#c94f7c", true, false).shadow)
        // A color of the picker in the neutral theme follows luminance too.
        assertEquals(false, Ink.choose("#ffffff", false, false).white)
        assertEquals(true, Ink.choose("#123456", false, false).white)
    }

    @Test
    fun `DEC-160 luminance and contrast are those of WCAG`() {
        assertEquals(21.0, Ink.contrast("#ffffff", "#000000"), 1e-9)
        assertEquals(1.0, Ink.luminance("#FFFFFF"), 1e-9)
        assertFailsWith<IllegalArgumentException> { Ink.parse("#12345") }
        assertFailsWith<IllegalArgumentException> { Ink.parse("#12345z") }
    }
}
