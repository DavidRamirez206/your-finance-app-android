package com.yourfinanceapp.app.ui.catalog

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.category.Categories
import com.yourfinanceapp.rules.icon.IconCatalog
import com.yourfinanceapp.rules.text.Search

/** A category being created or edited (FR-CAT-002 to FR-CAT-004, FR-CAT-009); a subcategory serves for what its category does. */
class CategoryForm(
    val id: String? = null,
    val parentId: String? = null,
    type: String = "expense",
    val isDefault: Boolean = false,
    both: Boolean = false,
) {
    var name by mutableStateOf("")
    var nature by mutableStateOf("none")
    var icon by mutableStateOf(NEW_ICON)

    /** BR-CAT-011: income, expense or both. */
    var type by mutableStateOf(type)
        private set
    var both by mutableStateOf(both)
        private set

    fun serveFor(only: String) { type = only; both = false }
    fun serveForBoth() { both = true }

    /** A default category keeps its name, given by the app in each language (BR-CAT-007). */
    fun nameOrNull(): String? = if (isDefault) null else name

    fun action(): Action = if (id == null) Action.CATEGORY_CREATED else Action.CATEGORY_UPDATED

    companion object {
        const val NEW_ICON = "cat_other_other"
        fun of(item: CategoryItem) = CategoryForm(item.id, item.parentId, item.type, item.isDefault, item.both).apply { name = item.name; nature = item.nature; icon = item.icon }
    }
}

val NATURES = listOf("none" to R.string.nature_none, "must" to R.string.nature_must, "need" to R.string.nature_need, "want" to R.string.nature_want)

fun natureLabel(code: String): Int = NATURES.firstOrNull { it.first == code }?.second ?: R.string.nature_none

/** BR-CAT-011: what a category serves for. */
private fun servesLabel(type: String, both: Boolean): Int = when { both -> R.string.cat_both; type == "income" -> R.string.trx_income; else -> R.string.trx_expense }

// ---------------------------------------------------------------- list

/** Categories that serve for one type, each with its subcategories under it; hidden ones are marked, never left out. */
@Composable
fun CategoriesScreen(items: List<CategoryItem>?, onOpen: (String) -> Unit, onNew: (String) -> Unit) {
    var type by rememberSaveable { mutableStateOf("expense") }
    var query by rememberSaveable { mutableStateOf("") }
    val all = items.orEmpty().filter { Categories.serves(type, it.type, it.both) }
    val parents = all.filter { it.parentId == null }
    val shown = remember(all, query) {
        if (Search.fragments(query).isEmpty()) parents.flatMap { p -> listOf(p) + all.filter { it.parentId == p.id } }
        else Search.filter(all, query) { listOf(it.name) }
    }
    Box(Modifier.fillMaxSize().testTag("categories")) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            item(key = "types") {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    AppChip(stringResource(R.string.trx_expense), type == "expense", { type = "expense" }, Modifier.testTag("categories-expense"))
                    AppChip(stringResource(R.string.trx_income), type == "income", { type = "income" }, Modifier.testTag("categories-income"))
                }
            }
            item(key = "search") {
                AppTextField(query, { query = it }, stringResource(R.string.entry_search), Modifier.fillMaxWidth().testTag("categories-search"), icon = "act_search", text = com.yourfinanceapp.app.ui.components.TextSpec.query())
            }
            if (items != null && shown.isEmpty()) item(key = "none") { Text(stringResource(R.string.search_none), Modifier.padding(Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(shown, key = { it.id }) { c -> CategoryRow(c, Modifier.animateItem()) { onOpen(c.id) } }
        }
        FloatingActionButton({ onNew(type) }, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(Spacing.l).testTag("categories-new"),
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
            AppIcon("act_add", stringResource(R.string.cat_new_title), tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
private fun CategoryRow(c: CategoryItem, modifier: Modifier, onClick: () -> Unit) {
    val sub = c.parentId != null
    AppCard(modifier.fillMaxWidth().padding(start = if (sub) Spacing.xl else 0.dp).testTag("category-${c.id}"), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(c.icon, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, Modifier.size(if (sub) 36.dp else 44.dp))
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(c.name, style = if (sub) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge, fontWeight = if (sub) null else FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (c.visible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                val about = listOfNotNull(R.string.cat_both.takeIf { c.both && !sub }, natureLabel(c.nature).takeIf { c.nature != "none" }).map { stringResource(it) }
                if (about.isNotEmpty()) Text(about.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!c.visible) AppIcon("act_hide", stringResource(R.string.cat_hidden), Modifier.testTag("category-hidden-${c.id}"), size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- detail (UI-CAT-002)

class CategoryDetailActions(
    val onEdit: () -> Unit = {},
    val onVisible: (Boolean) -> Unit = {},
    val onOpen: (String) -> Unit = {},
    val onNewSubcategory: () -> Unit = {},
    val onDelete: () -> Unit = {},
)

/** Name, nature and the "Show" switch; its subcategories, each opening the same detail. */
@Composable
fun CategoryDetailScreen(category: CategoryItem?, children: List<CategoryItem>, actions: CategoryDetailActions) {
    if (category == null) return
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("category-detail"),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        AppCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(category.icon, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, Modifier.size(56.dp))
                Spacer(Modifier.width(Spacing.m))
                Column(Modifier.weight(1f)) {
                    Text(category.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(servesLabel(category.type, category.both)) + " · " + stringResource(natureLabel(category.nature)),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // DEC-176: a default category is never edited nor deleted; it can be hidden and take subcategories.
                if (!category.isDefault) IconButton(actions.onEdit, Modifier.testTag("category-edit")) { AppIcon("act_edit", stringResource(R.string.action_edit)) }
            }
            if (category.isDefault) Text(stringResource(R.string.cat_default_fixed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("category-default-note"))
            SwitchRow(stringResource(R.string.cat_show), category.visible, actions.onVisible, Modifier.testTag("category-show"), description = stringResource(R.string.cat_show_hint))
        }
        if (category.parentId == null) {
            AppCard(Modifier.fillMaxWidth().testTag("category-children")) {
                Text(stringResource(R.string.cat_subcategories), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (children.isEmpty()) Text(stringResource(R.string.cat_no_subcategories), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                children.forEach { c -> CategoryRow(c, Modifier) { actions.onOpen(c.id) } }
                SecondaryButton(stringResource(R.string.cat_new_subcategory), actions.onNewSubcategory, Modifier.fillMaxWidth().testTag("category-new-sub"), icon = "act_add")
            }
        }
        if (!category.isDefault) SecondaryButton(stringResource(R.string.cat_delete), actions.onDelete, Modifier.fillMaxWidth().testTag("category-delete"), icon = "act_delete")
        Spacer(Modifier.navigationBarsPadding())
    }
}

// ---------------------------------------------------------------- form

/** Name, what it serves for and nature (fixed for a default category), and the icon, chosen by theme (FR-CAT-009). */
@Composable
fun EditCategoryScreen(form: CategoryForm, parentName: String?, onSave: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("edit-category"),
        verticalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        AppCard(Modifier.fillMaxWidth()) { CategoryFields(form, parentName) }
        PrimaryButton(stringResource(R.string.action_save), onSave, Modifier.fillMaxWidth().testTag("cat-save"), icon = "act_save")
        Spacer(Modifier.navigationBarsPadding())
    }
}

/** What a category is made of, the same wherever one is created or edited; [nature] is left out for an income created while recording it. */
@Composable
fun CategoryFields(form: CategoryForm, parentName: String?, nature: Boolean = true) {
    var choosingIcon by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(form.icon, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, Modifier.size(56.dp))
            Spacer(Modifier.width(Spacing.m))
            SecondaryButton(stringResource(R.string.cat_choose_icon), { choosingIcon = true }, Modifier.weight(1f).testTag("cat-icon"), icon = "act_icon_choice")
        }
        if (form.isDefault) {
            Text(form.name, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.cat_default_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            AppTextField(form.name, { form.name = it }, stringResource(R.string.acc_name), Modifier.fillMaxWidth().testTag("cat-name"), hint = stringResource(R.string.cat_name_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.name())
        }
        if (form.isDefault || form.parentId != null) {
            Text(stringResource(servesLabel(form.type, form.both)) + (parentName?.let { " · ${stringResource(R.string.cat_under, it)}" } ?: ""),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("cat-serves-fixed"))
        } else {
            Text(stringResource(R.string.cat_serves), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                AppChip(stringResource(R.string.trx_expense), !form.both && form.type == "expense", { form.serveFor("expense") }, Modifier.testTag("cat-serves-expense"))
                AppChip(stringResource(R.string.trx_income), !form.both && form.type == "income", { form.serveFor("income") }, Modifier.testTag("cat-serves-income"))
                AppChip(stringResource(R.string.cat_serves_both), form.both, form::serveForBoth, Modifier.testTag("cat-serves-both"))
            }
            Text(stringResource(R.string.cat_serves_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (nature) {
            Text(stringResource(R.string.cat_nature), style = MaterialTheme.typography.labelLarge)
            Text(stringResource(R.string.cat_nature_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                NATURES.forEach { (code, label) -> AppChip(stringResource(label), form.nature == code, { if (!form.isDefault) form.nature = code }, Modifier.testTag("cat-nature-$code")) }
            }
        }
    }
    if (choosingIcon) IconPickerSheet(form.icon, onPick = { form.icon = it; choosingIcon = false }, onDismiss = { choosingIcon = false })
}

/** BR-CAT-010: the category icons, by theme, in the catalog's order. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IconPickerSheet(selected: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val keep = keepLanguage()
    FormSheet(onDismiss) {
        keep {
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l).testTag("icon-picker")) {
                Text(stringResource(R.string.cat_choose_icon), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(Spacing.s))
                LazyVerticalGrid(GridCells.Adaptive(56.dp), Modifier.fillMaxWidth().height(480.dp).testTag("icon-grid"), contentPadding = PaddingValues(bottom = Spacing.xl),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    IconCatalog.categoryThemes.forEach { (theme, keys) ->
                        item(key = "theme-$theme", span = { GridItemSpan(maxLineSpan) }) {
                            Text(stringResource(iconTheme(theme)), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Spacing.s))
                        }
                        itemsIndexed(keys, key = { _, key -> key }) { i, key ->
                            val on = key == selected
                            // NFR-A11Y-001: an icon has no text, so it is told apart by its theme and its place in it.
                            val named = stringResource(R.string.icon_named, stringResource(iconTheme(theme)), i + 1)
                            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                                IconButton({ onPick(key) }, Modifier.size(52.dp).semantics { contentDescription = named; this.selected = on }.testTag("icon-$key")) {
                                    IconBadge(key, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                        if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun iconTheme(theme: String): Int = when (theme) {
    "food" -> R.string.icon_theme_food; "shopping" -> R.string.icon_theme_shopping; "home" -> R.string.icon_theme_home
    "transport" -> R.string.icon_theme_transport; "vehicle" -> R.string.icon_theme_vehicle; "health" -> R.string.icon_theme_health
    "leisure" -> R.string.icon_theme_leisure; "education" -> R.string.icon_theme_education; "communication" -> R.string.icon_theme_communication
    "finance" -> R.string.icon_theme_finance; "family" -> R.string.icon_theme_family; "travel" -> R.string.icon_theme_travel
    "religion" -> R.string.icon_theme_religion; "income" -> R.string.icon_theme_income; else -> R.string.icon_theme_other
}

// ---------------------------------------------------------------- routes

@Composable
fun CategoriesRoute(model: CategoriesViewModel = viewModel()) {
    val items by model.items.collectAsState()
    val navigator = LocalNavigator.current
    CategoriesScreen(items, onOpen = { navigator.open(Route.CategoryDetail(it)) }, onNew = { navigator.open(Route.EditCategory(type = it)) })
}

@Composable
fun CategoryDetailRoute(categoryId: String, model: CategoriesViewModel = viewModel()) {
    val items by model.items.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    val category = items?.firstOrNull { it.id == categoryId }
    var deleting by rememberSaveable { mutableStateOf(false) }
    // A deleted category (here or on another device) leaves its detail.
    val gone = items != null && category == null
    LaunchedEffect(gone) { if (gone) navigator.back() }
    CategoryDetailScreen(category, items.orEmpty().filter { it.parentId == categoryId }, CategoryDetailActions(
        onEdit = { navigator.open(Route.EditCategory(categoryId)) },
        onVisible = { on -> model.setVisible(categoryId, on) { notice.show(it.text, it.error) } },
        onOpen = { navigator.open(Route.CategoryDetail(it)) },
        onNewSubcategory = { navigator.open(Route.EditCategory(parentId = categoryId)) },
        onDelete = { model.checkDelete(categoryId) { refused -> if (refused != null) notice.show(refused.text, true) else deleting = true } },
    ))
    if (deleting) {
        ConfirmDialog(stringResource(R.string.cat_confirm_delete), stringResource(R.string.cat_confirm_delete_body), stringResource(R.string.cat_delete), stringResource(R.string.action_cancel),
            onConfirm = { deleting = false; model.delete(categoryId) { notice.show(it.text, it.error) } }, onDismiss = { deleting = false }, destructive = true)
    }
}

@Composable
fun EditCategoryRoute(categoryId: String?, parentId: String?, type: String?, model: CategoriesViewModel = viewModel()) {
    val items by model.items.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    val loaded = items ?: return
    val parent = (parentId ?: loaded.firstOrNull { it.id == categoryId }?.parentId)?.let { p -> loaded.firstOrNull { it.id == p } }
    val form = com.yourfinanceapp.app.ui.common.rememberForm(loaded.isNotEmpty()) {
        loaded.firstOrNull { it.id == categoryId }?.let(CategoryForm::of) ?: CategoryForm(parentId = parentId, type = parent?.type ?: type ?: "expense", both = parent?.both == true)
    }
    com.yourfinanceapp.app.ui.shell.GuardBack(form)
    var confirming by rememberSaveable { mutableStateOf(false) }
    EditCategoryScreen(form, parent?.name, onSave = { model.check(form) { refused -> if (refused != null) notice.show(refused.text, true) else confirming = true } })
    if (confirming) {
        ConfirmDialog(stringResource(if (form.id == null) R.string.cat_confirm_new else R.string.acc_confirm_edit), stringResource(R.string.cat_confirm_body),
            stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirming = false; model.save(form) { r -> notice.show(r.text, r.error); if (r.done) navigator.back() } }, onDismiss = { confirming = false })
    }
}

/** Kept for empty catalogs: nothing to list yet. */
@Composable
internal fun NothingYet(icon: String, title: Int, body: Int, action: (@Composable () -> Unit)? = null) =
    EmptyState(icon, stringResource(title), stringResource(body), action = action)
