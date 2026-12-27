package com.yourfinanceapp.app.debts.domain

import androidx.room.withTransaction
import com.yourfinanceapp.app.core.RuleStop
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.dryRun
import com.yourfinanceapp.app.core.orStop
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.asResult
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.DebtNetting
import com.yourfinanceapp.rules.debt.DebtSource
import com.yourfinanceapp.rules.debt.DebtStatus
import com.yourfinanceapp.rules.debt.NetRepayment
import com.yourfinanceapp.rules.debt.OpenDebt
import com.yourfinanceapp.rules.debt.PersonNet
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** What the user and a person owe each other in one currency (BR-DBT-017). */
data class NetWithPerson(val name: String, val net: PersonNet)

/** How a net is settled: with a payment of it, [paid], or cancelling only what is owed both ways; in [accountId]. */
data class NetSettlement(val person: String, val currency: String, val accountId: String, val paid: Boolean)

/** The repayments recorded, [done] of [total]: fewer when one that needed the other person was refused. */
data class NetSettled(val done: Int, val total: Int)

/** FR-DBT-016: two people who owe each other settle it at once, with a repayment of each debt. */
class NetDebtUseCases(private val db: AppDatabase, private val debts: DebtUseCases, private val linked: LinkedDebtUseCases) {
    fun observe(): Flow<List<NetWithPerson>> = combine(db.debts().observeAll(), db.counterparties().observeAll(), db.links().observeLinks()) { all, people, _ ->
        val names = people.associate { it.id to "${it.firstName} ${it.lastName}".trim() }
        DebtNetting.nets(open(all)).mapNotNull { net -> names[net.person]?.let { NetWithPerson(it, net) } }.sortedBy { it.name.lowercase() }
    }

    /** The active debts with people that can be repaid: a linked one once it is accepted (BR-DBT-012). */
    private suspend fun open(all: List<DebtEntity>): List<OpenDebt> = all
        .filter { it.status == DebtStatus.ACTIVE.code && it.source == DebtSource.PERSON.code }
        .filter { debt -> db.links().linkOf(debt.id)?.let { it.borrowerDebtId != null } ?: true }
        .map { OpenDebt(it.id, DebtKind.fromCode(it.kind), it.counterpartyId, it.currency, it.outstandingMinor, it.dueDate?.let(LocalDate::parse)) }

    private fun NetSettlement.record(part: NetRepayment) = DebtRecordInput(debtId = part.debtId, action = DebtAction.REPAY, accountId = accountId, amountMinor = part.amountMinor)

    private suspend fun plan(settlement: NetSettlement): List<NetRepayment> {
        val account = db.ledger().account(settlement.accountId) ?: throw RuleStop("BR-XCT-008", "the account no longer exists")
        if (account.currency != settlement.currency) throw RuleStop(DebtNetting.RULE, "currency")
        return DebtNetting.repayments(open(db.debts().active()), settlement.person, settlement.currency, settlement.paid).orStop()
    }

    private suspend fun recordAll(settlement: NetSettlement): RuleResult<NetSettled> = try {
        val parts = plan(settlement)
        parts.forEach { debts.addRecord(settlement.record(it)).orStop() }
        RuleResult.ok(NetSettled(parts.size, parts.size))
    } catch (e: RuleStop) {
        e.result
    }

    /** BR-XCT-010: what would be refused is told before asking; nothing is written nor sent. */
    suspend fun check(settlement: NetSettlement): RuleResult<NetSettled> = safely("debts.net") { db.dryRun { recordAll(settlement) } }

    /** Without linked debts, all or nothing. With them each repayment goes to the server (BR-DBT-014), and it stops at the first one refused. */
    suspend fun settle(settlement: NetSettlement): RuleResult<NetSettled> = safely("debts.net") {
        val parts = try {
            plan(settlement)
        } catch (e: RuleStop) {
            return e.result
        }
        val online = parts.filter { linked.linkOf(it.debtId) != null }.toSet()
        if (online.isEmpty()) return try {
            db.withTransaction { recordAll(settlement).also { it.orStop() } }
        } catch (e: RuleStop) {
            e.result
        }
        var done = 0
        // Still what comes in first; in each side, what needs the connection before the rest.
        for (part in parts.sortedWith(compareBy({ it.kind }, { it !in online }))) {
            val r = if (part in online) linked.repay(settlement.record(part)).asResult() else debts.addRecord(settlement.record(part))
            if (r is RuleResult.Rejected) return if (done == 0) r else RuleResult.ok(NetSettled(done, parts.size))
            done++
        }
        RuleResult.ok(NetSettled(done, parts.size))
    }
}
