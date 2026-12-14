package com.yourfinanceapp.app.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import com.yourfinanceapp.app.core.db.CurrencyEntity
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.text.Search
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CurrencyRowsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `FR-CUR-002 every currency is offered by code and name in the app language, and searched by either`() {
        val all = listOf(
            CurrencyEntity("COP", "$", "Colombian peso", "Peso colombiano", hasRates = true, owned = true, isLocal = true),
            CurrencyEntity("USD", "US$", "US dollar", "Dólar estadounidense", hasRates = true, owned = false, isLocal = false),
        )
        var rows = emptyList<SheetRow>()
        compose.setContent {
            Localized("es") { CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", "es")) { rows = currencyRows(all, "COP") } }
        }
        compose.waitForIdle()
        assertEquals(listOf("COP · Peso colombiano", "USD · Dólar estadounidense"), rows.map { it.title })
        assertEquals("Aún no está en tus monedas", rows[1].detail)
        assertEquals(listOf("USD"), Search.filter(rows, "dolar") { listOf(it.title, it.detail) }.map { it.key })
    }
}
