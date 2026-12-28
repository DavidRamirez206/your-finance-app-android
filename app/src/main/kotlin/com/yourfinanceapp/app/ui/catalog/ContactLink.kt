package com.yourfinanceapp.app.ui.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.counterparties.domain.LinkResult
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** FR-CPT-005: a contact is one of the user's friends, or stops being it. */
@HiltViewModel
class ContactLinkViewModel @Inject constructor(db: AppDatabase, private val people: CounterpartyUseCases) : ViewModel() {
    val friends: StateFlow<List<FriendEntity>> = db.social().observeFriends().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val contacts: StateFlow<List<CounterpartyEntity>> = db.counterparties().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun link(contactId: String, friendUserId: String, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val r = people.link(contactId, friendUserId)
        done(ActionMessages.of(r), r !is LinkResult.Linked)
    }

    fun unlink(contactId: String, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val r = people.unlink(contactId)
        done(ActionMessages.of(Action.COUNTERPARTY_UNLINKED, r), r is RuleResult.Rejected)
    }
}

/** Links [contactId] to a friend or removes the link; nothing to show without friends. */
@Composable
fun ContactLink(contactId: String, unlinkable: Boolean = true, model: ContactLinkViewModel = viewModel()) {
    val friends by model.friends.collectAsState()
    val contacts by model.contacts.collectAsState()
    val notice = LocalNotice.current
    val contact = contacts.firstOrNull { it.id == contactId } ?: return
    var choosing by rememberSaveable { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var unlinking by rememberSaveable { mutableStateOf(false) }
    val linked = contact.linkedUsername
    if (linked == null && friends.isEmpty()) return
    Column(Modifier.fillMaxWidth().testTag("contact-link"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        if (linked != null) {
            Text("@$linked", style = MaterialTheme.typography.bodyMedium)
            if (unlinkable) SecondaryButton(stringResource(R.string.lnk_unlink), { unlinking = true }, Modifier.fillMaxWidth().testTag("contact-unlink"))
        } else {
            SecondaryButton(stringResource(R.string.lnk_contact), { choosing = true }, Modifier.fillMaxWidth().testTag("contact-link-choose"), icon = "nav_group_sharing")
            Text(stringResource(R.string.lnk_contact_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (choosing) SearchSheet(stringResource(R.string.lnk_contact), friends.map { SheetRow(it.userId, "${it.firstName} ${it.lastName}".trim(), "@${it.username}", "nav_profile") },
        onPick = { chosen = it; choosing = false }, onDismiss = { choosing = false }, tag = "contact-friends")
    chosen?.let { id ->
        ConfirmDialog(stringResource(R.string.lnk_contact_confirm), stringResource(R.string.lnk_contact_confirm_body, friends.firstOrNull { it.userId == id }?.let { "@${it.username}" }.orEmpty()),
            stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { chosen = null; model.link(contactId, id) { text, error -> notice.show(text, error) } }, onDismiss = { chosen = null })
    }
    if (unlinking) ConfirmDialog(stringResource(R.string.lnk_unlink_confirm), stringResource(R.string.lnk_unlink_body), stringResource(R.string.lnk_unlink), stringResource(R.string.action_cancel),
        onConfirm = { unlinking = false; model.unlink(contactId) { text, error -> notice.show(text, error) } }, onDismiss = { unlinking = false }, destructive = true)
}
