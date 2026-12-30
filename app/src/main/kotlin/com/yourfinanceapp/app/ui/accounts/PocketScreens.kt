package com.yourfinanceapp.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PocketEntity
import com.yourfinanceapp.app.core.db.PocketMoveEntity
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.pockets.domain.AccountPockets
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.pockets.domain.PocketUseCases
import com.yourfinanceapp.app.ui.catalog.IconPickerSheet
import com.yourfinanceapp.app.ui.catalog.Outcome
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ColorPicker
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.common.colorOf
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.RateInput
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.components.TextSpec
import com.yourfinanceapp.app.ui.debts.parseMinor
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.Pockets
import dagger.hilt.android.lifecycle.HiltViewModel
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private fun outcome(action: Action, r: RuleResult<*>) = Outcome(ActionMessages.of(action, r), r is RuleResult.Rejected, r is RuleResult.Ok)

/** The pockets of an account and what can be done with them; every change has a check that writes nothing. */
@HiltViewModel
class PocketsViewModel @Inject constructor(private val db: AppDatabase, private val pockets: PocketUseCases) : ViewModel() {
    private val accounts = HashMap<String, StateFlow<AccountPockets?>>()
    private val histories = HashMap<String, StateFlow<List<PocketMoveEntity>?>>()
    private fun <T> Flow<T>.kept(): StateFlow<T?> = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Null until it is read, and when the account is gone. */
    fun of(accountId: String): StateFlow<AccountPockets?> = accounts.getOrPut(accountId) { pockets.observe(accountId).kept() }
    fun moves(pocketId: String): StateFlow<List<PocketMoveEntity>?> = histories.getOrPut(pocketId) { pockets.moves(pocketId).kept() }

    /** The goal the pocket saves for, by its name. */
    suspend fun goalOf(pocketId: String): String? = db.pockets().goalOf(pocketId)?.let { db.planning().goal(it) }?.name

    private suspend fun write(input: PocketInput) = if (input.id == null) pockets.create(input) else pockets.update(input)
    private suspend fun move(id: String, minor: Long, putIn: Boolean) = if (putIn) pockets.put(id, minor) else pockets.take(id, minor)
    private fun actionOf(input: PocketInput) = if (input.id == null) Action.POCKET_CREATED else Action.POCKET_UPDATED
    private fun actionOf(putIn: Boolean) = if (putIn) Action.POCKET_FILLED else Action.POCKET_TAKEN

    /** What is wrong, or null when it can be asked. */
    private fun check(action: Action, done: (Outcome?) -> Unit, change: suspend () -> RuleResult<String>) = viewModelScope.launch {
        val r = db.dryRun { change() }
        done(if (r is RuleResult.Rejected) outcome(action, r) else null)
    }

    fun check(input: PocketInput, done: (Outcome?) -> Unit) = check(actionOf(input), done) { write(input) }
    fun save(input: PocketInput, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(actionOf(input), write(input))) }
    fun checkMove(id: String, minor: Long, putIn: Boolean, done: (Outcome?) -> Unit) = check(actionOf(putIn), done) { move(id, minor, putIn) }
    fun saveMove(id: String, minor: Long, putIn: Boolean, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(actionOf(putIn), move(id, minor, putIn))) }
    fun checkDelete(id: String, done: (Outcome?) -> Unit) = check(Action.POCKET_DELETED, done) { pockets.delete(id) }
    fun delete(id: String, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.POCKET_DELETED, pockets.delete(id))) }
}

/** UI-ACC-006: what the account has available and in pockets, each pocket, and a button to add another. */
@Composable
fun PocketsCard(state: AccountPockets, onOpen: (PocketEntity) -> Unit, onNew: () -> Unit) = AppCard(Modifier.fillMaxWidth().testTag("account-pockets")) {
    val currency = state.account.currency
    Text(stringResource(R.string.pck_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    if (state.pockets.isEmpty()) {
        Text(stringResource(R.string.pck_what), Modifier.testTag("pockets-what"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Figure(R.string.pck_available, state.availableMinor, currency, "pockets-available")
        Figure(R.string.pck_in_pockets, state.pocketedMinor, currency, "pockets-total")
        state.pockets.forEach { pocket ->
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { onOpen(pocket) }.padding(vertical = Spacing.s).testTag("pocket-${pocket.id}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PocketBadge(pocket.icon, pocket.color)
                Spacer(Modifier.width(Spacing.m))
                Column(Modifier.weight(1f)) {
                    Text(pocket.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IncomeShare(pocket, "pocket-share-${pocket.id}")
                }
                Money(pocket.amountMinor, currency, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
    if (!state.account.disabled) SecondaryButton(stringResource(R.string.pck_new), onNew, Modifier.fillMaxWidth().testTag("pocket-new"), icon = "act_add")
}

/** BR-ACC-035: how much of each new income goes to the pocket, when it takes a part. */
@Composable
private fun IncomeShare(pocket: PocketEntity, tag: String) {
    val percent = pocket.incomePercent ?: return
    Text(stringResource(R.string.pck_share_of_each, RateInput.text(BigDecimal(percent), LocalDisplay.current.format)), Modifier.testTag(tag),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PocketBadge(icon: String, color: String, modifier: Modifier = Modifier) =
    IconBadge(icon, colorOf(color, MaterialTheme.colorScheme.primary), inkOn(safeHex(color)).color, modifier)

@Composable
private fun Figure(label: Int, minor: Long, currency: String, tag: String) = Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Money(minor, currency, style = MaterialTheme.typography.bodyMedium)
}

/** In the detail of an account: its pockets at work. An account that cannot have them shows nothing (BR-ACC-032). */
@Composable
fun PocketsRoute(accountId: String, model: PocketsViewModel = viewModel()) {
    val state by remember(accountId) { model.of(accountId) }.collectAsState()
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    val account = state ?: return
    if (!account.accepts && account.pockets.isEmpty()) return
    PocketsCard(account, onOpen = { openId = it.id }, onNew = { creating = true })
    // A pocket that is gone, here or on another device, closes its detail.
    account.pockets.firstOrNull { it.id == openId }?.let { PocketDetailSheet(it, account, model) { openId = null } }
    if (creating) PocketFormSheet(account, null, model) { creating = false }
}

@Composable
private fun Sheet(tag: String, dirty: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val keep = keepLanguage()
    FormSheet(onDismiss, dirty = dirty) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag(tag),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                content()
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}

/** FR-ACC-027, FR-ACC-031: the name, the color and the icon of a pocket, and the part of each income it takes; a new one without [pocket]. */
@Composable
private fun PocketFormSheet(state: AccountPockets, pocket: PocketEntity?, model: PocketsViewModel, onClose: () -> Unit) {
    val notice = LocalNotice.current
    var name by rememberSaveable { mutableStateOf(pocket?.name.orEmpty()) }
    var color by rememberSaveable { mutableStateOf(pocket?.color ?: NEW_COLOR) }
    var icon by rememberSaveable { mutableStateOf(pocket?.icon ?: NEW_ICON) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf<PocketInput?>(null) }
    val format = LocalDisplay.current.format
    val before = pocket?.incomePercent?.let { RateInput.text(BigDecimal(it), format) }
    var shares by rememberSaveable { mutableStateOf(before != null) }
    var percent by rememberSaveable { mutableStateOf(before.orEmpty()) }
    val taken = state.pockets.filter { it.id != pocket?.id }.mapNotNull { it.incomePercent?.let(::BigDecimal) }
    val free = BigDecimal(100) - taken.fold(BigDecimal.ZERO, BigDecimal::add)
    val typed = RateInput.value(percent, format)
    val refused = if (percent.isEmpty()) null else typed?.let { Pockets.checkIncomePercent(it, taken) as? RuleResult.Rejected }
    val changedShare = (if (shares) percent else "") != before.orEmpty()
    val dirty = changedShare || name != pocket?.name.orEmpty() || color != (pocket?.color ?: NEW_COLOR) || icon != (pocket?.icon ?: NEW_ICON)
    Sheet("pocket-form", dirty, onClose) {
        Text(stringResource(if (pocket == null) R.string.pck_new else R.string.pck_edit), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.pck_what), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AppTextField(name, { name = it }, stringResource(R.string.acc_name), Modifier.fillMaxWidth().testTag("pocket-name"), hint = stringResource(R.string.pck_name_hint), text = TextSpec.name())
        Row(verticalAlignment = Alignment.CenterVertically) {
            PocketBadge(icon, color, Modifier.size(56.dp))
            Spacer(Modifier.width(Spacing.m))
            SecondaryButton(stringResource(R.string.cat_choose_icon), { picking = true }, Modifier.weight(1f).testTag("pocket-icon"), icon = "act_icon_choice")
        }
        Text(stringResource(R.string.acc_color), style = MaterialTheme.typography.labelLarge)
        ColorPicker(color, { color = it }, name.ifBlank { stringResource(R.string.acc_name) })
        SwitchRow(stringResource(R.string.pck_share), shares, { shares = it }, Modifier.testTag("pocket-share"), description = stringResource(R.string.pck_share_what))
        if (shares) {
            // The usual parts, so nothing has to be typed; what other pockets already take is not offered.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                USUAL_PARTS.filter { BigDecimal(it) <= free }.forEach { AppChip("$it %", percent == it.toString(), { percent = it.toString() }, Modifier.testTag("pocket-share-$it")) }
            }
            AppTextField(
                percent, { percent = RateInput.clean(it, format, Pockets.PERCENT_DECIMALS) }, stringResource(R.string.pck_share_percent), Modifier.fillMaxWidth().testTag("pocket-percent"), keyboard = KeyboardType.Decimal, suffix = "%",
                hint = stringResource(R.string.pck_share_hint, RateInput.text(free, format)),
                error = refused?.let { stringResource(if (it.violation.detail == "total") R.string.msg_pck_percent_total else R.string.msg_pck_percent) },
            )
        }
        PrimaryButton(stringResource(R.string.action_save), {
            val input = PocketInput(state.account.id, name, color, icon, pocket?.id, if (shares) typed else null)
            if (shares && (typed == null || typed.signum() == 0)) notice.show(R.string.msg_pck_percent, true)
            else model.check(input) { refused -> if (refused != null) notice.show(refused.text, true) else asking = input }
        }, Modifier.fillMaxWidth().testTag("pocket-save"), icon = "act_save")
    }
    if (picking) IconPickerSheet(icon, onPick = { icon = it; picking = false }, onDismiss = { picking = false })
    asking?.let { input ->
        ConfirmDialog(
            stringResource(if (pocket == null) R.string.pck_confirm_new else R.string.acc_confirm_edit), if (pocket == null) stringResource(R.string.pck_confirm_new_body) else input.name.trim(),
            stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { asking = null; model.save(input) { r -> notice.show(r.text, r.error); if (r.done) onClose() } }, onDismiss = { asking = null },
        )
    }
}

/** Money on its way into the pocket or out of it, waiting to be confirmed. */
private data class PocketMove(val minor: Long, val putIn: Boolean)

/** UI-ACC-006: a pocket, what it holds, putting money in and taking it out, and its history. */
@Composable
private fun PocketDetailSheet(pocket: PocketEntity, state: AccountPockets, model: PocketsViewModel, onClose: () -> Unit) {
    val display = LocalDisplay.current
    val notice = LocalNotice.current
    val currency = state.account.currency
    val moves by remember(pocket.id) { model.moves(pocket.id) }.collectAsState()
    var goal by remember(pocket.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(pocket) { goal = model.goalOf(pocket.id) }
    // An empty pocket can only be filled.
    var taking by rememberSaveable { mutableStateOf(false) }
    val putIn = !taking || pocket.amountMinor == 0L
    var amount by rememberSaveable { mutableStateOf("") }
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    var asking by remember { mutableStateOf<PocketMove?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    Sheet("pocket-detail", amount.isNotBlank(), onClose) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PocketBadge(pocket.icon, pocket.color, Modifier.size(56.dp))
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(pocket.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Money(pocket.amountMinor, currency, Modifier.testTag("pocket-amount"), style = MaterialTheme.typography.headlineSmall)
                IncomeShare(pocket, "pocket-share-of")
            }
        }
        goal?.let { Text(stringResource(R.string.pck_saves_for, it), Modifier.testTag("pocket-goal"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            AppChip(stringResource(R.string.pck_put), putIn, { taking = false }, Modifier.testTag("pocket-put"))
            if (pocket.amountMinor > 0) AppChip(stringResource(R.string.pck_take), !putIn, { taking = true }, Modifier.testTag("pocket-take"))
        }
        val most = if (putIn) state.availableMinor else pocket.amountMinor
        val typed = parseMinor(display.format, amount)
        val problem = if (typed != null && typed > most) stringResource(if (putIn) R.string.msg_pck_not_available else R.string.msg_pck_not_in_pocket) else null
        AmountField(amount, { amount = it }, stringResource(R.string.pln_amount), Modifier.fillMaxWidth().testTag("pocket-typed"),
            hint = stringResource(if (putIn) R.string.pck_put_hint else R.string.pck_take_hint, display.shown(most, currency)), error = problem, currency = currency)
        fun all(minor: Long) { amount = display.format.format(minor).replace(display.format.thousands.toString(), "") }
        if (!putIn) QuietButton(stringResource(R.string.pck_all), { all(most) }, Modifier.testTag("pocket-all"))
        PrimaryButton(stringResource(if (putIn) R.string.pck_put else R.string.pck_take), {
            if (typed == null) notice.show(R.string.msg_c_amount_malformed, true)
            else model.checkMove(pocket.id, typed, putIn) { refused -> if (refused != null) notice.show(refused.text, true) else asking = PocketMove(typed, putIn) }
        }, Modifier.fillMaxWidth().testTag("pocket-move"), icon = "act_check")
        Text(stringResource(R.string.pck_history), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val history = moves
        if (history != null && history.isEmpty()) Text(stringResource(R.string.pck_history_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        history.orEmpty().take(shown).forEach { move ->
            Row(Modifier.fillMaxWidth().testTag("pocket-move-${move.id}"), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val what = when {
                        move.transactionId == null -> if (move.deltaMinor > 0) R.string.pck_put_in else R.string.pck_taken_out
                        move.deltaMinor > 0 -> R.string.pck_from_income
                        else -> R.string.pck_income_changed
                    }
                    Text(stringResource(what), style = MaterialTheme.typography.bodyMedium)
                    Text(longDate(Instant.ofEpochMilli(move.recordedAt).atZone(ZoneId.systemDefault()).toLocalDate().toString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Money(move.deltaMinor, currency, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (history.orEmpty().size > shown) QuietButton(stringResource(R.string.home_show_more), { shown += PAGE }, Modifier.testTag("pocket-more"))
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            SecondaryButton(stringResource(R.string.action_edit), { editing = true }, Modifier.weight(1f).testTag("pocket-edit"), icon = "act_edit")
            SecondaryButton(stringResource(R.string.action_delete), {
                model.checkDelete(pocket.id) { refused ->
                    if (refused == null) deleting = true else {
                        notice.show(refused.text, true)
                        // DEC-279: what it holds goes back to the account first; it is left ready to be taken out.
                        if (pocket.amountMinor > 0 && goal == null) { taking = true; all(pocket.amountMinor) }
                    }
                }
            },
                Modifier.weight(1f).testTag("pocket-delete"), icon = "act_delete")
        }
    }
    if (editing) PocketFormSheet(state, pocket, model) { editing = false }
    asking?.let { move ->
        val figure = display.shown(move.minor, currency)
        ConfirmDialog(
            stringResource(if (move.putIn) R.string.pck_confirm_put else R.string.pck_confirm_take, figure, pocket.name), stringResource(if (move.putIn) R.string.pck_confirm_put_body else R.string.pck_confirm_take_body),
            stringResource(if (move.putIn) R.string.pck_put else R.string.pck_take), stringResource(R.string.action_cancel),
            onConfirm = { asking = null; model.saveMove(pocket.id, move.minor, move.putIn) { r -> notice.show(r.text, r.error); if (r.done) amount = "" } }, onDismiss = { asking = null },
        )
    }
    if (deleting) {
        ConfirmDialog(
            stringResource(R.string.pck_confirm_delete), stringResource(R.string.pck_confirm_delete_body), stringResource(R.string.action_delete), stringResource(R.string.action_cancel),
            onConfirm = { deleting = false; model.delete(pocket.id) { r -> notice.show(r.text, r.error); if (r.done) onClose() } }, onDismiss = { deleting = false }, destructive = true,
        )
    }
}

private const val PAGE = 10
private const val NEW_COLOR = "#2e7d32"
private const val NEW_ICON = "cat_finance_savings"

/** The parts of an income offered to choose, in percent. */
private val USUAL_PARTS = listOf(5, 10, 20, 30, 50)
