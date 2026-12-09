package com.yourfinanceapp.app.planned

import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.rules.interest.PlanIds
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Installment plans that cannot be made: no rate, no rate type, no term, no account (FR-ACC-014, FR-ACC-015). */
class InstallmentEdgesTest : DatabaseTest() {
    private val schedules by lazy { InstallmentSchedules(db, DefaultCategoryNames { null }) }

    private fun card(id: String, rate: String? = "24", type: String? = "ea", term: Int? = null, kind: String = "credit_card", initial: Long = 0) =
        AccountEntity(id = id, name = id, nameKey = id, description = id, type = kind, currency = "COP", color = "#000000", initialBalanceMinor = initial, balanceMinor = initial, interestRate = rate, rateType = type, termMonths = term)

    private fun purchase(id: String, account: String?, installments: Int = 3, deleted: Boolean = false, note: String? = null) =
        TransactionEntity(id = id, type = "expense", amountMinor = 30_000, currency = "COP", accountId = account, categoryId = restaurant, note = note, paymentMethod = "credit_card", installments = installments, recordedAt = 0, recordedZone = "America/Bogota", deleted = deleted)

    private suspend fun plan(transactionId: String) = db.plans().payment(PlanIds.payment(PlanIds.forTransaction(transactionId)))

    @Test
    fun `FR-ACC-014 a purchase makes a plan only with installments, a card that exists and its rate`() = runBlocking {
        db.ledger().upsertAccount(card("c-ok"))
        db.ledger().upsertAccount(card("c-no-rate", rate = null))
        db.ledger().upsertAccount(card("c-no-type", type = "weekly"))
        for ((id, transaction) in listOf(
            "one" to purchase("t-one", "c-ok", installments = 1),
            "deleted" to purchase("t-deleted", "c-ok", deleted = true),
            "gone" to purchase("t-gone", "a-gone"),
            "no-rate" to purchase("t-no-rate", "c-no-rate"),
            "no-type" to purchase("t-no-type", "c-no-type"),
        )) {
            schedules.replaceForTransaction(transaction)
            assertNull(plan(transaction.id), id)
        }
        schedules.replaceForTransaction(purchase("t-ok", "c-ok", note = "Phone"))
        assertEquals(3, db.plans().occurrencesOf(PlanIds.payment(PlanIds.forTransaction("t-ok"))).size)
        // Renaming follows the note; without a card or a plan nothing happens.
        schedules.renameForTransaction(purchase("t-ok", "c-ok", note = "Laptop"))
        schedules.renameForTransaction(purchase("t-none", null))
        schedules.renameForTransaction(purchase("t-none", "a-gone"))
        schedules.renameForTransaction(purchase("t-none", "c-ok"))
        assertNull(plan("t-none"))
        // BR-PLN-014: refreshing names skips payments whose account is gone.
        db.ledger().deleteAccount("c-ok")
        schedules.refreshNames()
    }

    @Test
    fun `FR-ACC-015 a loan makes a plan only with debt, rate and term`() = runBlocking {
        val start = LocalDate.parse("2026-03-10")
        for (account in listOf(
            card("l-no-term", kind = "loan", initial = -1_000_000),
            card("l-no-rate", kind = "loan", initial = -1_000_000, rate = null, term = 12),
            card("l-no-debt", kind = "loan", initial = 0, term = 12),
            card("cash", kind = "cash", initial = -1_000_000, term = 12),
        )) {
            schedules.replaceForAccount(account, start)
            assertEquals(0, db.plans().occurrencesOf(PlanIds.payment(PlanIds.forAccount(account.id))).size, account.id)
        }
        schedules.replaceForAccount(card("l-ok", kind = "mortgage", initial = -1_000_000, term = 12), start)
        assertEquals(12, db.plans().occurrencesOf(PlanIds.payment(PlanIds.forAccount("l-ok"))).size)
    }
}
