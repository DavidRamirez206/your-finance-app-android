package com.yourfinanceapp.app.support

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement

/** Types [hour] and [minute] on the clock that is open; its morning or afternoon stays as it was. */
fun ComposeTestRule.typeTime(hour: String, minute: String) {
    onNodeWithTag("time-mode", useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
    waitForIdle()
    listOf(hour, minute).forEachIndexed { i, digits ->
        onAllNodes(hasSetTextAction() and hasAnyAncestor(hasTestTag("time-input")), useUnmergedTree = true)[i].performTextReplacement(digits)
        waitForIdle()
    }
}
