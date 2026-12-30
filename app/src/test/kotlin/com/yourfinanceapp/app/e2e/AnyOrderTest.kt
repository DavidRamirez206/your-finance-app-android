package com.yourfinanceapp.app.e2e

import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.CardPartInput
import com.yourfinanceapp.app.budgets.domain.BudgetInput
import com.yourfinanceapp.app.cards.domain.FeeInput
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.goals.domain.GoalInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.pockets.domain.PocketInput
import com.yourfinanceapp.app.transactions.domain.CardPaymentInput
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.account.CardBilling
import com.yourfinanceapp.rules.account.CardCharging
import com.yourfinanceapp.rules.account.CardPart
import com.yourfinanceapp.rules.account.CardPay
import com.yourfinanceapp.rules.account.CardPayments
import com.yourfinanceapp.rules.account.CardStatement
import com.yourfinanceapp.rules.account.InstallmentsChange
import com.yourfinanceapp.rules.account.TermChange
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.card.FeeFrequency
import com.yourfinanceapp.rules.counterparty.CounterpartyKind
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtSource
import com.yourfinanceapp.rules.interest.PlanMethod
import com.yourfinanceapp.rules.interest.PrepayMode
import com.yourfinanceapp.rules.interest.RateType
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.OriginalAmount
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.ledger.Transactions
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import java.math.BigDecimal
import java.time.Duration
import java.time.LocalDate
import java.util.UUID
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Actions nobody wrote down in an order: each seed mixes them at random, several without connection at a time, on days
 * that go from a month ago to today. What the phone accepted the server must accept too, with the same result, and no
 * account ends below what its rules allow. `YFA_E2E_SEEDS` runs others, such as `100-130`.
 */
@RunWith(RobolectricTestRunner::class)
class AnyOrderTest : MirroredTest() {
    private lateinit var random: Random
    private val done = mutableListOf<String>()
    /** How often each action was accepted: one that never is proves nothing. */
    private val accepted = java.util.TreeMap<String, Int>()
    private val refused = java.util.TreeMap<String, Int>()

    private fun chance(percent: Int) = random.nextInt(100) < percent
    private fun amount(most: Int = 300_000) = random.nextLong(1, most.toLong()) * 100 + if (chance(20)) random.nextLong(100) else 0
    private fun <T> List<T>.any(): T? = if (isEmpty()) null else this[random.nextInt(size)]
    private fun name() = "N" + random.nextInt(100_000)

    private suspend fun accounts(debts: Boolean = true) = ana.db.ledger().observeAccountsOnce().filter { debts || !AccountType.fromCode(it.type).isDebt }
    private suspend fun movements() = ana.db.home().latest(500)
    private suspend fun plan(): String? = ana.db.plans().payments().filter { it.installmentPlanId == null }.any()?.id
    private suspend fun tags(): List<String> = ana.db.ledger().tags().map { it.id }.filter { chance(40) }
    private suspend fun contact(): String? = ana.db.counterparties().all().any()?.id?.takeIf { chance(50) }
    private suspend fun kind(type: TransactionType): String = ana.db.ledger().categories().filter { it.type == type.code && it.visible }.any()!!.id

    private suspend fun input(type: TransactionType): TransactionInput? {
        if (type == TransactionType.TRANSFER) {
            val from = accounts().any() ?: return null; val to = accounts().filter { it.id != from.id }.any() ?: return null
            return TransactionInput(type = type, amountMinor = amount(), sourceAccountId = from.id, destinationAccountId = to.id, destinationAmountMinor = if (from.currency == to.currency) null else amount(), paymentMethod = PaymentMethod.BANK_TRANSFER,
                installments = if (from.type == "credit_card") random.nextInt(1, 7) else 1, occurredOn = day())
        }
        val account = accounts(debts = type == TransactionType.EXPENSE).filter { it.type !in setOf("loan", "mortgage") }.any() ?: return null
        val debit = ana.db.cards().of(account.id).filter { it.name != null }.any()
        val method = Transactions.paymentMethods(type, AccountType.fromCode(account.type), debit != null).any() ?: return null
        val credit = account.type == "credit_card"
        val installments = if (credit) random.nextInt(1, 13) else 1
        return TransactionInput(type = type, amountMinor = amount(), accountId = account.id, categoryId = kind(type), paymentMethod = method, installments = installments,
            interestFree = credit && installments > 1 && chance(30), interestInOne = credit && installments == 1 && chance(30), debitCardId = debit?.id?.takeIf { method == PaymentMethod.DEBIT_CARD },
            note = name().takeIf { chance(30) }, tagIds = tags(), counterpartyId = contact(), occurredOn = day(),
            original = if (chance(20)) OriginalAmount(amount(500), if (account.currency == "COP") "USD" else "COP") else null)
    }

    private suspend fun day(): LocalDate? = ana.planned.today().minusDays(random.nextLong(0, 20)).takeIf { chance(20) }

    private val actions: List<Pair<String, suspend () -> RuleResult<*>?>> = listOf(
        "account" to { val type = AccountType.entries.random(random); ana.accounts.create(AccountInput(name = name(), description = "", type = type, currency = if (chance(25)) "USD" else "COP", color = "#2E7D32",
            initialBalanceMinor = if (chance(40)) 0 else if (type.isDebt) -amount(3_000_000) else amount(3_000_000), creditLimitMinor = 9_000_000_00L.takeIf { type == AccountType.CREDIT_CARD }, interestRate = BigDecimal("2.1594").takeIf { type.isDebt },
            rateType = RateType.MV.takeIf { type.isDebt }, termMonths = random.nextInt(2, 40).takeIf { type == AccountType.LOAN || type == AccountType.MORTGAGE }).withDays()) },
        "change account" to { accounts().any()?.let { a -> ana.accounts.update(AccountInput(id = a.id, name = name(), description = name(), type = if (chance(70)) AccountType.fromCode(a.type) else AccountType.entries.random(random), currency = a.currency, color = "#1A2B3C",
            initialBalanceMinor = a.initialBalanceMinor, creditLimitMinor = a.creditLimitMinor?.let { if (chance(50)) it else amount(9_000_000) }, interestRate = BigDecimal("1.9999").takeIf { AccountType.fromCode(a.type).isDebt }, rateType = RateType.MV.takeIf { AccountType.fromCode(a.type).isDebt }).withDays(), pendingToo = chance(50)) } },
        "days of a card" to { creditCard()?.let { c -> ana.accounts.update(AccountInput(id = c.id, name = c.name, description = c.description, type = AccountType.CREDIT_CARD, currency = c.currency, color = c.color, initialBalanceMinor = c.initialBalanceMinor, creditLimitMinor = c.creditLimitMinor,
            interestRate = BigDecimal(if (chance(70)) "2.1594" else "1.5"), rateType = RateType.MV, cashAdvanceRate = BigDecimal("2.2001").takeIf { chance(70) }).withDays(), pendingToo = chance(50)) } },
        "close account" to { accounts().filter { chance(10) || it.balanceMinor == 0L }.any()?.let { ana.accounts.disable(it.id) } },
        "open account" to { ana.db.planning().accounts().filter { it.disabled }.any()?.let { ana.accounts.enable(it.id) } },
        "close account" to { accounts().filter { chance(10) || it.balanceMinor == 0L }.any()?.let { ana.accounts.disable(it.id) } },
        "open account" to { ana.db.planning().accounts().filter { it.disabled }.any()?.let { ana.accounts.enable(it.id) } },
        "how a card charges" to { accounts().filter { chance(10) || it.type == "credit_card" }.any()?.let { ana.accounts.setCharging(it.id, charging(), pendingToo = chance(60)) } },
        "how a card charges" to { accounts().filter { it.type == "credit_card" }.any()?.let { ana.accounts.setCharging(it.id, charging(), pendingToo = chance(60)) } },
        "delete account" to { accounts().any()?.let { ana.accounts.delete(it.id) } },
        "debit card" to { accounts().any()?.let { a -> ana.cards.createDebit(name(), a.id, if (chance(40)) FeeInput(name(), amount(20_000), ana.planned.today().plusDays(random.nextLong(0, 28)).let { if (it.dayOfMonth > 28) it.withDayOfMonth(28) else it }, FeeFrequency.MONTHLY) else null) } },
        "move card" to { ana.db.cards().all().filter { it.name != null }.any()?.let { c -> ana.cards.update(c.id, name(), accounts().any()?.id) } },
        "delete card" to { ana.db.cards().all().filter { it.name != null }.any()?.let { ana.cards.delete(it.id) } },
        "income" to { input(TransactionType.INCOME)?.let { ana.transactions.record(it) } },
        "income" to { input(TransactionType.INCOME)?.let { ana.transactions.record(it) } },
        "expense" to { input(TransactionType.EXPENSE)?.let { ana.transactions.record(it) } },
        "expense" to { input(TransactionType.EXPENSE)?.let { ana.transactions.record(it) } },
        "expense" to { input(TransactionType.EXPENSE)?.let { ana.transactions.record(it) } },
        "transfer" to { input(TransactionType.TRANSFER)?.let { ana.transactions.record(it) } },
        "transfer with cost" to { input(TransactionType.TRANSFER)?.let { ana.transactions.recordTransfer(it, amount(5_000)) } },
        "correct" to { correction() },
        "correct" to { correction() },
        "classify" to { movements().any()?.let { t -> ana.transactions.reclassify(t.id, name(), if (t.type == "transfer") null else kind(TransactionType.fromCode(t.type)), tags()) } },
        "delete movement" to { movements().take(5).any()?.let { t -> if (t.origin == "debt") ana.debts.deleteMovement(t.id) else ana.transactions.delete(t.id) } },
        "delete movement" to { movements().take(5).any()?.let { t -> if (t.origin == "debt") ana.debts.deleteMovement(t.id) else ana.transactions.delete(t.id) } },
        "refund" to { movements().filter { it.type == "expense" }.any()?.let { ana.transactions.refund(it.id, minOf(amount(50_000), it.amountMinor), cashback = chance(30)) } },
        "card cashback" to { accounts().filter { it.type == "credit_card" }.any()?.let { ana.transactions.cardCashback(it.id, amount(5_000)) } },
        "pocket" to { accounts().any()?.let { ana.pockets.create(PocketInput(it.id, name(), "#2E7D32", "cat_finance_savings", incomePercent = BigDecimal(random.nextInt(1, 6000)).movePointLeft(2).takeIf { chance(60) })) } },
        "change pocket" to { ana.db.pockets().all().any()?.let { ana.pockets.update(PocketInput(it.accountId, name(), it.color, it.icon, id = it.id, incomePercent = BigDecimal(random.nextInt(1, 6000)).movePointLeft(2).takeIf { chance(60) })) } },
        "put in pocket" to { ana.db.pockets().all().any()?.let { ana.pockets.put(it.id, amount(50_000)) } },
        "take from pocket" to { ana.db.pockets().all().filter { it.amountMinor > 0 }.any()?.let { ana.pockets.take(it.id, random.nextLong(1, it.amountMinor + 1)) } },
        "delete pocket" to { ana.db.pockets().all().any()?.let { ana.pockets.delete(it.id) } },
        "contact" to { ana.people.create(name(), "Prueba", kind = CounterpartyKind.entries.random(random)) },
        "rename contact" to { ana.db.counterparties().all().any()?.let { ana.people.rename(it.id, name(), "Prueba", CounterpartyKind.ofOrNull(it.kind)!!) } },
        "delete contact" to { ana.db.counterparties().all().any()?.let { ana.people.delete(it.id) } },
        "debt" to { val existed = chance(40); val account = accounts().any(); val currency = listOf("COP", "USD").random(random); ana.debts.create(DebtInput(kind = DebtKind.entries.random(random), counterpartyId = ana.db.counterparties().all().filter { it.kind != "bank" }.any()?.id.orEmpty(), accountId = account?.id.orEmpty(), amountMinor = amount(),
            currency = currency, accountAmountMinor = amount().takeIf { account?.currency != currency }, dueDate = ana.planned.today().plusDays(random.nextLong(0, 60)).takeIf { chance(60) }, monthlyRate = BigDecimal("1.2345").takeIf { chance(30) }, existed = existed)) },
        "bank loan" to { ana.db.counterparties().all().filter { it.kind == "bank" }.any()?.let { ana.debts.create(DebtInput(kind = DebtKind.BORROWED, counterpartyId = it.id, accountId = accounts().any()?.id.orEmpty(), amountMinor = amount(5_000_000),
            currency = null, dueDate = null, source = DebtSource.BANK_LOAN, interestRate = BigDecimal("29.2230"), rateType = RateType.EA, termMonths = random.nextInt(2, 40), insuranceMinor = amount(3_000).takeIf { chance(50) } ?: 0)) } },
        "repay" to { ana.db.planning().debts().filter { it.status == "active" }.any()?.let { val account = accounts().any()!!; ana.debts.addRecord(DebtRecordInput(debtId = it.id, action = DebtAction.REPAY, accountId = account.id, accountAmountMinor = amount().takeIf { _ -> account.currency != it.currency }, amountMinor = if (chance(30)) it.outstandingMinor else random.nextLong(1, it.outstandingMinor + 1))) } },
        "lend more" to { ana.db.planning().debts().any()?.let { val account = accounts().any()!!; ana.debts.addRecord(DebtRecordInput(debtId = it.id, action = DebtAction.INCREASE, accountId = account.id, accountAmountMinor = amount().takeIf { _ -> account.currency != it.currency }, amountMinor = amount(50_000))) } },
        "extend debt" to { ana.db.planning().debts().any()?.let { ana.debts.extend(it.id, ana.planned.today().plusDays(random.nextLong(1, 200))) } },
        "forgive" to { ana.db.planning().debts().filter { chance(20) || (it.kind == "lent" && it.status == "active") }.any()?.let { ana.debts.forgive(it.id, undo = chance(20)) } },
        "delete debt" to { ana.db.planning().debts().filter { chance(20) || it.existed }.any()?.let { ana.debts.deleteDebt(it.id) } },
        "plan" to { TransactionType.entries.random(random).let { type -> input(type)?.let { i -> ana.planned.create(planned(type, i)) } } },
        "change plan" to { plan()?.let { id -> ana.db.plans().payment(id)!!.let { p -> TransactionType.fromCode(p.type).let { type -> input(type)?.let { i -> ana.planned.update(planned(type, i).copy(id = id)) } } } } },
        "pay plan" to { plan()?.let { id -> pending(id).minByOrNull { it.dueDate }?.let { ana.planned.confirm(it.id) } } },
        "pay plan" to { plan()?.let { id -> pending(id).minByOrNull { it.dueDate }?.let { ana.planned.confirm(it.id, amountMinor = amount(80_000)) } } },
        "skip plan" to { plan()?.let { id -> pending(id).minByOrNull { it.dueDate }?.let { ana.planned.skip(it.id) } } },
        "delete plan" to { plan()?.let { ana.planned.delete(it) } },
        "pay installment" to { ana.db.plans().pending().filter { it.principalMinor != null }.distinctBy { it.plannedPaymentId }.any()?.let { ana.planned.payInstallment(it.id, accounts(debts = false).any()?.id.orEmpty()) } },
        "pay installment" to { ana.db.plans().pending().filter { it.principalMinor != null }.distinctBy { it.plannedPaymentId }.any()?.let { ana.planned.payInstallment(it.id, accounts(debts = false).any()?.id.orEmpty()) } },
        "pay ahead" to { ana.db.plans().pending().filter { it.principalMinor != null }.any()?.let { ana.planned.prepay(it.plannedPaymentId, accounts(debts = false).any()?.id.orEmpty(), amount(400_000), PrepayMode.entries.random(random)) } },
        "pay card" to { cardPayment() },
        "pay card" to { cardPayment() },
        "pay card" to { cardPayment() },
        "card statement" to { statement() },
        "into installments" to { deferral() },
        "into installments" to { deferral() },
        "other installments" to { cardPlan()?.let { ana.cardDebts.change(it, InstallmentsChange(random.nextInt(1, 37), interest = chance(70), ratePercent = rate())) } },
        "without installments again" to { cardPlan()?.let { ana.cardDebts.takeBack(it) } },
        "new term" to { creditCard()?.let { ana.cardDebts.putInNewTerm(it.id, TermChange(random.nextInt(2, 37), rate()), UUID.randomUUID().toString()) } },
        "fee of a card" to { creditCard()?.let { ana.cards.setFee(it.id, FeeInput(name(), amount(20_000), ana.planned.today().plusDays(random.nextLong(0, 28)).let { day -> if (day.dayOfMonth > 28) day.withDayOfMonth(28) else day }, FeeFrequency.MONTHLY)) } },
        "pay fee" to { ana.db.cards().all().any()?.let { ana.cards.payOwed(it.id) } },
        "tag" to { ana.tags.create(name(), "#112233") },
        "change tag" to { ana.db.ledger().tags().any()?.let { ana.tags.update(it.id, name(), "#445566") } },
        "change category" to { ana.db.ledger().categories().filter { it.parentId == null || chance(20) }.filter { it.defaultKey == null || chance(10) }.any()?.let { ana.categories.update(it.id, name().takeIf { _ -> it.defaultKey == null }, it.nature ?: "need", it.icon, type = it.type, both = chance(30)) } },
        "delete tag" to { ana.db.ledger().tags().filter { chance(20) || ana.db.ledger().transactionsWithTag(it.id) == 0L }.any()?.let { ana.tags.delete(it.id) } },
        "category" to { ana.categories.create(name(), "cat_other_box", type = "expense") },
        "delete category" to { ana.db.ledger().categories().filter { it.defaultKey == null }.any()?.let { ana.categories.delete(it.id) } },
        "budget" to { ana.budgets.create(budget()) },
        "change budget" to { ana.db.planning().budgets().any()?.let { ana.budgets.update(it.id, budget()) } },
        "delete budget" to { ana.db.planning().budgets().any()?.let { ana.budgets.delete(it.id) } },
        "goal" to { ana.goals.create(goal()) },
        "change goal" to { ana.db.planning().goals().any()?.let { ana.goals.update(it.id, goal()) } },
        "delete goal" to { ana.db.planning().goals().any()?.let { ana.goals.delete(it.id) } },
    )

    /** One the app lets the user correct, most times in the accounts it had. */
    private suspend fun correction(): RuleResult<*>? {
        val t = movements().take(20).filter { chance(10) || ana.transactions.actions(it.id).fullEdit }.any() ?: return null
        val tries = List(12) { input(TransactionType.fromCode(t.type)) }.filterNotNull()
        val same = tries.filter { it.accountId == t.accountId && it.sourceAccountId == t.sourceAccountId && it.destinationAccountId == t.destinationAccountId }
        return (same.takeIf { chance(75) }?.any() ?: tries.any())?.let { ana.transactions.edit(it.copy(id = t.id)) }
    }

    private fun charging(): CardCharging {
        fun number() = random.nextInt(1, 61).takeIf { chance(40) }
        return CardCharging(PlanMethod.entries.random(random).takeIf { chance(80) }, firstInterestFree = chance(40), number(), number(), number(), interestInOne = chance(30))
    }

    private suspend fun creditCard(): AccountEntity? = accounts().filter { it.type == "credit_card" }.any()
    private suspend fun cardPlan(): String? { val cards = accounts().filter { it.type == "credit_card" }.map { it.id }; return ana.db.plans().payments().filter { it.installmentPlanId != null && it.accountId in cards }.any()?.id }
    private fun rate() = BigDecimal(listOf("0.9", "1.75", "2.5").random(random)).takeIf { chance(20) }
    private fun AccountInput.withDays() = if (type != AccountType.CREDIT_CARD || chance(25)) this else copy(cutoffDay = random.nextInt(1, 32), paymentDay = random.nextInt(1, 32))

    /** All of it, a part, more or everything that is owed; the bank may have charged something besides, now or always (FR-ACC-042, FR-ACC-044). */
    private suspend fun cardPayment(): RuleResult<*>? {
        val card = creditCard() ?: return null; val payer = accounts(debts = false).any() ?: return null
        val kind = random.nextInt(6); val share = random.nextDouble(); val more = amount(); val mode = PrepayMode.entries.random(random); val first = random.nextInt(8); val charged = chance(30)
        val out = amount(500) to amount(50)
        suspend fun pay(): RuleResult<String> {
            val book = ana.accounts.cardBook(card.id)!!
            val asked = book.payments.firstOrNull()?.amountMinor ?: return RuleResult.rejected("BR-ACC-044", "nothing")
            val amount = when (kind) { 0, 1, 2 -> asked; 3 -> 1 + (asked * share).toLong(); 4 -> asked + more; else -> CardPayments.everythingMinor(book) }
            val said = CardPay(amount, mode, (book.charges.map { it.id } + CardPayments.REST).getOrNull(first), if (charged) CardBilling.read(book, amount)?.billed else null)
            val paid = (CardPayments.pay(book, said) as? RuleResult.Ok)?.value?.takeIf { payer.currency != card.currency }
            return ana.transactions.payCard(CardPaymentInput(card.id, payer.id, said, asked, out.first.takeIf { paid != null && paid.transferMinor > 0 }, out.second.takeIf { paid != null && paid.interestMinor + paid.lateInterestMinor > 0 }))
        }
        val learned = charging().takeIf { chance(15) } ?: return pay()
        return ana.accounts.learnCharging(card.id, learned) { pay() }
    }

    /** What its last statement asks for, or what was calculated of it again (FR-ACC-043). */
    private suspend fun statement(): RuleResult<*>? {
        val card = creditCard() ?: return null; val book = ana.accounts.cardBook(card.id)?.takeIf(CardBilling::asks) ?: return null
        val asked = CardStatement.calculatedMinor(book)
        if (chance(20)) return ana.accounts.sayStatement(card.id, null, asked)
        return ana.accounts.sayStatement(card.id, CardBilling.readStatement(book, (asked + amount(20_000) * if (chance(70)) 1 else -1).coerceAtLeast(1)) ?: return null, asked)
    }

    /** A purchase or cash advance recorded in one, or a part of what is owed without them (FR-ACC-038). */
    private suspend fun deferral(): RuleResult<*>? {
        val card = creditCard() ?: return null
        val bought = movements().filter { (it.accountId == card.id && it.type == "expense" || it.sourceAccountId == card.id) && it.installments == 1 }.any()?.id?.takeIf { chance(60) }
        val owed = ana.cardDebts.deferrable(card.id, bought)?.owedMinor ?: return null
        val many = random.nextInt(1, 37).takeIf { chance(75) }
        return ana.cardDebts.put(CardPartInput(card.id, CardPart(if (chance(60)) owed else random.nextLong(1, owed + 1), paidMinor = if (many == null) amount(200_000) else null, installments = many, advance = bought == null && chance(30), ratePercent = rate(), monthPaid = chance(20)), bought, name().takeIf { bought == null && chance(60) }))
    }

    private suspend fun budget() = BudgetInput(name(), null, BudgetPeriod.MONTHLY, amountMinor = amount(), currency = "COP", categoryIds = listOf(kind(TransactionType.EXPENSE)), accountIds = accounts().map { it.id }.filter { chance(30) }, tagIds = tags())

    private suspend fun goal() = GoalInput(name(), null, amount(), "COP", 0, ana.planned.today().plusDays(30), "#2E7D32", "cat_finance_savings", accountIds = accounts(debts = false).map { it.id }.filter { chance(15) }, pocketIds = ana.db.pockets().all().map { it.id }.filter { chance(15) })

    private suspend fun planned(type: TransactionType, i: TransactionInput) = PlannedPaymentInput(type = type, name = name(), categoryId = i.categoryId, accountId = i.accountId ?: i.sourceAccountId!!, destinationAccountId = i.destinationAccountId,
        amountMinor = i.amountMinor, currency = ana.db.ledger().account(i.accountId ?: i.sourceAccountId!!)!!.currency.let { own -> if (chance(20)) "USD" else own }, paymentMethod = i.paymentMethod!!, counterpartyId = i.counterpartyId, tagIds = i.tagIds, debitCardId = i.debitCardId, paymentDate = ana.planned.today().plusDays(random.nextLong(0, 40)),
        recurrence = if (chance(60)) RecurrenceSpec(listOf("week", "month", "year").random(random), end = "never") else null)

    /** What is true of every account whatever happened (BR-ACC-004, BR-ACC-032). */
    private suspend fun sound() = accounts().forEach { a ->
        val type = AccountType.fromCode(a.type); val last = ana.db.ledger().latestEntry(a.id)
        val held = ana.db.pockets().pocketedMinor(a.id)
        if (last != null && last.balanceAfterMinor != a.balanceMinor) found += "${a.name} ${a.type} holds ${a.balanceMinor} and its last movement left ${last.balanceAfterMinor}"
        if (a.balanceMinor != a.initialBalanceMinor + ana.db.ledger().entries(a.id).filter { !it.deleted }.sumOf { it.deltaMinor }) found += "${a.name} ${a.type} holds ${a.balanceMinor}, not what its movements add up to"
        if (!type.isDebt && a.balanceMinor < held) found += "${a.name} holds ${a.balanceMinor} with $held in its pockets"
        if (type == AccountType.CREDIT_CARD && a.balanceMinor < -a.creditLimitMinor!!) found += "${a.name} owes more than its limit"
    }

    /** All the phone holds and what waits to be uploaded. */
    private suspend fun left() = ana.holds() + ("waiting" to ana.db.outbox().all().associate { it.commandId to "${it.type} ${it.payload}" })

    private suspend fun same(before: Map<String, Map<String, String>>, what: String) {
        val after = left()
        before.keys.filter { before[it] != after[it] }.forEach { table ->
            val a = before.getValue(table); val b = after.getValue(table)
            found += "$what left something in $table: ${(a.keys + b.keys).filter { a[it] != b[it] }.take(4).map { "$it ${a[it]} -> ${b[it]}" }}"
        }
    }

    private fun seeds(): List<Int> = System.getenv("YFA_E2E_SEEDS")?.takeIf { it.isNotBlank() }?.split("-")?.map { it.toInt() }?.let { (it.first()..it.last()).toList() } ?: (1..6).toList()

    @Test
    fun `whatever is done, in any order, ends the same everywhere`() = histories(actions, days = 30, hours = 12) {
        assertEquals("Done", ana.currencies.add("USD")::class.simpleName)
        ok(ana.accounts.create(AccountInput(name = "Dollars", description = "", type = AccountType.SAVINGS, currency = "USD", color = "#2E7D32", initialBalanceMinor = 3_000_00)))
        open("Main", 5_000_000_00); open("Cash", 1_000_000_00, AccountType.CASH); card(owed = 200_000_00)
        ok(ana.people.create("Luis", "Prueba")); ok(ana.people.createBank("First bank"))
    }

    /** Eight months, in which statements are closed, paid, forgotten and corrected (FR-ACC-035 to FR-ACC-044). */
    @Test
    fun `whatever is done with credit cards, month after month, ends the same everywhere`() = histories(actions.filter { it.first in OF_CARDS }, days = 240, hours = 24 * 14) {
        assertEquals("Done", ana.currencies.add("USD")::class.simpleName)
        ok(ana.accounts.create(AccountInput(name = "Dollars", description = "", type = AccountType.SAVINGS, currency = "USD", color = "#2E7D32", initialBalanceMinor = 9_000_00)))
        open("Main", 9_000_000_00); card(owed = 200_000_00)
        ok(ana.accounts.create(AccountInput(name = "Plain", description = "", type = AccountType.CREDIT_CARD, currency = "COP", color = "#1A2B3C", creditLimitMinor = 6_000_000_00, interestRate = BigDecimal("2"), rateType = RateType.MV)))
    }

    /** One history for each seed: [begin] is [days] ago, and up to [hours] go by between what is sent at once. */
    private fun histories(actions: List<Pair<String, suspend () -> RuleResult<*>?>>, days: Long, hours: Long, begin: suspend () -> Unit) {
        val failed = mutableListOf<String>()
        seeds().forEach { seed ->
            random = Random(seed); done.clear()
            if (seed != seeds().first()) { ana.db.close(); tablet.db.close(); phones() }
            runBlocking {
                ana.behind = Duration.ofDays(days)
                begin()
                var step = 0
                while (step < STEPS && found.isEmpty()) {
                    val problem = runCatching {
                        repeat(random.nextInt(1, 7)) {
                            val (what, act) = actions.random(random); step++
                            val before = left()
                            // The app tries each change before asking (BR-XCT-010): sometimes the answer is no.
                            if (chance(15)) {
                                ana.db.dryRun { act() ?: RuleResult.rejected("", "nothing to do") }
                                same(before, "$what, asked and declined")
                                return@repeat
                            }
                            val result = act()
                            if (result is RuleResult.Rejected) same(before, "$what, refused ${result.violation.ruleId}")
                            when (result) {
                                null -> Unit
                                is RuleResult.Ok -> { done += "${ana.planned.today()} $what ${result.value}"; accepted.merge(what, 1, Int::plus); sound() }
                                is RuleResult.Rejected -> { done += "($what: ${result.violation.ruleId} ${result.violation.detail})"; refused.merge("$what: ${result.violation.ruleId} ${result.violation.detail}", 1, Int::plus) }
                            }
                        }
                        ana.behind = ana.behind.minusHours(random.nextLong(0, hours)).coerceAtLeast(Duration.ZERO)
                        mirrored("step $step")
                    }.exceptionOrNull()
                    if (problem != null) found += "step $step: $problem"
                }
            }
            if (found.isNotEmpty()) failed += "SEED $seed\n${found.take(12).joinToString("\n")}\nafter:\n${done.filter { !it.startsWith("(") }.takeLast(14).joinToString("\n")}"
            found.clear()
        }
        println("accepted $accepted\nrefused $refused")
        assertEquals("", failed.joinToString("\n\n"))
        // Few histories leave out the rarest actions by chance.
        if (seeds().size < 16) return
        val never = actions.map { it.first }.toSet() - accepted.keys
        assertEquals(emptySet(), never, "never accepted, because of ${refused.filterKeys { it.substringBefore(':') in never }}")
    }

    private companion object {
        const val STEPS = 120
        val OF_CARDS = setOf("how a card charges", "days of a card", "income", "expense", "transfer", "correct", "delete movement", "refund", "card cashback", "pay installment", "pay ahead", "pay card", "card statement",
            "into installments", "other installments", "without installments again", "new term", "fee of a card", "pay fee")
    }
}
