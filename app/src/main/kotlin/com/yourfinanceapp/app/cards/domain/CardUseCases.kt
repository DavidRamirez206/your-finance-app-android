package com.yourfinanceapp.app.cards.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.RuleStop as Rejection
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.CardEntity
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.db.pocketedByAccount
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.planned.domain.recurrenceSpec
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.Pockets
import com.yourfinanceapp.rules.card.CardKind
import com.yourfinanceapp.rules.card.Cards
import com.yourfinanceapp.rules.card.FeeCharge
import com.yourfinanceapp.rules.card.FeeFrequency
import com.yourfinanceapp.rules.card.FeeOwed
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The handling fee as the user fills it (BR-ACC-030); [name] is how its planned payment is called. */
data class FeeInput(val name: String, val amountMinor: Long, val firstCharge: LocalDate, val frequency: FeeFrequency)

/** A card as its screens show it: [account] is where a debit card spends or what a credit card is paid from, [charged] where its fee goes. */
data class CardView(val card: CardEntity, val name: String, val account: AccountEntity?, val charged: AccountEntity?, val fee: PlannedPaymentEntity? = null, val owed: FeeOwed? = null, val nextCharge: LocalDate? = null) {
    val id: String get() = card.id
    val kind: CardKind get() = CardKind.fromCode(card.kind)
    val frequency: FeeFrequency? get() = FeeFrequency.of(fee?.recurrenceSpec())
}

/** What was paid of a fee: [paid] of [total] charges. */
data class FeePaid(val paid: Int, val total: Int)

/**
 * Cards on the device (DEC-247, DEC-248): a debit card and the account it spends from (FR-ACC-022), and the handling fee
 * of any card (FR-ACC-025, FR-ACC-026). Every change is queued for the server.
 */
class CardUseCases(private val db: AppDatabase, private val outbox: Outbox, private val clock: ServerClock, private val planned: PlannedPaymentUseCases) {
    fun observe(): Flow<List<CardView>> = combine(db.cards().observe(), db.ledger().observeAccounts(), db.plans().observePayments(), combine(db.plans().observeOccurrences(), db.pockets().observePocketed()) { o, p -> o to p }) { cards, accounts, payments, (occurrences, pocketed) ->
        val today = planned.today()
        val byId = accounts.associateBy { it.id }
        val fees = payments.filter { it.cardId != null }.associateBy { it.cardId }
        val inPockets = pocketed.associate { it.accountId to it.amountMinor }
        cards.mapNotNull { view(it, byId, fees[it.id], occurrences, today, inPockets) }.sortedWith(compareBy({ it.kind }, { it.name.lowercase() }))
    }

    private fun view(card: CardEntity, accounts: Map<String, AccountEntity>, fee: PlannedPaymentEntity?, occurrences: List<OccurrenceEntity>, today: LocalDate, inPockets: Map<String, Long>): CardView? {
        val account = card.accountId?.let(accounts::get)
        val charged = if (card.kind == CardKind.CREDIT.code) accounts[card.id] else account
        val name = card.name ?: charged?.name ?: return null
        if (fee == null || charged == null) return CardView(card, name, account, charged)
        val pending = occurrences.filter { it.plannedPaymentId == fee.id && it.state == "pending" }.map { FeeCharge(it.id, LocalDate.parse(it.dueDate), fee.amountMinor) }
        // BR-ACC-004, BR-ACC-032: a credit card spends up to its limit, and no account what its pockets hold.
        val available = Pockets.availableMinor(charged.balanceMinor, inPockets[charged.id] ?: 0) + if (card.kind == CardKind.CREDIT.code) charged.creditLimitMinor ?: 0 else 0
        return CardView(card, name, account, charged, fee, Cards.owed(pending, today, available), pending.map { it.dueDate }.filter { it > today }.minOrNull())
    }

    private suspend fun write(name: String, block: suspend () -> RuleResult<String>): RuleResult<String> = safely(name) {
        try {
            db.withTransaction { block().also { if (it is RuleResult.Rejected) throw Rejection(it) } }
        } catch (e: Rejection) {
            e.result
        }
    }

    private fun <T> RuleResult<T>.orStop(): T = when (this) { is RuleResult.Ok -> value; is RuleResult.Rejected -> throw Rejection(this) }
    private fun stop(rule: String, reason: String): Nothing = throw Rejection(RuleResult.rejected(rule, reason) as RuleResult.Rejected)

    /** BR-ACC-027: a debit card needs a savings or checking account that is enabled; so does a newly chosen one of a credit card. */
    private suspend fun checkAccount(kind: CardKind, accountId: String?, current: String?) {
        val account = accountId?.let { db.ledger().account(it) ?: stop("BR-XCT-008", "the account no longer exists") }
        Cards.checkAccount(kind, account?.let { AccountType.fromCode(it.type) }).orStop()
        if (account != null && account.disabled && (kind == CardKind.DEBIT || accountId != current)) stop("BR-ACC-026", "account_disabled")
    }

    private suspend fun send(type: String, card: CardEntity) =
        outbox.enqueue(type, card.id, buildJsonObject { put("id", card.id); put("name", card.name.orEmpty()); put("accountId", card.accountId) }, clock.now())

    /** FR-ACC-022, FR-ACC-025: a debit card and, when it has one, its handling fee. */
    suspend fun createDebit(name: String, accountId: String?, fee: FeeInput? = null, id: String = UUID.randomUUID().toString()): RuleResult<String> = write("cards.create") {
        val checked = Cards.checkName(name).orStop()
        checkAccount(CardKind.DEBIT, accountId, null)
        val card = CardEntity(id, CardKind.DEBIT.code, checked, accountId)
        db.cards().upsert(card)
        send("CreateCard", card)
        if (fee != null) setFee(id, fee).orStop()
        RuleResult.ok(id)
    }

    /** FR-ACC-022: the name of a debit card and the account of any card; the fee of a debit card follows it (BR-ACC-030). */
    suspend fun update(id: String, name: String, accountId: String?): RuleResult<String> = write("cards.update") {
        val card = db.cards().card(id) ?: stop("BR-XCT-008", "the card no longer exists")
        val kind = CardKind.fromCode(card.kind)
        val checked = if (kind == CardKind.DEBIT) Cards.checkName(name).orStop() else null
        checkAccount(kind, accountId, card.accountId)
        val fee = db.cards().fee(id)
        if (kind == CardKind.DEBIT && fee != null && fee.accountId != accountId) {
            if (db.ledger().account(accountId!!)?.currency != fee.currency) stop("BR-ACC-030", "currency")
            db.plans().upsertPayment(fee.copy(accountId = accountId))
        }
        val changed = card.copy(name = checked, accountId = accountId)
        db.cards().upsert(changed)
        send("UpdateCard", changed)
        RuleResult.ok(id)
    }

    /** FR-ACC-022: a debit card goes with its fee; what was recorded stays. A credit card goes with its own record. */
    suspend fun delete(id: String): RuleResult<String> = write("cards.delete") {
        val card = db.cards().card(id) ?: stop("BR-XCT-008", "the card no longer exists")
        if (card.kind == CardKind.CREDIT.code) stop("BR-ACC-027", "credit")
        db.cards().fee(id)?.let { fee ->
            db.plans().deleteTags(fee.id)
            db.plans().deleteOccurrencesOf(fee.id)
            db.plans().deletePayment(fee.id)
        }
        db.cards().delete(id)
        outbox.enqueue("DeleteCard", id, buildJsonObject { put("id", id) }, clock.now())
        RuleResult.ok(id)
    }

    /** The category a fee starts with: the one of charges, while the user keeps it. */
    private suspend fun feeCategory(): String = db.ledger().categoryIdByKey("financial_expenses_fees") ?: db.ledger().categoryIdByKey("financial_expenses")
        ?: db.ledger().categories().firstOrNull { it.type == "expense" }?.id ?: stop("BR-TRX-003", "category required")

    /** FR-ACC-025: gives a card its handling fee, or changes the one it has; null takes it away. What was paid stays. */
    suspend fun setFee(cardId: String, fee: FeeInput?): RuleResult<String> = write("cards.fee") {
        val card = db.cards().card(cardId) ?: stop("BR-XCT-008", "the card no longer exists")
        val current = db.cards().fee(cardId)
        if (fee == null) return@write if (current == null) RuleResult.ok(cardId) else planned.delete(current.id)
        val credit = card.kind == CardKind.CREDIT.code
        val account = db.ledger().account(if (credit) cardId else card.accountId!!) ?: stop("BR-XCT-008", "the account no longer exists")
        val input = PlannedPaymentInput(
            id = current?.id ?: UUID.randomUUID().toString(), type = TransactionType.EXPENSE, name = fee.name, categoryId = current?.categoryId ?: feeCategory(),
            accountId = account.id, amountMinor = fee.amountMinor, currency = account.currency, description = current?.description, counterpartyId = current?.counterpartyId,
            paymentMethod = current?.let { PaymentMethod.fromCode(it.paymentMethod) } ?: if (credit) PaymentMethod.CREDIT_CARD else PaymentMethod.BANK_TRANSFER,
            tagIds = current?.let { db.plans().tagsOf(it.id) }.orEmpty(), paymentDate = fee.firstCharge, recurrence = fee.frequency.recurrence(fee.firstCharge),
            reminders = if (current == null) listOf("same_day") else current.reminders?.split(',')?.filter { it.isNotEmpty() }, reminder = current?.reminder ?: "same_day", cardId = cardId,
        )
        if (current == null) planned.create(input) else planned.update(input)
    }

    /**
     * FR-ACC-026, BR-ACC-031: pays what is owed of the fee, one expense for each charge, the oldest first, as far as the
     * money of the account goes. What does not fit goes on being owed.
     */
    suspend fun payOwed(cardId: String): RuleResult<FeePaid> = safely("cards.pay") {
        val fee = db.cards().fee(cardId) ?: return RuleResult.rejected("BR-XCT-008", "the fee no longer exists")
        val card = db.cards().card(cardId) ?: return RuleResult.rejected("BR-XCT-008", "the card no longer exists")
        val owed = view(card, db.ledger().observeAccountsOnce().associateBy { it.id }, fee, db.plans().occurrencesOf(fee.id), planned.today(), db.pockets().pocketedByAccount())?.owed ?: return RuleResult.rejected("BR-XCT-008", "the account no longer exists")
        if (owed.charges.isEmpty()) return RuleResult.rejected("BR-ACC-031", "nothing_owed")
        if (owed.covered.isEmpty()) return RuleResult.rejected("BR-ACC-031", "not_enough")
        var paid = 0
        for (charge in owed.covered) {
            when (val r = planned.confirm(charge.id)) {
                is RuleResult.Ok -> paid++
                is RuleResult.Rejected -> return if (paid == 0) r else RuleResult.ok(FeePaid(paid, owed.charges.size))
            }
        }
        RuleResult.ok(FeePaid(paid, owed.charges.size))
    }
}
