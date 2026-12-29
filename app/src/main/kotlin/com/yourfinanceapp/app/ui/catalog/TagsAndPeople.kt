package com.yourfinanceapp.app.ui.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.TagEntity
import com.yourfinanceapp.app.ui.accounts.safeHex
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.colorOf
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ColorPicker
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.contactIcon
import com.yourfinanceapp.app.ui.transactions.contactKind
import com.yourfinanceapp.rules.counterparty.CounterpartyKind

/** A searchable list with a "+" to create: the shape of the tags and people screens (UI-TAG-001, UI-CPT-001). */
@Composable
private fun <T> CatalogList(
    tag: String, query: String, onQuery: (String) -> Unit, items: List<T>?, key: (T) -> String, empty: Pair<Int, Int>, newLabel: Int, onNew: () -> Unit,
    row: @Composable (T, Modifier) -> Unit,
) {
    Box(Modifier.fillMaxSize().testTag(tag)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            item(key = "search") { AppTextField(query, onQuery, stringResource(R.string.entry_search), Modifier.fillMaxWidth().testTag("$tag-search"), icon = "act_search", text = com.yourfinanceapp.app.ui.components.TextSpec.query()) }
            if (items != null && items.isEmpty()) {
                item(key = "empty") {
                    if (query.isBlank()) NothingYet("act_tag", empty.first, empty.second)
                    else Text(stringResource(R.string.search_none), Modifier.padding(Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(items.orEmpty(), key = key) { row(it, Modifier.animateItem()) }
        }
        FloatingActionButton(onNew, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(Spacing.l).testTag("$tag-new"),
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
            AppIcon("act_add", stringResource(newLabel), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

/** The fields of a sheet that creates or edits, with save and, when editing, delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditSheet(title: Int, tag: String, onSave: () -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit, dirty: Boolean = false, fields: @Composable () -> Unit) {
    val keep = keepLanguage()
    com.yourfinanceapp.app.ui.components.FormSheet(onDismiss, dirty) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag(tag),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                fields()
                PrimaryButton(stringResource(R.string.action_save), onSave, Modifier.fillMaxWidth().testTag("$tag-save"), icon = "act_save")
                if (onDelete != null) SecondaryButton(stringResource(R.string.action_delete), onDelete, Modifier.fillMaxWidth().testTag("$tag-delete"), icon = "act_delete")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}

// ---------------------------------------------------------------- tags

/** The color a new tag starts with. */
const val NEW_TAG_COLOR = "#1565c0"

/** A tag being created ([id] null) or edited: name and color (FR-TAG-001, FR-TAG-003). */
data class TagDraft(val id: String?, val name: String, val color: String) {
    companion object {
        /** Kept as plain texts, so the tag being written is still there when Android restores the app. */
        val saver = listSaver<TagDraft?, String?>({ d -> if (d == null) emptyList() else listOf(d.id, d.name, d.color) }, { TagDraft(it[0], it[1].orEmpty(), it[2].orEmpty()) })
    }
}

@Composable
fun TagsScreen(tags: List<TagEntity>?, query: String, onQuery: (String) -> Unit, onEdit: (TagDraft) -> Unit) {
    CatalogList("tags", query, onQuery, tags, { it.id }, R.string.tag_empty_title to R.string.tag_empty_body, R.string.tag_new_title, { onEdit(TagDraft(null, "", NEW_TAG_COLOR)) }) { t, modifier ->
        val color = colorOf(t.color, MaterialTheme.colorScheme.primary)
        AppCard(modifier.fillMaxWidth().testTag("tag-${t.id}"), onClick = { onEdit(TagDraft(t.id, t.name, t.color)) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(CircleShape).background(color).padding(horizontal = Spacing.m, vertical = Spacing.xs)) {
                    Text(t.name, style = MaterialTheme.typography.labelLarge.merge(inkOn(safeHex(t.color))), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun TagSheet(draft: TagDraft, onSave: (TagDraft) -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(draft.name) }
    var color by rememberSaveable { mutableStateOf(draft.color) }
    EditSheet(if (draft.id == null) R.string.tag_new_title else R.string.tag_edit_title, "tag-sheet", { onSave(draft.copy(name = name, color = color)) }, onDelete, onDismiss, dirty = name != draft.name || color != draft.color) {
        AppTextField(name, { name = it }, stringResource(R.string.acc_name), Modifier.fillMaxWidth().testTag("tag-name"), hint = stringResource(R.string.tag_name_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.name())
        Text(stringResource(R.string.acc_color), style = MaterialTheme.typography.labelLarge)
        ColorPicker(color, { color = it }, name.ifBlank { stringResource(R.string.acc_name) })
    }
}

/**
 * BR-XCT-010, AC-XCT-002-01: the tag sheet stays open, with what was typed, while the user confirms; declining
 * goes back to it and nothing is created.
 */
@Composable
fun TagEditor(draft: TagDraft, check: (TagDraft, () -> Unit) -> Unit, save: (TagDraft) -> Unit, onDelete: (() -> Unit)?, onClose: () -> Unit) {
    var confirming by rememberSaveable(stateSaver = TagDraft.saver) { mutableStateOf<TagDraft?>(null) }
    TagSheet(draft, onSave = { changed -> check(changed) { confirming = changed } }, onDelete = onDelete, onDismiss = onClose)
    confirming?.let { d ->
        ConfirmDialog(stringResource(if (d.id == null) R.string.tag_confirm_new else R.string.acc_confirm_edit), stringResource(R.string.tag_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; save(d) }, onDismiss = { confirming = null })
    }
}

@Composable
fun TagsRoute(model: TagsViewModel = viewModel()) {
    val tags by model.items.collectAsState()
    val query by model.query.collectAsState()
    val notice = LocalNotice.current
    var editing by rememberSaveable(stateSaver = TagDraft.saver) { mutableStateOf<TagDraft?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    TagsScreen(tags, query, { model.query.value = it }, onEdit = { editing = it })
    editing?.let { d ->
        TagEditor(d,
            check = { changed, ok -> model.check(changed.id, changed.name, changed.color) { refused -> if (refused != null) notice.show(refused.text, true) else ok() } },
            save = { changed -> model.save(changed.id, changed.name, changed.color) { notice.show(it.text, it.error); if (!it.error) editing = null } },
            onDelete = d.id?.let { id -> { model.checkDelete(id) { refused -> if (refused != null) notice.show(refused.text, true) else deleting = id } } },
            onClose = { editing = null })
    }
    deleting?.let { id ->
        ConfirmDialog(stringResource(R.string.tag_confirm_delete), stringResource(R.string.tag_confirm_delete_body), stringResource(R.string.action_delete), stringResource(R.string.action_cancel),
            onConfirm = { deleting = null; model.delete(id) { notice.show(it.text, it.error); if (!it.error) editing = null } }, onDismiss = { deleting = null }, destructive = true)
    }
}

// ---------------------------------------------------------------- people

/** A counterparty being registered ([id] null) or renamed (FR-CPT-001, FR-CPT-003). */
data class PersonDraft(val id: String?, val first: String, val last: String, /** BR-CPT-001: a company has only a name. */ val kind: CounterpartyKind = CounterpartyKind.PERSON, /** A friend of the user, who is a person. */ val linked: Boolean = false) {
    companion object {
        /** Kept as plain texts, so the contact being written is still there when Android restores the app. */
        val saver = listSaver<PersonDraft?, String?>(
            { d -> if (d == null) emptyList() else listOf(d.id, d.first, d.last, d.kind.code, d.linked.toString()) },
            { PersonDraft(it[0], it[1].orEmpty(), it[2].orEmpty(), CounterpartyKind.ofOrNull(it[3]) ?: CounterpartyKind.PERSON, it[4].toBoolean()) },
        )
    }
}

fun fullName(p: CounterpartyEntity): String = listOf(p.firstName, p.lastName).filter(String::isNotBlank).joinToString(" ")

@Composable
fun PeopleScreen(people: List<CounterpartyEntity>?, query: String, onQuery: (String) -> Unit, onEdit: (PersonDraft) -> Unit) {
    CatalogList("people", query, onQuery, people, { it.id }, R.string.cpt_empty_title to R.string.cpt_empty_body, R.string.cpt_new_title, { onEdit(PersonDraft(null, "", "")) }) { p, modifier ->
        AppCard(modifier.fillMaxWidth().testTag("person-${p.id}"), onClick = { onEdit(PersonDraft(p.id, p.firstName, p.lastName, CounterpartyKind.ofOrNull(p.kind) ?: CounterpartyKind.PERSON, linked = p.linkedUsername != null)) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(contactIcon(CounterpartyKind.ofOrNull(p.kind)), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, Modifier.size(40.dp))
                Spacer(Modifier.width(Spacing.m))
                Column(Modifier.weight(1f)) {
                    Text(fullName(p), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (p.linkedUsername == null) Text(stringResource(contactKind(CounterpartyKind.ofOrNull(p.kind) ?: CounterpartyKind.PERSON)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    p.linkedUsername?.let { Text("@$it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

/** [kinds] are the ones offered for a new contact; a saved bank stays one, and a friend is a person (BR-CPT-001). */
@Composable
fun PersonSheet(draft: PersonDraft, onSave: (PersonDraft) -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit, kinds: List<CounterpartyKind> = CounterpartyKind.entries, link: @Composable () -> Unit = {}) {
    var first by rememberSaveable { mutableStateOf(draft.first) }
    var last by rememberSaveable { mutableStateOf(draft.last) }
    var kind by rememberSaveable { mutableStateOf(draft.kind) }
    val person = kind == CounterpartyKind.PERSON
    fun filled() = draft.copy(first = first, last = if (person) last else "", kind = kind)
    val offered = when {
        draft.linked || draft.id != null && draft.kind == CounterpartyKind.BANK -> emptyList()
        draft.id != null -> kinds - CounterpartyKind.BANK
        else -> kinds
    }
    EditSheet(if (draft.id == null) R.string.cpt_new_sheet else R.string.cpt_edit_title, "person-sheet", { onSave(filled()) }, onDelete, onDismiss, dirty = filled() != draft) {
        if (offered.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            offered.forEach { k -> AppChip(stringResource(contactKind(k)), kind == k, { kind = k }, Modifier.testTag("person-kind-${k.code}")) }
        }
        AppTextField(first, { first = it }, stringResource(when (kind) { CounterpartyKind.PERSON -> R.string.cpt_first_name; CounterpartyKind.COMPANY -> R.string.cpt_company_name; CounterpartyKind.BANK -> R.string.cpt_bank_name }),
            Modifier.fillMaxWidth().testTag("person-first"), text = com.yourfinanceapp.app.ui.components.TextSpec.person(required = true))
        if (person) AppTextField(last, { last = it }, stringResource(R.string.cpt_last_name), Modifier.fillMaxWidth().testTag("person-last"), text = com.yourfinanceapp.app.ui.components.TextSpec.person(required = false))
        if (person) link()
    }
}

@Composable
fun PeopleRoute(model: PeopleViewModel = viewModel()) {
    val people by model.items.collectAsState()
    val query by model.query.collectAsState()
    val notice = LocalNotice.current
    var editing by rememberSaveable(stateSaver = PersonDraft.saver) { mutableStateOf<PersonDraft?>(null) }
    var confirming by rememberSaveable(stateSaver = PersonDraft.saver) { mutableStateOf<PersonDraft?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    PeopleScreen(people, query, { model.query.value = it }, onEdit = { editing = it })
    editing?.let { d ->
        PersonSheet(d, onSave = { changed -> val refused = model.check(changed); if (refused != null) notice.show(refused.text, true) else confirming = changed },
            onDelete = d.id?.let { id -> { model.checkDelete(id) { refused -> if (refused != null) notice.show(refused.text, true) else deleting = id } } }, onDismiss = { editing = null },
            link = { if (com.yourfinanceapp.app.core.Features.social) d.id?.let { ContactLink(it) } })
    }
    confirming?.let { d ->
        ConfirmDialog(stringResource(if (d.id == null) R.string.cpt_confirm_new else R.string.acc_confirm_edit), stringResource(R.string.cpt_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = null; model.save(d) { notice.show(it.text, it.error); if (!it.error) editing = null } }, onDismiss = { confirming = null })
    }
    deleting?.let { id ->
        ConfirmDialog(stringResource(R.string.cpt_confirm_delete), stringResource(R.string.cpt_confirm_delete_body), stringResource(R.string.action_delete), stringResource(R.string.action_cancel),
            onConfirm = { deleting = null; model.delete(id) { notice.show(it.text, it.error); if (!it.error) editing = null } }, onDismiss = { deleting = null }, destructive = true)
    }
}
