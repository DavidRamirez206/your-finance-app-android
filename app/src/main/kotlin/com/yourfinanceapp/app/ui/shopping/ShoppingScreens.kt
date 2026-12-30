package com.yourfinanceapp.app.ui.shopping

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.ShoppingItemEntity
import com.yourfinanceapp.app.core.db.ShoppingListEntity
import com.yourfinanceapp.app.shopping.domain.ItemInput
import com.yourfinanceapp.app.shopping.domain.ShoppingUseCases
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.TextSpec
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.shopping.ListRole
import com.yourfinanceapp.rules.shopping.ListTotals
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A list as the screens show it, with its totals (FR-SHP-001, FR-SHP-005). */
data class ListSummary(val list: ShoppingListEntity, val items: Int, val pending: Int)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ShoppingViewModel @Inject constructor(private val db: AppDatabase, private val shopping: ShoppingUseCases) : ViewModel() {
    val lists: StateFlow<List<ShoppingListEntity>?> = shopping.observeLists().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val currencies: StateFlow<List<String>> = db.currencies().observeOwned().map { list -> list.map { it.code } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val opened = MutableStateFlow<String?>(null)
    val list: StateFlow<ShoppingListEntity?> = opened.flatMapLatest { id -> if (id == null) flowOf(null) else shopping.observeList(id) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val items: StateFlow<List<ShoppingItemEntity>> = opened.flatMapLatest { id -> if (id == null) flowOf(emptyList()) else shopping.observeItems(id) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val totals: StateFlow<ListTotals> = opened.flatMapLatest { id -> if (id == null) flowOf(ListTotals(0, 0)) else shopping.observeTotals(id) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ListTotals(0, 0))
    private val _role = MutableStateFlow(ListRole.OWNER)
    val role: StateFlow<ListRole> = _role

    fun open(id: String) { opened.value = id }

    init {
        // BR-SHR-004: the list may pass to the user while it is open.
        viewModelScope.launch { list.collect { l -> if (l != null) _role.value = shopping.role(l.id) } }
    }

    private fun report(done: Int, r: RuleResult<*>, show: (Int, Boolean) -> Unit) =
        show(if (r is RuleResult.Ok) done else (r as RuleResult.Rejected).let { UserMessages.refusal(it.violation.ruleId, it.violation.detail) }, r is RuleResult.Rejected)

    fun checkSave(id: String?, name: String, description: String?, currency: String?, icon: String?, answer: (Int?) -> Unit) = viewModelScope.launch {
        val r = if (id == null) shopping.checkCreate(name, description, currency, icon = icon) else shopping.checkUpdate(id, name, description, currency, icon)
        answer((r as? RuleResult.Rejected)?.let { UserMessages.refusal(it.violation.ruleId, it.violation.detail) })
    }

    fun save(id: String?, name: String, description: String?, currency: String?, icon: String?, show: (Int, Boolean) -> Unit, done: (String?) -> Unit = {}) = viewModelScope.launch {
        val r = if (id == null) shopping.create(name, description, currency, icon = icon) else shopping.update(id, name, description, currency, icon)
        report(if (id == null) R.string.shp_created else R.string.shp_updated, r, show)
        done((r as? RuleResult.Ok)?.value)
    }

    fun delete(id: String, show: (Int, Boolean) -> Unit, done: () -> Unit) = viewModelScope.launch {
        val r = shopping.delete(id); report(R.string.shp_deleted, r, show); if (r is RuleResult.Ok) done()
    }

    fun addItem(listId: String, name: String, priceMinor: Long, quantity: Int, show: (Int, Boolean) -> Unit, done: (added: Boolean) -> Unit) = viewModelScope.launch {
        val r = shopping.addItem(listId, ItemInput(name.trim(), priceMinor, quantity = quantity))
        if (r is RuleResult.Rejected) report(0, r, show)
        done(r is RuleResult.Ok)
    }

    fun check(itemId: String, bought: Boolean, show: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val r = shopping.check(itemId, bought); if (r is RuleResult.Rejected) report(0, r, show)
    }

    fun checkAll(listId: String, bought: Boolean, show: (Int, Boolean) -> Unit) = viewModelScope.launch {
        report(if (bought) R.string.shp_all_checked else R.string.shp_all_unchecked, shopping.checkAll(listId, bought), show)
    }

    fun updateItem(itemId: String, name: String, priceMinor: Long, quantity: Int, show: (Int, Boolean) -> Unit) = viewModelScope.launch {
        report(R.string.shp_item_saved, shopping.updateItem(itemId, name.trim(), priceMinor, quantity), show)
    }

    fun removeItem(itemId: String, show: (Int, Boolean) -> Unit) = viewModelScope.launch {
        report(R.string.shp_item_removed, shopping.removeItem(itemId), show)
    }
}

/** FR-SHP-001: every list, its currency and description, with a way to create one. */
@Composable
fun ShoppingListsScreen(lists: List<ShoppingListEntity>, onOpen: (String) -> Unit, onNew: () -> Unit) {
    Box(Modifier.fillMaxSize().testTag("shopping-lists")) {
        if (lists.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(Spacing.l), verticalArrangement = Arrangement.Center) {
                EmptyState("nav_shopping_lists", stringResource(R.string.shp_empty_title), stringResource(R.string.shp_empty_body)) {
                    PrimaryButton(stringResource(R.string.shp_new), onNew, Modifier.testTag("shopping-empty-new"), icon = "act_add")
                }
            }
        } else {
            var query by rememberSaveable { mutableStateOf("") }
            val shown = remember(lists, query) { com.yourfinanceapp.rules.text.Search.filter(lists, query) { listOf(it.name, it.description) } }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Spacing.l, end = Spacing.l, top = Spacing.s, bottom = 96.dpx()), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                // DEC-203: the lists are searched by name and description.
                item(key = "search") {
                    AppTextField(query, { query = it }, stringResource(R.string.entry_search), Modifier.fillMaxWidth().testTag("shopping-search"), icon = "act_search", text = TextSpec.query())
                }
                if (shown.isEmpty()) item(key = "none") { Text(stringResource(R.string.search_none), Modifier.padding(Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(shown, key = { it.id }) { l ->
                    AppCard(Modifier.fillMaxWidth().testTag("shopping-list-${l.id}"), onClick = { onOpen(l.id) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            com.yourfinanceapp.app.ui.components.IconBadge(l.icon ?: "nav_shopping_lists", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                            Spacer(Modifier.width(Spacing.m))
                            Column(Modifier.weight(1f)) {
                                Text(l.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                l.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                            Text(l.currency, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            FloatingActionButton(onNew, Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(Spacing.l).testTag("shopping-new"),
                containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
                AppIcon("act_add", stringResource(R.string.shp_new), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

private fun Int.dpx() = androidx.compose.ui.unit.Dp(this.toFloat())

/** FR-SHP-002 to FR-SHP-005: the items, what is left to buy, adding, checking, editing and removing them. */
@Composable
fun ShoppingListScreen(
    list: ShoppingListEntity, items: List<ShoppingItemEntity>, totals: ListTotals, role: ListRole,
    onAdd: (String, Long, Int, done: (added: Boolean) -> Unit) -> Unit, onCheck: (ShoppingItemEntity, Boolean) -> Unit, onEditItem: (ShoppingItemEntity) -> Unit,
    onEditList: () -> Unit, onDeleteList: () -> Unit, onCheckAll: (Boolean) -> Unit = {}, onRecord: () -> Unit = {}, people: @Composable () -> Unit = {},
) {
    val display = LocalDisplay.current
    var name by rememberSaveable { mutableStateOf("") }
    var price by rememberSaveable { mutableStateOf("") }
    var quantity by rememberSaveable { mutableStateOf("1") }
    // On a shared list the server answers first; meanwhile it cannot be added twice.
    var adding by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().imePadding().testTag("shopping-list"), contentPadding = PaddingValues(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        item {
            AppCard(Modifier.fillMaxWidth()) {
                Text(list.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                list.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Row {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.shp_total), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(display.shown(totals.totalMinor, list.currency), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("shopping-total"))
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text(stringResource(R.string.shp_remaining), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(display.shown(totals.remainingMinor, list.currency), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("shopping-remaining"))
                    }
                }
                // FR-SHP-010: what is already bought becomes the expense of whoever paid it.
                val bought = totals.toRecordMinor
                if (bought > 0) {
                    PrimaryButton(stringResource(R.string.shp_record, display.shown(bought, list.currency)), onRecord, Modifier.fillMaxWidth().testTag("shopping-record"), icon = "act_add")
                    Text(stringResource(R.string.shp_record_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (items.any { it.recorded }) Text(stringResource(R.string.shp_recorded_all), Modifier.testTag("shopping-recorded-all"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (role == ListRole.OWNER) Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    SecondaryButton(stringResource(R.string.action_edit), onEditList, Modifier.weight(1f).testTag("shopping-edit"), icon = "act_edit")
                    SecondaryButton(stringResource(R.string.shp_delete), onDeleteList, Modifier.weight(1f).testTag("shopping-delete"), icon = "act_delete")
                }
            }
        }
        item { people() }
        if (role != ListRole.NONE) item {
            AppCard(Modifier.fillMaxWidth().testTag("shopping-add-card")) {
                AppTextField(name, { name = it }, stringResource(R.string.shp_item_name), Modifier.fillMaxWidth().testTag("shopping-item-name"), text = TextSpec.name(), hint = stringResource(R.string.shp_item_name_hint))
                AmountField(price, { price = it }, "${stringResource(R.string.shp_item_price)} (${list.currency})", Modifier.fillMaxWidth().testTag("shopping-item-price"), hint = stringResource(R.string.shp_item_price_hint))
                QuantityField(quantity, { quantity = it }, "shopping-item-quantity")
                PrimaryButton(stringResource(R.string.shp_add_item), {
                    adding = true
                    // What was typed leaves only when the item is on the list.
                    onAdd(name, parseMinor(display.format, price) ?: 0, quantity.toIntOrNull() ?: 1) { added -> adding = false; if (added) { name = ""; price = ""; quantity = "1" } }
                }, Modifier.fillMaxWidth().testTag("shopping-add"), icon = "act_add", enabled = name.isNotBlank() && !adding)
            }
        }
        if (items.isNotEmpty() && role != ListRole.NONE) item {
            // DEC-199: the whole list bought, or none again to use it another time.
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                SecondaryButton(stringResource(R.string.shp_check_all), { onCheckAll(true) }, Modifier.weight(1f).testTag("shopping-check-all"), enabled = items.any { !it.bought })
                SecondaryButton(stringResource(R.string.shp_uncheck_all), { onCheckAll(false) }, Modifier.weight(1f).testTag("shopping-uncheck-all"), enabled = items.any { it.bought })
            }
        }
        if (items.isEmpty()) item { Text(stringResource(R.string.shp_no_items), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(items, key = { it.id }) { item ->
            Row(Modifier.fillMaxWidth().clickable(enabled = role != ListRole.NONE) { onEditItem(item) }.padding(vertical = Spacing.xs).testTag("shopping-item-${item.id}"), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(item.bought, { onCheck(item, it) }, Modifier.testTag("shopping-check-${item.id}"), enabled = role != ListRole.NONE)
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        textDecoration = if (item.bought) TextDecoration.LineThrough else null, color = if (item.bought) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                    // BR-SHP-007, BR-SHP-008: how many and the price of each, and that its purchase is already an expense.
                    val many = when { item.quantity < 2 -> null; item.priceMinor > 0 -> stringResource(R.string.shp_item_each, item.quantity, display.shown(item.priceMinor, list.currency)); else -> stringResource(R.string.shp_item_many, item.quantity) }
                    val details = listOfNotNull(many, if (item.recorded) stringResource(R.string.shp_item_recorded) else null).joinToString(" · ")
                    if (details.isNotEmpty()) Text(details, Modifier.testTag("shopping-details-${item.id}"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (item.priceMinor > 0) Text(display.shown(com.yourfinanceapp.rules.shopping.ShoppingLists.cost(item.priceMinor, item.quantity), list.currency), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** BR-SHP-007: how many of the item; empty counts as one. */
@Composable
private fun QuantityField(value: String, onChange: (String) -> Unit, tag: String) =
    AppTextField(value, onChange, stringResource(R.string.shp_item_quantity), Modifier.fillMaxWidth().testTag(tag), keyboard = androidx.compose.ui.text.input.KeyboardType.Number,
        hint = stringResource(R.string.shp_item_quantity_hint), text = TextSpec.number(3, com.yourfinanceapp.rules.shopping.ShoppingLists.QUANTITY))

/** FR-SHP-001: the name, an optional description and the currency of a list. */
@Composable
fun ShoppingListSheet(initial: ShoppingListEntity?, currencies: List<String>, local: String, onSave: (String, String?, String, String?) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial?.name.orEmpty()) }
    var icon by rememberSaveable { mutableStateOf(initial?.icon) }
    var choosingIcon by rememberSaveable { mutableStateOf(false) }
    var description by rememberSaveable { mutableStateOf(initial?.description.orEmpty()) }
    var currency by rememberSaveable { mutableStateOf(initial?.currency ?: local) }
    val keep = keepLanguage()
    FormSheet(onDismiss, holds = listOf(name, description, currency, icon)) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().padding(bottom = Spacing.l).testTag("shopping-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(if (initial == null) R.string.shp_new else R.string.shp_edit_title), style = MaterialTheme.typography.titleLarge)
                // DEC-203: an optional icon of the app's catalog.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    androidx.compose.material3.IconButton({ choosingIcon = true }, Modifier.testTag("shopping-icon")) {
                        com.yourfinanceapp.app.ui.components.IconBadge(icon ?: "nav_shopping_lists", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.shp_icon), style = MaterialTheme.typography.labelLarge)
                        Text(stringResource(R.string.shp_icon_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (icon != null) com.yourfinanceapp.app.ui.components.QuietButton(stringResource(R.string.shp_icon_remove), { icon = null }, Modifier.testTag("shopping-icon-remove"))
                }
                AppTextField(name, { name = it }, stringResource(R.string.acc_name), Modifier.fillMaxWidth().testTag("shopping-name"), text = TextSpec.name(), hint = stringResource(R.string.shp_name_hint))
                AppTextField(description, { description = it }, stringResource(R.string.acc_description), Modifier.fillMaxWidth().testTag("shopping-description"), text = TextSpec.note(), singleLine = false)
                Text(stringResource(R.string.acc_currency), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    currencies.forEach { c -> AppChip(c, c == currency, { currency = c }, Modifier.testTag("shopping-currency-$c")) }
                }
                PrimaryButton(stringResource(R.string.action_save), { onSave(name, description.trim().ifEmpty { null }, currency, icon) }, Modifier.fillMaxWidth().testTag("shopping-save"), icon = "act_save", enabled = name.isNotBlank())
            }
        }
    }
    if (choosingIcon) com.yourfinanceapp.app.ui.catalog.IconPickerSheet(icon ?: "", onPick = { icon = it; choosingIcon = false }, onDismiss = { choosingIcon = false })
}

/** An item's name, price and quantity, or removing it (FR-SHP-003). */
@Composable
fun ShoppingItemSheet(item: ShoppingItemEntity, currency: String, onSave: (String, Long, Int) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    val format = LocalDisplay.current.format
    var name by rememberSaveable { mutableStateOf(item.name) }
    var price by rememberSaveable { mutableStateOf(if (item.priceMinor > 0) format.format(item.priceMinor).replace(format.thousands.toString(), "") else "") }
    var quantity by rememberSaveable { mutableStateOf("${item.quantity}") }
    val keep = keepLanguage()
    FormSheet(onDismiss, holds = listOf(name, price, quantity)) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().padding(bottom = Spacing.l).testTag("shopping-item-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.shp_item_edit), style = MaterialTheme.typography.titleLarge)
                AppTextField(name, { name = it }, stringResource(R.string.shp_item_name), Modifier.fillMaxWidth().testTag("shopping-item-edit-name"), text = TextSpec.name())
                AmountField(price, { price = it }, "${stringResource(R.string.shp_item_price)} ($currency)", Modifier.fillMaxWidth().testTag("shopping-item-edit-price"))
                QuantityField(quantity, { quantity = it }, "shopping-item-edit-quantity")
                PrimaryButton(stringResource(R.string.action_save), { onSave(name, parseMinor(format, price) ?: 0, quantity.toIntOrNull() ?: 1) }, Modifier.fillMaxWidth().testTag("shopping-item-save"), icon = "act_save", enabled = name.isNotBlank())
                SecondaryButton(stringResource(R.string.shp_item_remove), onRemove, Modifier.fillMaxWidth().testTag("shopping-item-remove"), icon = "act_delete")
            }
        }
    }
}

@Composable
fun ShoppingListsRoute(model: ShoppingViewModel = viewModel()) {
    val lists by model.lists.collectAsState()
    val currencies by model.currencies.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    val local = LocalDisplay.current.localCurrency
    var creating by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf<List<String?>?>(null) }
    ShoppingListsScreen(lists ?: return, onOpen = { navigator.open(Route.ShoppingListDetail(it)) }, onNew = { creating = true })
    if (creating) ShoppingListSheet(null, currencies.ifEmpty { listOf(local) }, local, onSave = { n, d, c, i ->
        model.checkSave(null, n, d, c, i) { refused -> if (refused != null) notice.show(refused, true) else confirm = listOf(n, d, c, i) }
    }, onDismiss = { creating = false })
    confirm?.let { (n, d, c, i) ->
        ConfirmDialog(stringResource(R.string.shp_confirm_new), stringResource(R.string.shp_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { confirm = null; model.save(null, n!!, d, c, i, notice::show) { id -> id?.let { creating = false; navigator.open(Route.ShoppingListDetail(it)) } } }, onDismiss = { confirm = null })
    }
}

@Composable
fun ShoppingListRoute(listId: String, model: ShoppingViewModel = viewModel()) {
    androidx.compose.runtime.LaunchedEffect(listId) { model.open(listId) }
    val list by model.list.collectAsState()
    val items by model.items.collectAsState()
    val totals by model.totals.collectAsState()
    val role by model.role.collectAsState()
    val currencies by model.currencies.collectAsState()
    val navigator = LocalNavigator.current
    val notice = LocalNotice.current
    var editingList by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    /** Name, price and quantity being asked about. */
    var savingItem by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var removing by rememberSaveable { mutableStateOf(false) }
    // Kept as it was when someone else removes it meanwhile: saving it is then refused with its reason.
    val held = remember(editingId) { arrayOfNulls<ShoppingItemEntity>(1) }
    items.firstOrNull { it.id == editingId }?.let { held[0] = it }
    val editingItem = held[0]
    var savingList by rememberSaveable { mutableStateOf<List<String?>?>(null) }
    // Deleted, or the user left it from its people: there is nothing to show.
    var opened by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(list == null) { if (list != null) opened = true else if (opened) navigator.back() }
    val l = list ?: return
    ShoppingListScreen(l, items, totals, role,
        onAdd = { n, p, q, done -> model.addItem(l.id, n, p, q, notice::show, done) },
        onCheck = { item, on -> model.check(item.id, on, notice::show) },
        onEditItem = { editingId = it.id },
        onEditList = { editingList = true }, onDeleteList = { deleting = true },
        onCheckAll = { model.checkAll(l.id, it, notice::show) },
        onRecord = {
            navigator.open(Route.NewTransaction(type = "expense", amountMinor = totals.toRecordMinor, currency = l.currency, note = l.name,
                listId = l.id, itemIds = items.filter { it.bought && !it.recorded }.map { it.id }))
        },
        people = { com.yourfinanceapp.app.ui.sharing.PeopleCardRoute(com.yourfinanceapp.rules.sharing.ShareKind.LIST, listId) })
    if (editingList) ShoppingListSheet(l, currencies.ifEmpty { listOf(l.currency) }, l.currency, onSave = { n, d, c, i ->
        model.checkSave(l.id, n, d, c, i) { refused -> if (refused != null) notice.show(refused, true) else savingList = listOf(n, d, c, i) }
    }, onDismiss = { editingList = false })
    savingList?.let { (n, d, c, i) ->
        ConfirmDialog(stringResource(R.string.acc_confirm_edit), stringResource(R.string.shp_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { savingList = null; model.save(l.id, n!!, d, c, i, notice::show) { id -> if (id != null) editingList = false } }, onDismiss = { savingList = null })
    }
    editingItem?.let { item ->
        ShoppingItemSheet(item, l.currency, onSave = { n, p, q -> savingItem = listOf(n, "$p", "$q") },
            onRemove = { removing = true }, onDismiss = { editingId = null })
    }
    // The sheet stays under the question, as in every form.
    editingItem?.let { item ->
        savingItem?.let { (n, p, q) ->
            ConfirmDialog(stringResource(R.string.acc_confirm_edit), n.trim(), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
                onConfirm = { savingItem = null; model.updateItem(item.id, n, p.toLong(), q.toInt()) { text, error -> notice.show(text, error); if (!error) editingId = null } }, onDismiss = { savingItem = null })
        }
    }
    if (removing) editingItem?.let { item ->
        ConfirmDialog(stringResource(R.string.shp_item_remove_confirm), item.name, stringResource(R.string.shp_item_remove), stringResource(R.string.action_cancel),
            onConfirm = { removing = false; model.removeItem(item.id) { text, error -> notice.show(text, error); if (!error) editingId = null } }, onDismiss = { removing = false }, destructive = true)
    }
    if (deleting) ConfirmDialog(stringResource(R.string.shp_confirm_delete), stringResource(R.string.shp_confirm_delete_body), stringResource(R.string.shp_delete), stringResource(R.string.action_cancel),
        onConfirm = { deleting = false; model.delete(l.id, notice::show) { } }, onDismiss = { deleting = false }, destructive = true)
}
