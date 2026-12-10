package com.yourfinanceapp.app.ui

import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.theme.darkFeminineIconColors
import com.yourfinanceapp.rules.settings.DarkIconColors
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeChoiceTest {
    private fun choice(mode: String, systemDark: Boolean, theme: String = "feminine", icons: String = "rose_honey") =
        ThemeChoice.from(theme, mode, whiteText = true, darkIconColors = icons, systemDark = systemDark, reduceMotion = false)

    @Test
    fun `BR-SET-009 automatic follows the phone, light and dark do not`() {
        assertEquals(listOf(false, true), listOf(false, true).map { choice("automatic", it).dark })
        assertEquals(listOf(false, false), listOf(false, true).map { choice("light", it).dark })
        assertEquals(listOf(true, true), listOf(false, true).map { choice("dark", it).dark })
        assertEquals(true, choice("sepia", systemDark = true).dark)
    }

    @Test
    fun `DEC-161 the preferences become the theme, unknown codes take the defaults`() {
        val feminine = choice("dark", false)
        assertEquals(listOf(true, true, DarkIconColors.ROSE_HONEY), listOf(feminine.feminine, feminine.whiteText, feminine.darkIconColors))
        assertEquals(false, choice("dark", false, theme = "neutral").feminine)
        assertEquals(DarkIconColors.ORCHID_LAVENDER, choice("dark", false, icons = "coral").darkIconColors)
        assertEquals("#f292d3" to "#bda8fc", darkFeminineIconColors(DarkIconColors.ORCHID_LAVENDER))
        assertEquals("#d79df0" to "#85cff3", darkFeminineIconColors(DarkIconColors.LILAC_HEAVEN))
        assertEquals("#f6a0c1" to "#fbc77c", darkFeminineIconColors(DarkIconColors.ROSE_HONEY))
    }
}
