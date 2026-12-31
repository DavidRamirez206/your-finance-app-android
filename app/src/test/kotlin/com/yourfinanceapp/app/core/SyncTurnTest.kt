package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.sync.SyncTurn
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncTurnTest {
    private val turn = SyncTurn()

    @Test
    fun `FR-XCT-012 what asks while nothing runs starts one`() {
        assertFalse(turn.ask())
        assertFalse(turn.ask(), "one that waits for the connection is started again at once")
    }

    @Test
    fun `FR-XCT-012 what asks while one runs does not cut it, and one more follows`() {
        turn.begin()
        assertTrue(turn.ask())
        assertTrue(turn.ask())
        assertTrue(turn.end(), "a single one follows, whoever many asked")
        turn.begin()
        assertFalse(turn.end())
    }

    @Test
    fun `FR-XCT-012 what was asked before one begins is in it`() {
        turn.ask()
        turn.begin()
        assertFalse(turn.end())
    }

    @Test
    fun `FR-XCT-012 what asks before the one under way has read anything is in it, and what asks later is not`() {
        turn.begin()
        assertTrue(turn.ask(), "the start of the app asks twice while the database opens")
        turn.covers()
        assertFalse(turn.end())
        turn.begin()
        turn.covers()
        assertTrue(turn.ask())
        assertTrue(turn.end())
    }

    @Test
    fun `FR-XCT-012 with two of them overlapping, the last one that ends starts the next`() {
        turn.begin()
        turn.begin()
        assertTrue(turn.ask())
        assertFalse(turn.end())
        assertTrue(turn.end())
        assertFalse(turn.ask())
    }
}
