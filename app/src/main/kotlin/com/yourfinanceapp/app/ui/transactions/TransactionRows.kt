package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.CategoryEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.app.ui.home.AmountIn
import com.yourfinanceapp.app.ui.home.DebtSide
import com.yourfinanceapp.app.ui.home.TransactionRow
import com.yourfinanceapp.rules.account.CardPaymentIds
import com.yourfinanceapp.rules.currency.Conversion
import com.yourfinanceapp.rules.debt.DebtKind
import kotlinx.coroutines.flow.first
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The lines of every list of transactions (the home, an account, the history), made in one place: accounts and
 * categories are read once for the whole list, and each rate once per currency and day.
 */
class TransactionRows private constructor(
    private val accounts: Map<String, AccountEntity>,
    val categories: Map<String, CategoryEntity>,
    val local: String?,
    private val debts: Map<String, DebtSide>,
    private val rates: DeviceRates,
    private val names: DefaultCategoryNames,
) {
    private val known = HashMap<Pair<String, LocalDate>, BigDecimal?>()

    fun name(category: CategoryEntity?): String? = category?.let(names::nameOf)

    /** [t] as a list shows it. In the list of a single account, [inAccount], a transfer is seen from that account: what entered or left it. */
    suspend fun of(t: TransactionEntity, inAccount: String? = null): TransactionRow {
        val category = t.categoryId?.let(categories::get)
        val source = t.accountId ?: t.sourceAccountId
        val sent = AmountIn(t.amountMinor, t.currency)
        // A transfer between currencies moves two amounts, one in each account.
        val arrived = t.destinationAmountMinor?.let { minor -> accounts[t.destinationAccountId]?.currency?.takeIf { it != t.currency }?.let { AmountIn(minor, it) } }
        val entered = if (t.type == TRANSFER && inAccount != null) inAccount == t.destinationAccountId else null
        val shown = if (entered == true && arrived != null) arrived else sent
        val other = arrived?.let { if (shown === it) sent else it }
        val original = t.originalCurrency?.let { currency -> t.originalAmountMinor?.let { AmountIn(it, currency) } }
        return TransactionRow(
            t.id, t.type, name(category), category?.icon, accounts[source]?.name, accounts[t.destinationAccountId]?.name,
            shown.minor, shown.currency, t.note, t.happenedAt, t.recordedZone,
            original = original, other = other, entered = entered, debt = if (t.categoryId == null) t.originRef?.let(debts::get) else null,
            back = t.origin.takeIf { com.yourfinanceapp.rules.ledger.TransactionOrigin.fromCode(it).let { o -> o.givesBack || o == com.yourfinanceapp.rules.ledger.TransactionOrigin.CARD_CASHBACK } },
            lateInterest = category?.defaultKey == InstallmentSchedules.INTEREST_CATEGORY && t.originRef?.let(CardPaymentIds::lateInterest) == t.id,
            worth = if (listOfNotNull(shown, other, original).any { it.currency == local }) null else worth(t),
        )
    }

    /** FR-CUR-006: what the transaction is worth in the local currency, with the rate kept with it or that of its day (BR-CUR-002). */
    private suspend fun worth(t: TransactionEntity): AmountIn? {
        if (local == null) return null
        // The rate kept with someone else's transaction is to their own local currency.
        val kept = t.localRate?.takeIf { t.recordedBy == null }?.let(::BigDecimal)
        val rate = kept ?: Instant.ofEpochMilli(t.happenedAt).atZone(ZoneId.of(t.recordedZone)).toLocalDate().let { day ->
            known.getOrPut(t.currency to day) { rates.rate(t.currency, local, day)?.rate }
        }
        return rate?.let { AmountIn(Conversion.convert(t.amountMinor, it), local) }
    }

    companion object {
        private const val TRANSFER = "transfer"

        suspend fun of(db: AppDatabase, names: DefaultCategoryNames): TransactionRows = TransactionRows(
            db.ledger().observeAccountsOnce().associateBy { it.id }, db.ledger().categories().associateBy { it.id },
            db.currencies().local()?.code, debts(db), DeviceRates(db), names,
        )

        private suspend fun debts(db: AppDatabase): Map<String, DebtSide> {
            val people = db.counterparties().observeAll().first().associate { it.id to "${it.firstName} ${it.lastName}".trim() }
            return db.debts().observeAll().first().mapNotNull { d -> people[d.counterpartyId]?.let { d.id to DebtSide(d.kind == DebtKind.LENT.code, it) } }.toMap()
        }
    }
}
