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
    fun `UI-HOM-005 a card dragged past the middle of the next one swaps with it and stays under the finger`() {
        assertNull(reorderStep(visible, order, a, 100f, 20f))
        val (moved, correction) = reorderStep(visible, order, a, 330f, 20f)!!
        assertEquals(listOf(b, a, c), moved)
        assertEquals(-320f, correction)
    }

    @Test
    fun `UI-HOM-005 dragged up past the middle of the previous one it swaps upwards`() {
        val (moved, correction) = reorderStep(visible, order, c, -330f, 20f)!!
        assertEquals(listOf(a, c, b), moved)
        assertEquals(320f, correction)
        // The first card has nowhere higher to go.
        assertNull(reorderStep(visible, order, a, -500f, 20f))
    }

    @Test
    fun `UI-HOM-005 no second swap until the list shows the first one, so a card is never swapped back`() {
        // The order already has the card first, but the list still shows the old places.
        assertNull(reorderStep(visible, listOf(c, a, b), c, -330f, 20f))
    }
}

