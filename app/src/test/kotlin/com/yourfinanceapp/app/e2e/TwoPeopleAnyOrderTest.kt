package com.yourfinanceapp.app.e2e

import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.debts.domain.NetSettlement
import com.yourfinanceapp.app.groups.domain.ShareInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.shopping.domain.ItemInput
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.group.SplitMode
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.planned.PlanSplit
import com.yourfinanceapp.rules.planned.RecurrenceSpec
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Two friends with a joint account, a group, a shared list and money lent to each other, who do things in any order and
 * not always with the latest data. What each phone was told step by step is what a new phone of the same person downloads,
 * and what is shared is the same for both. `YFA_E2E_SEEDS` runs other seeds, such as `100-130`.
 */
@RunWith(RobolectricTestRunner::class)
class TwoPeopleAnyOrderTest {
    private val url = System.getenv("YFA_E2E_URL").orEmpty()
    private val found = mutableListOf<String>()
    private val done = mutableListOf<String>()
    private val accepted = java.util.TreeMap<String, Int>()
    private val refused = java.util.TreeMap<String, Int>()
    private lateinit var random: Random
    private lateinit var ana: Device
    private lateinit var luis: Device
    private lateinit var house: String
    private lateinit var home: String
    private lateinit var market: String

    private fun chance(percent: Int) = random.nextInt(100) < percent
    private fun amount(most: Int = 60_000) = random.nextLong(1, most.toLong()) * 100
    private fun <T> List<T>.any(): T? = if (isEmpty()) null else this[random.nextInt(size)]
    private fun other(phone: Device) = if (phone === ana) luis else ana
    private suspend fun Device.own() = db.ledger().observeAccountsOnce().filter { it.id != house && it.ownerId == null }.any()!!.id
    private suspend fun Device.any() = if (chance(40)) house else own()
    private suspend fun Device.recorded(shared: Boolean? = null) = db.home().latest(200).filter { it.recordedBy == null && (shared == null || (it.accountId == house) == shared) }
    private suspend fun Device.occurrences() = db.plans().observeOccurrences().first().filter { o -> o.state == "pending" && db.plans().payment(o.plannedPaymentId)?.split != null }.sortedBy { it.dueDate }
    private suspend fun Device.agreed() = links.observeLinks().first().filter { it.state == "accepted" }.any()
    private suspend fun Device.event(kind: (String) -> Boolean) = links.observeLinks().first().flatMap { links.observeEvents(it.id).first() }.filter { it.state == "pending" && kind(it.kind) && it.authorId != userId }.any()
    private suspend fun Device.contact() = db.counterparties().all().first().id
    private suspend fun Device.input(type: TransactionType, account: String) = TransactionInput(type = type, amountMinor = amount(), accountId = account, categoryId = category(type), paymentMethod = PaymentMethod.CASH)

    private val actions: List<Pair<String, suspend (Device) -> Any?>> = listOf(
        "income" to { it.transactions.record(it.input(TransactionType.INCOME, it.any())) },
        "expense" to { it.transactions.record(it.input(TransactionType.EXPENSE, it.any())) },
        "expense" to { it.transactions.record(it.input(TransactionType.EXPENSE, it.any())) },
        "expense" to { it.transactions.record(it.input(TransactionType.EXPENSE, it.own())) },
        "transfer" to { p -> val inside = chance(60); p.own().let { mine -> p.transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = amount(), sourceAccountId = if (inside) mine else house, destinationAccountId = if (inside) house else mine, paymentMethod = PaymentMethod.BANK_TRANSFER)) } },
        "correct" to { p -> p.recorded().filter { it.type != "transfer" && it.origin == "manual" }.take(6).any()?.let { t -> p.transactions.edit(p.input(TransactionType.fromCode(t.type), if (chance(70)) t.accountId!! else p.any()).copy(id = t.id)) } },
        "classify" to { p -> p.recorded().filter { it.type != "transfer" }.any()?.let { t -> p.transactions.reclassify(t.id, "Note ${random.nextInt(99)}", p.category(TransactionType.fromCode(t.type)), emptyList()) } },
        "delete movement" to { p -> p.recorded().take(5).any()?.let { t -> if (t.origin == "debt") p.debts.deleteMovement(t.id) else p.transactions.delete(t.id) } },
        "delete movement" to { p -> p.db.home().latest(3).any()?.let { t -> if (t.origin == "debt") p.debts.deleteMovement(t.id) else p.transactions.delete(t.id) } },
        "refund" to { p -> p.recorded().filter { it.type == "expense" }.any()?.let { p.transactions.refund(it.id, minOf(amount(10_000), it.amountMinor)) } },
        "rename joint account" to { p -> p.db.ledger().account(house)!!.let { a -> p.accounts.update(com.yourfinanceapp.app.accounts.domain.AccountInput(id = house, name = "House ${random.nextInt(99)}", description = "", type = AccountType.fromCode(a.type), currency = a.currency, color = a.color, initialBalanceMinor = a.initialBalanceMinor)) } },
        "shared plan" to { p -> p.plans.create(p.plan(java.util.UUID.randomUUID().toString())) },
        "change shared plan" to { p -> p.db.plans().payments().filter { it.split != null }.any()?.let { old -> p.plans.update(p.plan(old.id).copy(paymentDate = java.time.LocalDate.parse(old.paymentDate))) } },
        "accept part of plan" to { p -> p.db.plans().payments().filter { it.split != null }.any()?.let { p.plans.acceptShare(it.id, p.own()) } },
        "accept part of plan" to { p -> p.db.plans().payments().filter { it.split != null }.any()?.let { p.plans.acceptShare(it.id, p.own()) } },
        "accept part of plan" to { p -> p.db.plans().payments().filter { it.split != null }.any()?.let { p.plans.acceptShare(it.id, p.own()) } },
        "pay my part" to { p -> p.occurrences().take(4).any()?.let { p.plans.confirmShare(it.id) } },
        "pay my part" to { p -> p.occurrences().take(4).any()?.let { p.plans.confirmShare(it.id) } },
        "pay shared plan" to { p -> p.occurrences().take(4).any()?.let { p.plans.pay(it.id, amountMinor = amount().takeIf { chance(30) }) } },
        "skip shared plan" to { p -> (if (chance(80)) ana else p).let { p -> p.occurrences().take(4).any()?.let { p.planned.skip(it.id) } } },
        "delete shared plan" to { p -> if (chance(60)) p.db.plans().payments().filter { it.split != null }.any()?.let { p.plans.delete(it.id) } else null },
        "share accounts with group" to { p -> p.groups.shareAccount(home, p.own()) },
        "stop sharing with group" to { p -> p.groups.observeShares(home).first().any()?.let { p.groups.stopSharing(home, it.accountId) } },
        "expense of group" to { p -> p.recorded(shared = false).filter { it.type == "expense" }.any()?.let { p.groups.attachExpense(it.id, home) } },
        "split" to { p -> p.recorded(shared = false).filter { it.type == "expense" && it.origin == "manual" }.take(6).any()?.let { p.split(it.id) } },
        "split" to { p -> p.recorded(shared = false).filter { it.type == "expense" && it.origin == "manual" }.take(6).any()?.let { p.split(it.id) } },
        "accept part" to { p -> p.db.groups().observePendingShares(p.userId).first().any()?.let { p.groups.acceptShare(it.shareId, p.own(), today.plusDays(9), p.category(TransactionType.EXPENSE)) } },
        "accept part" to { p -> p.db.groups().observePendingShares(p.userId).first().any()?.let { p.groups.acceptShare(it.shareId, p.own(), today.plusDays(9), p.category(TransactionType.EXPENSE)) } },
        "decline part" to { p -> p.db.groups().observePendingShares(p.userId).first().any()?.takeIf { chance(80) }?.let { p.groups.declineShare(it.shareId) } },
        "cancel split" to { p -> p.groups.observeSplits(home).first().any()?.takeIf { chance(40) }?.let { p.groups.cancelSplit(it.id) } },
        "give up part" to { p -> p.db.planning().debts().filter { it.sharedTransactionId != null }.any()?.takeIf { chance(80) }?.let { p.split.giveUp(it.id) } },
        "lend" to { p -> p.links.lend(DebtInput(kind = DebtKind.LENT, counterpartyId = p.contact(), accountId = p.own(), amountMinor = amount(), dueDate = today.plusDays(20), linked = true)) },
        "accept loan" to { p -> p.links.observeLinks().first().filter { it.state == "pending" && it.borrowerId == p.userId }.any()?.let { p.links.accept(it.id, p.own()) } },
        "accept loan" to { p -> p.links.observeLinks().first().filter { it.state == "pending" && it.borrowerId == p.userId }.any()?.let { p.links.accept(it.id, p.own()) } },
        "decline loan" to { p -> p.links.observeLinks().first().filter { it.state == "pending" && it.borrowerId == p.userId }.any()?.takeIf { chance(60) }?.let { p.links.decline(it.id) } },
        "repay loan" to { p -> p.links.observeLinks().first().filter { it.borrowerId == p.userId }.any()?.borrowerDebtId?.let { id -> p.db.debts().debt(id)?.let { p.links.repay(DebtRecordInput(debtId = id, action = DebtAction.REPAY, accountId = p.own(), amountMinor = if (chance(40)) it.outstandingMinor else amount())) } } },
        "confirm repayment" to { p -> p.event { it == "repayment" }?.let { p.links.confirmRepayment(it.id, p.own()) } },
        "confirm repayment" to { p -> p.event { it == "repayment" }?.let { p.links.confirmRepayment(it.id, p.own()) } },
        "reject repayment" to { p -> p.event { it == "repayment" }?.let { p.links.rejectRepayment(it.id) } },
        "propose amount" to { p -> p.agreed()?.let { p.links.proposeAdjustment(it.id, if (chance(50)) amount(20_000) else -amount(20_000)) } },
        "propose date" to { p -> p.agreed()?.let { p.links.proposeDueDate(it.id, today.plusDays(random.nextLong(21, 190))) } },
        "answer proposal" to { p -> p.event { it != "repayment" }?.let { p.links.answerChange(it.id, chance(70)) } },
        "forgive" to { p -> p.db.planning().debts().filter { it.kind == "lent" && it.status == "active" }.any()?.takeIf { chance(40) }?.let { p.debts.forgive(it.id) } },
        "own debt" to { p -> p.debts.create(DebtInput(kind = DebtKind.entries.random(random), counterpartyId = p.contact(), accountId = p.own(), amountMinor = amount(), dueDate = null)) },
        "settle" to { p -> p.nets.observe().first().any()?.let { p.nets.settle(NetSettlement(p.contact(), "COP", p.own(), paid = chance(50))) } },
        "list item" to { p -> p.shopping.addItem(market, ItemInput("Item ${random.nextInt(9_999)}", amount())) },
        "check item" to { p -> p.shopping.observeItems(market).first().any()?.let { p.shopping.check(it.id, chance(70)) } },
        "remove item" to { p -> p.shopping.observeItems(market).first().any()?.let { p.shopping.removeItem(it.id) } },
        "leave and come back" to { p -> if (chance(25)) p.sharing.leave("account", house).also { left -> if (left is SocialAnswer.Done) { other(p).sync(); share("account", house, from = other(p)) } } else null },
    )

    private val today get() = java.time.LocalDate.now(java.time.ZoneId.of("America/Bogota"))

    private suspend fun Device.plan(id: String) = PlannedPaymentInput(id = id, type = TransactionType.EXPENSE, name = "Plan ${random.nextInt(99)}", categoryId = category(TransactionType.EXPENSE), accountId = house, amountMinor = amount(20_000), currency = "COP",
        paymentMethod = PaymentMethod.CASH, paymentDate = today.plusDays(random.nextLong(0, 20)), recurrence = if (chance(60)) RecurrenceSpec("month", end = "never") else null, split = PlanSplit.EQUAL)

    private suspend fun Device.split(transaction: String): SocialAnswer<String> = split.split(
        this@TwoPeopleAnyOrderTest.home.takeIf { chance(60) }, transaction, SplitMode.EQUAL, listOfNotNull(ShareInput(userId), ShareInput(other(this).userId), if (chance(30)) ShareInput(db.counterparties().all().last().id, person = true) else null), today.plusDays(9),
    )

    /** When its owner leaves, the joint account is of the one who stays (DEC-107), who invites them again. */
    private suspend fun share(kind: String, id: String, from: Device = ana) {
        val to = other(from)
        done(from.sharing.invite(kind, id, listOf(to.userId))); to.sync()
        done(to.sharing.accept(to.sharing.received().first().single { it.thingId == id }.id)); from.sync()
    }

    private suspend fun friends() {
        ana = Device(url, "Ana").also { it.register() }; luis = Device(url, "Luis").also { it.register() }
        done(ana.social.sendRequest(luis.userId)); luis.sync()
        done(luis.social.accept(luis.social.received().first().single().id)); ana.sync()
        for (phone in listOf(ana, luis)) {
            val friend = ok(phone.people.create("Friend", "Prueba")); phone.sync()
            assertTrue(phone.people.link(friend, other(phone).userId) is com.yourfinanceapp.app.counterparties.domain.LinkResult.Linked)
            ok(phone.people.create("Zoe", "Prueba")); phone.sync()
            phone.account("Wallet", 500_000_00); phone.account("Bank", 900_000_00, AccountType.SAVINGS)
        }
        house = ana.account("House", 300_000_00); share("account", house)
        home = done(ana.groups.create("Home", "#2E7D32")); share("group", home)
        market = ok(ana.shopping.create("Market", null, "COP", listOf(ItemInput("Rice", 5_000_00)))); ana.sync(); share("list", market)
    }

    /** What a phone holds after each notice is what a new one downloads, and each account holds what its movements add up to. */
    private suspend fun sound(step: String) {
        ana.sync(); luis.sync(); ana.sync()
        for (phone in listOf(ana, luis)) {
            val who = if (phone === ana) "Ana" else "Luis"
            val fresh = phone.anotherPhone(rates = false)
            try {
                val (mine, whole) = phone.holds() to fresh.holds()
                for (table in mine.keys) for (key in mine.getValue(table).keys + whole.getValue(table).keys) {
                    // The name an invitation was sent with is only shown while it waits.
                    if (table == "invitation" && key.endsWith(".thingName")) continue
                    // What a friend's category looks like is kept although nothing with it is shared any more.
                    if (table == "shared_category" && key !in whole.getValue(table)) continue
                    val a = mine.getValue(table)[key]; val b = whole.getValue(table)[key]
                    if (a != b && a?.toBigDecimalOrNull()?.stripTrailingZeros().let { it == null || it != b?.toBigDecimalOrNull()?.stripTrailingZeros() }) found += "$step | $who $table ${key.takeLast(50)}: $a / a new phone: $b"
                }
            } finally { fresh.db.close() }
            for (a in phone.db.ledger().observeAccountsOnce()) {
                val moved = phone.db.ledger().entries(a.id).filter { !it.deleted }.sumOf { it.deltaMinor }
                if (a.balanceMinor != a.initialBalanceMinor + moved) found += "$step | $who ${a.name} holds ${a.balanceMinor}, not what its movements add up to"
                if (a.balanceMinor < 0) found += "$step | $who ${a.name} is below zero"
            }
        }
        if (ana.balance(house) != luis.db.ledger().account(house)?.balanceMinor) found += "$step | the joint account is not the same for both"
        for (link in ana.links.observeLinks().first()) {
            val (lent, owed) = listOf(ana, luis).map { p -> p.db.debts().debt(if (link.lenderId == p.userId) link.lenderDebtId else link.borrowerDebtId ?: "-")?.let { it.outstandingMinor to it.status } }
            val waits = ana.links.observeEvents(link.id).first().any { it.state == "pending" && it.kind == "repayment" }
            if (link.state == "accepted" && !waits && lent != owed) found += "$step | loan ${link.id}: one has $lent and the other $owed"
        }
    }

    private fun seeds(): List<Int> = System.getenv("YFA_E2E_SEEDS")?.takeIf { it.isNotBlank() }?.split("-")?.map { it.toInt() }?.let { (it.first()..it.last()).toList() } ?: (1..5).toList()

    @Test
    fun `whatever two friends do, in any order, both see the same`() {
        assumeTrue("YFA_E2E_URL is not set", url.isNotBlank())
        val failed = mutableListOf<String>()
        for (seed in seeds()) runBlocking {
            random = Random(seed); done.clear(); found.clear()
            friends()
            try {
                var step = 0
                while (step < STEPS && found.isEmpty()) runCatching {
                    repeat(random.nextInt(4, 11)) {
                        val phone = if (chance(50)) ana else luis; val who = if (phone === ana) "Ana" else "Luis"
                        val (what, act) = actions.random(random); step++
                        if (chance(75)) phone.sync()
                        val answer = act(phone)
                        val said = when (answer) {
                            is RuleResult.Rejected -> "${answer.violation.ruleId} ${answer.violation.detail}"
                            is SocialAnswer.Refused -> "${answer.ruleId} ${answer.reason}"
                            SocialAnswer.NoConnection, SocialAnswer.Offline -> "NO ANSWER".also { found += "step $step: $who $what got no answer" }
                            else -> null
                        }
                        if (answer != null) if (said == null) { done += "$who $what"; accepted.merge(what, 1, Int::plus) } else { done += "($who $what: $said)"; refused.merge("$what: $said", 1, Int::plus) }
                    }
                    for (phone in listOf(ana, luis)) phone.settle().forEach { done += "[given up: $it]"; if (it.startsWith("stuck")) found += "step $step: $it" }
                    sound("step $step")
                }.onFailure { found += "step $step: $it ${it.stackTrace.firstOrNull { l -> "yourfinanceapp" in l.className }}" }
            } finally { ana.db.close(); luis.db.close() }
            if (found.isNotEmpty()) failed += "SEED $seed\n${found.take(10).joinToString("\n")}\nafter:\n${done.takeLast(16).joinToString("\n")}"
        }
        assertEquals("", failed.joinToString("\n\n"))
        // Few histories leave out the rarest actions by chance.
        if (seeds().size < 16) return
        val never = actions.map { it.first }.toSet() - accepted.keys
        assertEquals(emptySet(), never, "never accepted, because of ${refused.filterKeys { it.substringBefore(':') in never }}")
    }

    private companion object { const val STEPS = 100 }
}
