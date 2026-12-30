package com.yourfinanceapp.app.accounts.domain

import com.yourfinanceapp.rules.account.CardBook
import com.yourfinanceapp.rules.account.CardPlans
import com.yourfinanceapp.rules.account.CardTerms
import com.yourfinanceapp.rules.account.PaymentChange
import com.yourfinanceapp.rules.account.PlanInCourse
import java.time.LocalDate

/**
 * What a credit card has in installments when its rate or its days change (FR-ACC-041): [plans], by the id of their
 * planned payment, are charged as [before] says and will be as [now]. [book] is what it owes on its new days.
 */
data class CardFollow(val currency: String, private val before: CardTerms, private val now: CardTerms, private val book: CardBook, private val plans: Map<String, PlanInCourse>) {
    private val moved = follow(pendingToo = false)
    private val charged = follow(pendingToo = true)

    /** Whether the new rate can be for something that is owed too, so the user says what it is for. */
    val asksRate: Boolean = plans.keys.any { charged.getValue(it).pending != moved.getValue(it).pending }

    /** BR-ACC-015: whether something that is owed keeps its own rate, or none, whatever the user says. */
    val someKeepRate: Boolean = plans.values.any { it.pending.isNotEmpty() && CardPlans.newRate(it, before, now) == null }

    /** From when the installments that are left are paid on the new day; null when none moves. */
    val movesFrom: LocalDate? = plans.mapNotNull { (id, plan) -> plan.pending.zip(moved.getValue(id).pending).firstOrNull { (had, has) -> had.dueDate != has.dueDate }?.second?.dueDate }.minOrNull()
    val paymentDay: Int? get() = now.cycle?.paymentDay

    /** Whether something was already charged, which is paid on its date. */
    val someCharged: Boolean = plans.values.any { it.split(before.cycle, book.today).first.isNotEmpty() }

    val changesNothing: Boolean get() = !asksRate && movesFrom == null

    /** How much more interest there is when the new rate is also for what is owed; below 0, how much is saved. */
    val extraInterest: Long = interest(charged) - interest(moved)

    /** What the next payments of the card become then. */
    val changes: List<PaymentChange> get() = owing(moved).changes(owing(charged))

    private fun follow(pendingToo: Boolean) = plans.mapValues { (_, plan) -> CardPlans.follow(plan, before, now, pendingToo, book.today) }

    private fun interest(plans: Map<String, PlanInCourse>) = plans.values.sumOf { plan -> plan.pending.sumOf { it.interestMinor } }

    private fun owing(plans: Map<String, PlanInCourse>) = book.copy(charges = book.charges.map { charge -> plans[charge.id]?.let { charge.copy(pending = it.pending) } ?: charge })
}
