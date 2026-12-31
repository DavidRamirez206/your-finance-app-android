package com.yourfinanceapp.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/** What comes in less than this is not worth a word: a loading state that is seen and gone is only a flash. */
const val LATE_MS = 400L

/** DEC-322: whether what is awaited since [key] changed has taken long enough to say that it is on its way. */
@Composable
fun late(key: Any?): Boolean {
    var late by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) { delay(LATE_MS); late = true }
    return late
}
