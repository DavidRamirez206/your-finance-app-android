package com.yourfinanceapp.app.ui.transactions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.catalog.NewCategory
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.text.Search

/**
 * UI-CAT-001: "Most frequent", then "All categories", with a search. A category with subcategories opens a
 * second level to pick it or one of them; a search lists every match with its path. A missing one is created here,
 * with the name already typed, and stays chosen (FR-CAT-007).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryPickerSheet(
    options: TransactionOptions, type: TransactionType, selected: String?, onPick: (String) -> Unit, onDismiss: () -> Unit,
    /** Several categories at once (a budget): each pick adds or removes one and the sheet stays open. */
    chosen: Collection<String>? = null,
) {
    fun on(id: String) = chosen?.contains(id) ?: (selected == id)
    var query by rememberSaveable { mutableStateOf("") }
    var parent by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    val offered = remember(options, type) { options.categories.filter { it.serves(type) } }
    val byId = remember(offered) { offered.associateBy { it.id } }
    val keep = keepLanguage()
    FormSheet(onDismiss) {
        keep {
            // The phone's back goes to the list above first, as the arrow does.
            androidx.activity.compose.BackHandler(enabled = parent != null) { parent = null }
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l).testTag("category-picker"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (parent != null) IconButton({ parent = null }, Modifier.testTag("category-picker-back")) { AppIcon("act_back", stringResource(R.string.action_back)) }
                    Text(parent?.let { byId[it]?.name } ?: stringResource(R.string.trx_category), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
                if (parent == null) Text(stringResource(if (type == TransactionType.INCOME) R.string.cat_pick_income_hint else R.string.cat_pick_expense_hint),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (parent == null) AppTextField(query, { query = it }, stringResource(R.string.entry_search), Modifier.fillMaxWidth().testTag("category-search"), icon = "act_search", text = com.yourfinanceapp.app.ui.components.TextSpec.query())
                LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 520.dp).testTag("category-list"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    val level = parent
                    when {
                        level != null -> {
                            val p = byId[level]
                            if (p != null) item(key = "self") { Line(p, p.name, on(p.id), hasChildren = false, tag = "pick-${p.id}") { onPick(p.id) } }
                            items(offered.filter { it.parentId == level }, key = { it.id }) { c -> Line(c, c.name, on(c.id), false, "pick-${c.id}") { onPick(c.id) } }
                        }
                        Search.fragments(query).isNotEmpty() -> {
                            val found = Search.filter(offered, query) { listOf(it.path) }
                            if (found.isEmpty()) item(key = "none") { Text(stringResource(R.string.search_none), Modifier.padding(Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            items(found, key = { it.id }) { c -> Line(c, c.path, on(c.id), false, "pick-${c.id}") { onPick(c.id) } }
                        }
                        else -> {
                            val frequent = options.frequent[type].orEmpty().mapNotNull(byId::get)
                            if (frequent.isNotEmpty()) {
                                item(key = "h-frequent") { Header(R.string.cat_most_frequent) }
                                items(frequent, key = { "f-" + it.id }) { c -> Line(c, c.path, on(c.id), false, "frequent-${c.id}") { onPick(c.id) } }
                            }
                            item(key = "h-all") { Header(R.string.cat_all) }
                            items(offered.filter { it.parentId == null }, key = { it.id }) { c ->
                                val children = offered.any { it.parentId == c.id }
                                Line(c, c.name, on(c.id), children, "pick-${c.id}") { if (children) parent = c.id else onPick(c.id) }
                            }
                        }
                    }
                }
                SecondaryButton(stringResource(if (parent == null) R.string.cat_new_title else R.string.cat_new_subcategory), { creating = true },
                    Modifier.fillMaxWidth().padding(bottom = Spacing.xl).testTag("category-new"), icon = "act_add")
            }
        }
    }
    if (creating) NewCategory(type, parent?.let(byId::get), typed = query.trim(), onCreated = onPick, onClose = { creating = false })
}

@Composable
private fun Header(text: Int) =
    Text(stringResource(text), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Spacing.s))

@Composable
private fun Line(c: CategoryOption, title: String, selected: Boolean, hasChildren: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick).padding(Spacing.s).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(c.icon, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, Modifier.size(40.dp))
        Spacer(Modifier.width(Spacing.m))
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (hasChildren) AppIcon("act_expand", null, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
