package com.yourfinanceapp.app.ui.transactions

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.Labels
import com.yourfinanceapp.app.ui.common.colorOf
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.rules.counterparty.CounterpartyKind

/*
 * UI-XCT-012: what a movement, a planned payment and a debt ask for is chosen in the same way in the three: the same
 * lists, said in the same way, and what is missing is created from the list itself.
 */

fun contactIcon(kind: CounterpartyKind?): String = if (kind == null || kind == CounterpartyKind.PERSON) "nav_profile" else "acc_type_checking"

fun contactKind(kind: CounterpartyKind): Int = when (kind) {
    CounterpartyKind.PERSON -> R.string.cpt_person
    CounterpartyKind.COMPANY -> R.string.cpt_company
    CounterpartyKind.BANK -> R.string.cpt_bank
}

/**
 * Who pays or is paid (BR-CPT-002), each one with what it is. The one chosen shows even when it was kept only for this
 * time (DEC-182), so it can be taken away. [onNew] opens the sheet that creates one.
 */
@Composable
fun ContactPicker(title: String, contacts: List<NamedOption>, selected: String?, selectedName: String?, onPick: (String) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit, tag: String, newTag: String, newText: Int = R.string.cpt_new_title) {
    val unsaved = selected?.takeIf { id -> contacts.none { it.id == id } }?.let { NamedOption(it, selectedName ?: return@let null) }
    SearchSheet(
        title,
        (listOfNotNull(unsaved) + contacts).map { SheetRow(it.id, it.name, it.kind?.let { k -> stringResource(contactKind(k)) }.orEmpty(), contactIcon(it.kind), selected = it.id == selected) },
        onPick = onPick, onDismiss = onDismiss, tag = tag, empty = stringResource(R.string.cpt_empty_body),
        footer = { SecondaryButton(stringResource(newText), onNew, Modifier.fillMaxWidth().testTag(newTag), icon = "act_add") },
    )
}

/** One of [accounts], each with its type and what it can pay now; [onNew] creates the one that is missing. */
@Composable
fun AccountPicker(title: String, accounts: List<AccountOption>, selected: String?, onPick: (String) -> Unit, onNew: (() -> Unit)? = null, onDismiss: () -> Unit, tag: String, newTag: String = "account-new", empty: Int = R.string.trx_no_other_account) = SearchSheet(
    title,
    accounts.map { a ->
        SheetRow(
            a.id, a.name, "${stringResource(Labels.accountType(a.type))} · ${LocalDisplay.current.shown(a.payableMinor, a.currency)}" + if (a.joint) " · ${stringResource(R.string.acc_joint)}" else "", Labels.accountIcon(a.type.code),
            colorOf(a.color, MaterialTheme.colorScheme.secondaryContainer), inkOn(a.color.takeIf { it.length == 7 } ?: "#888888").color, selected = a.id == selected,
        )
    },
    onPick = onPick, onDismiss = onDismiss, tag = tag, empty = stringResource(empty),
    footer = onNew?.let { { SecondaryButton(stringResource(R.string.acc_new_title), it, Modifier.fillMaxWidth().testTag(newTag), icon = "act_add") } },
)
