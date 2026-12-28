package com.yourfinanceapp.app.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.sync.OnlineState
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.theme.Spacing

/**
 * DEC-140: what happens with the last change of a shared thing, over every screen: on its way, or not saved
 * with the choice of sending it again or giving it up. Nothing shows while there is nothing to tell.
 */
@Composable
fun OnlineBanner(state: OnlineState, onRetry: () -> Unit, onGiveUp: () -> Unit) {
    var discarding by rememberSaveable { mutableStateOf(false) }
    when (state) {
        OnlineState.Idle -> Unit
        OnlineState.Sending -> Column(Modifier.fillMaxWidth().testTag("online-sending")) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(R.string.msg_sending), Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OnlineState.NotSaved -> Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("online-not-saved"),
        ) {
            Text(stringResource(R.string.online_not_saved), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End)) {
                QuietButton(stringResource(R.string.online_discard), { discarding = true }, Modifier.testTag("online-discard"))
                QuietButton(stringResource(R.string.online_retry), onRetry, Modifier.testTag("online-retry"))
            }
        }
    }
    if (discarding) ConfirmDialog(
        stringResource(R.string.online_discard_title), stringResource(R.string.online_discard_body), stringResource(R.string.online_discard), stringResource(R.string.action_cancel),
        onConfirm = { discarding = false; onGiveUp() }, onDismiss = { discarding = false }, destructive = true,
    )
}
