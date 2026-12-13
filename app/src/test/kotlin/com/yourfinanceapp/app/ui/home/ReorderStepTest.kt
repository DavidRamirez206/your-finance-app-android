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
    // A fixed card, then three cards of 300 px with a gap of 20 px, then the last button.
    private val fixed = Item("fixed", -320, 300, 0)
    private val visible = listOf(fixed, Item(a.code, 0, 300, 1), Item(b.code, 320, 300, 2), Item(c.code, 640, 300, 3), Item("add-cards", 960, 60, 4))

    @Test
    fun `UI-HOM-005 going down the bottom edge passing the middle of the next one moves the card after it`() {
        assertNull(reorderTo(visible, order, a, 100f, 300, goingUp = false, firstCard = 1))
        assertEquals(listOf(b, a, c), reorderTo(visible, order, a, 200f, 300, goingUp = false, firstCard = 1))
    }

    @Test
    fun `UI-HOM-005 going up the top edge decides, even for a card much taller than its neighbours`() {
        assertEquals(listOf(a, c, b), reorderTo(visible, order, c, 460f, 900, goingUp = true, firstCard = 1))
        // Passing two middles at once moves it two places.
        assertEquals(listOf(c, a, b), reorderTo(visible, order, c, 100f, 900, goingUp = true, firstCard = 1))
        // The first card has nowhere higher to go.
        assertNull(reorderTo(visible, order, a, -500f, 300, goingUp = true, firstCard = 1))
    }

    @Test
    fun `UI-HOM-005 over the fixed cards with no other card in view, the card goes first`() {
        val top = listOf(Item("fixed", 0, 2000, 0))
        assertEquals(listOf(c, a, b), reorderTo(top, order, c, -500f, 900, goingUp = true, firstCard = 1))
    }

    @Test
    fun `UI-HOM-005 over the last button with no other card in view, the card goes last`() {
        val bottom = listOf(Item("add-cards", 100, 60, 4))
        assertEquals(listOf(b, c, a), reorderTo(bottom, order, a, 0f, 300, goingUp = false, firstCard = 1))
    }

    @Test
    fun `UI-HOM-005 recomputed before the list catches up, the order stays the same`() {
        // c moved before b; the layout still shows the old places.
        assertNull(reorderTo(visible, listOf(a, c, b), c, 460f, 900, goingUp = true, firstCard = 1))
    }
}
