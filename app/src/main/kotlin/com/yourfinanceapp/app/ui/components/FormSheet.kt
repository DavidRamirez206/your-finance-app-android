package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.yourfinanceapp.app.R
import kotlinx.coroutines.launch

/**
 * DEC-192: a sheet that holds a form. While [dirty] (something typed or chosen), closing it by the
 * phone's back, a touch outside or a drag down asks to discard first; otherwise it closes at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormSheet(onDismiss: () -> Unit, dirty: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val isDirty by rememberUpdatedState(dirty)
    var asking by remember { mutableStateOf(false) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { value ->
        if (value == SheetValue.Hidden && isDirty) { asking = true; false } else true
    })
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismiss, sheetState = state) {
        content()
        if (asking) {
            ConfirmDialog(stringResource(R.string.form_discard_title), stringResource(R.string.form_discard_body),
                stringResource(R.string.form_discard_confirm), stringResource(R.string.form_discard_keep),
                onConfirm = { asking = false; scope.launch { onDismiss() } }, onDismiss = { asking = false })
        }
    }
}
