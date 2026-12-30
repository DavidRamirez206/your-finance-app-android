package com.yourfinanceapp.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.accounts.domain.CardDebtUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DataChanges
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.IconBadge
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.home.shortDate
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.account.Billed
import com.yourfinanceapp.rules.account.CardBilling
import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardCharge
import com.yourfinanceapp.rules.account.CardCost
import com.yourfinanceapp.rules.account.CardPayment
import com.yourfinanceapp.rules.interest.PlanIds
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest

/**
 * FR-ACC-023, FR-ACC-035, UI-ACC-008: what the card asks for next and until when, what it owes and what that costs; all of it
 * is 0 while nothing is owed. [onPay] is there while it asks for something, [onStatement] while its last statement does
 * (FR-ACC-043), which can have only the interest of [onlyOf], and [onDefer] is null when nothing is left to say of what the
 * card was created owing (FR-ACC-038).
 */
@Composable
fun CardCostPanel(
    book: CardBook, currency: String, onPay: () -> Unit, onPurchases: () -> Unit, onStatement: () -> Unit, onDefer: (() -> Unit)? = null, onlyOf: CardPurchase? = null,
) = AppCard(Modifier.fillMaxWidth().testTag("card-cost")) {
    val display = LocalDisplay.current
    val payments = remember(book) { book.payments }
    val cost = remember(book) { book.cost }
    val minimum = payments.firstOrNull()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.acc_card_minimum), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (book.cycle != null && CardBilling.asks(book)) QuietButton(stringResource(R.string.stm_change), onStatement, Modifier.testTag("card-change"))
    }
    Money(minimum?.amountMinor ?: 0, currency, Modifier.testTag("card-minimum"), style = MaterialTheme.typography.headlineSmall)
    if (minimum != null) {
        book.saidLeft?.let { said -> billedText(said, currency, onlyOf?.title())?.let { Text(stringResource(R.string.stm_says, it), Modifier.testTag("card-statement"), style = MaterialTheme.typography.bodyMedium) } }
        PayBy(minimum, book.today, "card-pay-by")
        if (!minimum.isLate(book.today) && minimum.lateMinor > 0) Text(stringResource(R.string.acc_card_part_late, display.shown(minimum.lateMinor, currency)), Modifier.testTag("card-late"),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.acc_card_next, display.shown(payments.getOrNull(1)?.amountMinor ?: 0, currency)), Modifier.testTag("card-next"), style = MaterialTheme.typography.bodyMedium)
    }
    if (onDefer != null) {
        Hint(R.string.acc_card_unsaid, "card-unsaid")
        SecondaryButton(stringResource(R.string.def_title), onDefer, Modifier.fillMaxWidth().testTag("card-defer"), icon = "act_calendar")
    }
    HorizontalDivider(Modifier.padding(vertical = Spacing.xs))
    CostLine(R.string.dbt_you_owe, cost.owedMinor, currency, "card-owed-total")
    val apart = book.withoutInstallmentsMinor
    if (book.charges.isNotEmpty()) {
        CostLine(R.string.acc_card_in_installments, cost.owedMinor - apart, currency, "card-in-installments", part = true)
        CostLine(R.string.acc_card_without_installments, apart, currency, "card-to-pay", part = true)
    }
    InterestLines(cost, currency, "card")
    CostLine(R.string.acc_card_total, cost.totalMinor, currency, "card-total", strong = true)
    if (cost.owedMinor > 0) Hint(R.string.acc_card_cost_hint, "card-cost-hint")
    val cycle = book.cycle
    if (cycle != null) Text(stringResource(R.string.acc_card_next_cut, longDate(cycle.cutOf(book.today).toString())), Modifier.testTag("card-next-cut"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    else Hint(R.string.acc_card_no_days, "card-no-days")
    if (cost.owedMinor > 0) Hint(R.string.acc_card_once, "card-once")
    if (minimum != null) PrimaryButton(stringResource(R.string.acc_card_pay), onPay, Modifier.fillMaxWidth().testTag("card-pay"), icon = "act_check")
    if (cost.owedMinor > 0 || book.charges.isNotEmpty()) SecondaryButton(stringResource(R.string.acc_card_by_purchase), onPurchases, Modifier.fillMaxWidth().testTag("card-purchases"), icon = "nav_records")
}

/**
 * BR-ACC-046: what the bank [billed] besides what was calculated: only the interest of [only] one debt, or of all of them,
 * how much more or less interest, and its late interest. Null when it is nothing.
 */
@Composable
internal fun billedText(billed: Billed, currency: String, only: String?): String? {
    val display = LocalDisplay.current
    val parts = buildList {
        if (billed.interestOnly != null) add(if (only == null) stringResource(R.string.pay_bank_only) else stringResource(R.string.pay_bank_only_of, only))
        val more = billed.moreInterestMinor
        if (more != 0L) add(stringResource(if (more < 0) R.string.pay_bank_less else R.string.chg_more_interest, display.shown(abs(more), currency)))
        if (billed.lateInterestMinor > 0) add(stringResource(R.string.pay_bank_late, display.shown(billed.lateInterestMinor, currency)))
    }
    return parts.joinToString(" · ").ifEmpty { null }
}

private fun CardPayment.isLate(today: LocalDate) = date.let { it != null && it < today }

/** Until when [payment] is made, or since when it is late; nothing when it has no date. */
@Composable
internal fun PayBy(payment: CardPayment, today: LocalDate, tag: String) {
    val until = payment.date ?: return
    val late = payment.isLate(today)
    Text(stringResource(if (late) R.string.acc_card_pay_late else R.string.acc_card_pay_by, longDate(until.toString())), Modifier.testTag(tag),
        style = MaterialTheme.typography.bodyMedium, color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
}

/** BR-ACC-039: the interest expected and the interest paid; what was saved, only when there is something. */
@Composable
private fun InterestLines(cost: CardCost, currency: String, tag: String) {
    CostLine(R.string.acc_card_interest_expected, cost.expectedInterestMinor, currency, "$tag-interest-expected")
    CostLine(R.string.acc_card_interest_paid, cost.paidInterestMinor, currency, "$tag-interest-paid")
    if (cost.savedInterestMinor > 0) CostLine(R.string.acc_card_interest_saved, cost.savedInterestMinor, currency, "$tag-interest-saved")
}

/** One figure of what a debt costs; [part] is a share of the one above it. */
@Composable
private fun CostLine(label: Int, minor: Long, currency: String, tag: String, part: Boolean = false, strong: Boolean = false) {
    val style = if (part) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium
    Row(Modifier.fillMaxWidth().padding(start = if (part) Spacing.m else 0.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = if (strong) FontWeight.SemiBold else null)
        Money(minor, currency, style = if (strong) style.copy(fontWeight = FontWeight.SemiBold) else style)
    }
}

@Composable
private fun Hint(text: Int, tag: String) = Text(stringResource(text), Modifier.testTag(tag), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Where a charge of a card comes from: [name] is its note, or null when it is told by [category] or as a cash [advance]. */
data class PurchaseOrigin(val name: String?, val category: String?, val advance: Boolean, val icon: String?, val amountMinor: Long, val happenedAt: Long, val zone: String)

/** FR-ACC-036: a purchase, a cash advance or another part of the debt of a card (FR-ACC-038), which has no [origin] and may have a [name] the user gave it. */
data class CardPurchase(val charge: CardCharge, val name: String?, val origin: PurchaseOrigin?) {
    /** What it is called: its note, what was bought, or what the user named it. */
    @Composable
    fun title(): String = origin?.run { name ?: if (advance) stringResource(R.string.acc_card_advance) else category } ?: name ?: stringResource(R.string.acc_card_already)
}

/**
 * What a card owes, one purchase and one cash advance at a time, the newest first, and what it owes without installments,
 * which can have them when [deferrable]. All of it can have a [newTerm] (FR-ACC-040).
 */
data class CardPurchases(val currency: String, val purchases: List<CardPurchase>, val withoutInstallmentsMinor: Long, val deferrable: Boolean = false, val newTerm: Boolean = false)

/** Each charge of [book], what the credit card [accountId] owes, with where it comes from; as its statement asks for it (BR-ACC-047), so that it adds up with what the card does. */
suspend fun AppDatabase.purchasesOf(accountId: String, book: CardBook, names: DefaultCategoryNames): List<CardPurchase> {
    val origins = ledger().inInstallmentsOf(accountId).associateBy { PlanIds.payment(PlanIds.forTransaction(it.id)) }
    return book.asSaid.charges.map { charge ->
        val origin = origins[charge.id]?.let { t ->
            val category = t.categoryId?.let { id -> ledger().category(id) }
            PurchaseOrigin(t.note?.takeIf(String::isNotBlank), category?.let(names::nameOf), t.type == "transfer", category?.icon, t.amountMinor, t.happenedAt, t.recordedZone)
        }
        CardPurchase(charge, plans().payment(charge.id)?.takeUnless { it.nameAuto }?.name, origin)
    }
}

@HiltViewModel
class CardPurchasesViewModel @Inject constructor(
    private val db: AppDatabase, private val accounts: AccountUseCases, private val names: DefaultCategoryNames, private val debts: CardDebtUseCases,
) : ViewModel() {
    /** Null for anything that is not a credit card. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(accountId: String): Flow<CardPurchases?> = DataChanges.observe(db).mapLatest {
        val book = accounts.cardBook(accountId) ?: return@mapLatest null
        val purchases = db.purchasesOf(accountId, book, names)
        CardPurchases(db.ledger().account(accountId)!!.currency, purchases.sortedByDescending { it.origin?.happenedAt ?: 0 }, book.withoutInstallmentsMinor, debts.deferrable(accountId) != null, debts.whole(accountId) != null)
    }
}

/** FR-ACC-036, UI-ACC-008: what each purchase and cash advance costs; choosing one opens its installments. */
@Composable
fun CardPurchasesScreen(view: CardPurchases, onOpen: (String) -> Unit, onDefer: () -> Unit = {}, onNewTerm: () -> Unit = {}) = LazyColumn(
    Modifier.fillMaxSize().testTag("card-purchases-list"), contentPadding = PaddingValues(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m),
) {
    if (view.purchases.isEmpty() && view.withoutInstallmentsMinor == 0L) item { EmptyState("nav_records", stringResource(R.string.acc_card_owes_nothing), stringResource(R.string.acc_card_owes_nothing_hint), Modifier.testTag("card-purchases-empty")) }
    items(view.purchases, key = { it.charge.id }) { PurchaseCard(it, view.currency) { onOpen(it.charge.id) } }
    if (view.withoutInstallmentsMinor > 0) item {
        AppCard(Modifier.fillMaxWidth().testTag("card-without-installments")) {
            CostLine(R.string.acc_card_without_installments, view.withoutInstallmentsMinor, view.currency, "card-without-installments-total", strong = true)
            Hint(R.string.acc_card_without_hint, "card-without-installments-hint")
            if (view.deferrable) SecondaryButton(stringResource(R.string.def_title), onDefer, Modifier.fillMaxWidth().testTag("card-defer"), icon = "act_calendar")
        }
    }
    if (view.newTerm) item { SecondaryButton(stringResource(R.string.trm_title), onNewTerm, Modifier.fillMaxWidth().testTag("card-new-term"), icon = "act_calendar") }
    item { Spacer(Modifier.navigationBarsPadding()) }
}

@Composable
private fun PurchaseCard(purchase: CardPurchase, currency: String, onOpen: () -> Unit) {
    val display = LocalDisplay.current
    val charge = purchase.charge
    val tag = "purchase-${charge.id}"
    AppCard(Modifier.fillMaxWidth().testTag(tag), onClick = onOpen) {
        val origin = purchase.origin
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(origin?.icon ?: "nav_records", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f)) {
                Text(purchase.title(), Modifier.testTag("$tag-name"),
                    style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (origin != null) Text("${shortDate(origin.happenedAt, origin.zone)} · ${display.shown(origin.amountMinor, currency)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val next = charge.pending.first()
        val all = charge.paid.size + charge.pending.size
        Text(pluralStringResource(R.plurals.acc_card_left, charge.pending.size, charge.pending.size, all), Modifier.testTag("$tag-left"), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.acc_card_next_one, display.shown(next.amountMinor, currency), longDate(next.dueDate.toString())), Modifier.testTag("$tag-next"), style = MaterialTheme.typography.bodyMedium)
        if (charge.pending.size > 1) Text(stringResource(R.string.acc_card_last_one, longDate(charge.pending.last().dueDate.toString())), Modifier.testTag("$tag-last"), style = MaterialTheme.typography.bodyMedium)
        HorizontalDivider(Modifier.padding(vertical = Spacing.xs))
        val cost = remember(charge) { charge.cost }
        CostLine(R.string.dbt_you_owe, cost.owedMinor, currency, "$tag-owed")
        // BR-ACC-039: nothing is expected of one in a single installment, but its interest is part of what is left to pay.
        if (charge.installments > 1) InterestLines(cost, currency, tag) else if (charge.leftInterestMinor > 0) CostLine(R.string.pln_interest, charge.leftInterestMinor, currency, "$tag-interest")
        CostLine(R.string.acc_card_total, cost.totalMinor, currency, "$tag-total", strong = true)
    }
}

@Composable
fun CardPurchasesRoute(accountId: String, model: CardPurchasesViewModel = viewModel()) {
    val navigator = LocalNavigator.current
    val view by remember(accountId) { model.observe(accountId) }.collectAsState(null)
    var deferring by rememberSaveable { mutableStateOf(false) }
    var renewing by rememberSaveable { mutableStateOf(false) }
    view?.let { CardPurchasesScreen(it, onOpen = { id -> navigator.open(Route.PlannedDetail(id)) }, onDefer = { deferring = true }, onNewTerm = { renewing = true }) }
    if (deferring) DeferRoute(accountId, onDone = { deferring = false })
    if (renewing) NewTermRoute(accountId, onDone = { renewing = false })
}
