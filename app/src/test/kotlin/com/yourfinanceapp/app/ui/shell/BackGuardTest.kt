package com.yourfinanceapp.app.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackGuardTest {
    private class Inner { var day by mutableStateOf(1) }
    private class Form {
        var name by mutableStateOf("")
        val tags = mutableStateListOf<String>()
        val inner = Inner()
    }

    @Test
    fun `BR-XCT-010 leaving asks only when something was typed after the form loaded`() {
        val guard = BackGuard()
        val form = Form()
        guard.watch(form)
        // Loaded before the first touch: not typed by the user.
        form.name = "Rent"
        assertFalse(guard.dirty())
        guard.touched()
        assertFalse(guard.dirty())
        form.tags.add("home")
        assertTrue(guard.dirty())
        form.tags.clear()
        assertFalse(guard.dirty())
        form.inner.day = 5
        assertTrue(guard.dirty())
        // Another screen: nothing to ask.
        guard.release(form)
        assertFalse(guard.dirty())
    }
}
