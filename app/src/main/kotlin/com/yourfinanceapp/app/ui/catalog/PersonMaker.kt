package com.yourfinanceapp.app.ui.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.SaveContactDialog
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.counterparty.CounterpartyKind
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

/** What [NewPerson] needs: the person is checked before the question, and [create] gives back its id. */
interface PersonMaker {
    fun check(draft: PersonDraft, ok: () -> Unit)

    /** [saved] keeps the person among the contacts; otherwise it serves only this time (DEC-182). */
    fun create(draft: PersonDraft, saved: Boolean, onCreated: (String) -> Unit)
}

/**
 * Registers a person from the form that needs one, the same in every form (UI-CPT-001). The sheet stays under the
 * question: declining it, or a refusal, loses nothing typed.
 */
@Composable
fun NewPerson(maker: PersonMaker, /** A debt with a bank has its own form. */ banks: Boolean = true, /** Only people split an expense. */ onlyPeople: Boolean = false, onCreated: (String) -> Unit, onClose: () -> Unit) {
    var asking by rememberSaveable(stateSaver = PersonDraft.saver) { mutableStateOf<PersonDraft?>(null) }
    PersonSheet(PersonDraft(null, "", ""), onSave = { d -> maker.check(d) { asking = d } }, onDelete = null, onDismiss = onClose,
        kinds = if (onlyPeople) listOf(CounterpartyKind.PERSON) else CounterpartyKind.entries.filter { banks || it != CounterpartyKind.BANK })
    asking?.let { d ->
        fun create(saved: Boolean) { asking = null; maker.create(d, saved) { id -> onClose(); onCreated(id) } }
        SaveContactDialog(stringResource(R.string.contact_save_title, "${d.first} ${d.last}".trim()), stringResource(R.string.contact_save_body),
            onSave = { create(true) }, onOnlyOnce = { create(false) }, onCancel = { asking = null })
    }
}

/** Creates a person from any form that asks for one. */
@HiltViewModel
class NewPersonViewModel @Inject constructor(private val people: CounterpartyUseCases) : ViewModel() {
    /** What is wrong with the names, or null when the person can be created. */
    fun check(draft: PersonDraft): Int? = people.check(draft.first, draft.last, draft.kind).let { r -> if (r is RuleResult.Rejected) ActionMessages.of(Action.COUNTERPARTY_CREATED, r) else null }

    fun create(draft: PersonDraft, saved: Boolean, done: (text: Int, id: String?) -> Unit) = viewModelScope.launch {
        val r = people.create(draft.first, draft.last, saved = saved, kind = draft.kind)
        done(ActionMessages.of(Action.COUNTERPARTY_CREATED, r), (r as? RuleResult.Ok)?.value)
    }
}

/** The [PersonMaker] of a screen: what is wrong or that it was created is told as anywhere else. */
@Composable
fun rememberPersonMaker(model: NewPersonViewModel = viewModel()): PersonMaker {
    val notice = LocalNotice.current
    return remember(model, notice) {
        object : PersonMaker {
            override fun check(draft: PersonDraft, ok: () -> Unit) { val refused = model.check(draft); if (refused != null) notice.show(refused, true) else ok() }
            override fun create(draft: PersonDraft, saved: Boolean, onCreated: (String) -> Unit) { model.create(draft, saved) { text, id -> notice.show(text, id == null); id?.let(onCreated) } }
        }
    }
}
