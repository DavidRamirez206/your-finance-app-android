package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.core.sync.UploadOnChange
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class UploadOnChangeTest {
    @Test
    fun `FR-XCT-012 each new change in the queue starts the upload, and its emptying starts nothing`() = runBlocking {
        var starts = 0
        // Opened with 2 waiting (the start-up sync handles those), then a change, the upload empties it, two more.
        UploadOnChange.watch(flowOf(2, 3, 2, 1, 0, 1, 2)) { starts++ }
        assertEquals(3, starts)
    }
}
