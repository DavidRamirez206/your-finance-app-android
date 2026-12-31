package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.LocalNoticeHost
import com.yourfinanceapp.app.ui.common.NoticeHost
import kotlinx.coroutines.launch

/**
 * The only sheet of the app, so every one behaves the same: it opens whole, and the messages told while it is open
 * (BR-XCT-017) show over it. DEC-192: while [dirty] (something typed or chosen), closing it by the phone's back, a
 * touch outside or a drag down asks to discard first; otherwise it closes at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormSheet(onDismiss: () -> Unit, dirty: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val isDirty by rememberUpdatedState(dirty)
    var asking by rememberSaveable { mutableStateOf(false) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { value ->
        if (value == SheetValue.Hidden && isDirty) { asking = true; false } else true
    })
    val scope = rememberCoroutineScope()
    // The phone's back asks to close even when the state refused to hide, so what is typed is looked at here too.
    ModalBottomSheet({ if (isDirty) asking = true else onDismiss() }, sheetState = state) {
        Box {
            Column { content() }
            // The sheet is a window over the screen, where the message would stay hidden behind it.
            LocalNoticeHost.current?.let { NoticeHost(it, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().testTag("sheet-notice")) }
        }
        if (asking) {
            ConfirmDialog(stringResource(R.string.form_discard_title), stringResource(R.string.form_discard_body),
                stringResource(R.string.form_discard_confirm), stringResource(R.string.form_discard_keep),
                onConfirm = { asking = false; scope.launch { onDismiss() } }, onDismiss = { asking = false })
        }
    }
}

/** A [FormSheet] of the values the user types or chooses in it, all of them: any one that differs from how it opened is a change. */
@Composable
fun FormSheet(onDismiss: () -> Unit, holds: List<Any?>, content: @Composable ColumnScope.() -> Unit) {
    val now = holds.map { "$it" }
    val opened = rememberSaveable { ArrayList(now) }
    FormSheet(onDismiss, dirty = now != opened, content)
}
