package com.yourfinanceapp.app.ui.common

import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.shell.Localized
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the app tells is in its language, whichever it has while the message is seen. */
@RunWith(RobolectricTestRunner::class)
class NoticeHostTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val state = SnackbarHostState()
    private var language by mutableStateOf("es")
    private var answer: SnackbarResult? = null

    private fun tell(visuals: NoticeVisuals) {
        compose.setContent { Localized(language) { NoticeHost(state) } }
        CoroutineScope(Dispatchers.Main).launch { answer = state.showSnackbar(visuals) }
        compose.waitForIdle()
    }

    @Test
    fun `BR-XCT-017 the message of a change of language is in the new one`() {
        compose.mainClock.autoAdvance = false
        tell(NoticeVisuals(compose.activity.resources, R.string.msg_done_set_saved))
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Ajuste guardado").assertExists()
        language = "en"
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("Setting saved").assertExists()
        compose.onNodeWithText("Ajuste guardado").assertDoesNotExist()
    }

    @Test
    fun `BR-XCT-010 what can be taken back says so in the language of the app, with what fills the message`() {
        compose.mainClock.autoAdvance = false
        tell(NoticeVisuals(compose.activity.resources, R.string.home_percent, listOf("40"), R.string.action_undo, SnackbarDuration.Long))
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("40 %").assertExists()
        compose.onNodeWithText("Deshacer").performClick()
        compose.mainClock.advanceTimeBy(300)
        assertEquals(SnackbarResult.ActionPerformed, answer)
    }
}
