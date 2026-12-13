package com.yourfinanceapp.app.ui.home

import androidx.compose.foundation.lazy.LazyListItemInfo
import com.yourfinanceapp.rules.home.CardKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReorderStepTest {
    private class Item(override val key: Any, override val offset: Int, override val size: Int, override val index: Int) : LazyListItemInfo {
        override val contentType: Any? = null
    }

    private val a = CardKind.CASH_FLOW
    private val b = CardKind.BALANCE_TREND
    private val c = CardKind.SPENDING_BY_CATEGORY
    private val order = listOf(a, b, c)
    // Three cards of 300 px with a gap of 20 px.
    private val visible = listOf(Item(a.code, 0, 300, 0), Item(b.code, 320, 300, 1), Item(c.code, 640, 300, 2))

    @Test
    fun `UI-HOM-005 a card whose middle passes the middle of the next one moves after it`() {
        assertNull(reorderTo(visible, order, a, 150f + 100f))
        assertEquals(listOf(b, a, c), reorderTo(visible, order, a, 150f + 330f))
    }

    @Test
    fun `UI-HOM-005 dragged up past the middle of the previous one it moves before it`() {
        assertEquals(listOf(a, c, b), reorderTo(visible, order, c, 790f - 330f))
        // The first card has nowhere higher to go.
        assertNull(reorderTo(visible, order, a, -500f))
    }

    @Test
    fun `UI-HOM-005 no second move until the list shows the first one, so a card is never moved back`() {
        assertNull(reorderTo(visible, listOf(c, a, b), c, 790f - 330f))
    }
}
