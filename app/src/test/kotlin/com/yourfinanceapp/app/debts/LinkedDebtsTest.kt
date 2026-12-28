package com.yourfinanceapp.app.debts

import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.debts.domain.DebtInput
import com.yourfinanceapp.app.debts.domain.DebtRecordInput
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.debts.domain.LinkedDebtUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Linked debts on the device (FR-DBT-010 to FR-DBT-013): every step online, nothing queued. */
class LinkedDebtsTest : SharedThingsTest() {
    private val debts by lazy { DebtUseCases(db, Outbox(db.outbox()), clock) }
    private val links by lazy { LinkedDebtUseCases(db, online, debts) }

    private fun refused(answer: SocialAnswer<*>): String = assertIs<SocialAnswer.Refused>(answer, answer.toString()).let { "${it.ruleId} ${it.reason}" }

    private fun <T> done(answer: SocialAnswer<T>): T = assertIs<SocialAnswer.Done<T>>(answer, answer.toString()).value

    private fun friend() = runBlocking {
        db.social().upsertFriend(FriendEntity("f-1", "u-luis", "luis.x", "Luis", "G", "avatar_fox", null, 0))
        db.counterparties().upsertRow(CounterpartyEntity("cp-luis", "Luis", "G", linkedUsername = "luis.x"))
        db.counterparties().upsertRow(CounterpartyEntity("cp-marta", "Marta", "R"))
    }

    private fun lendInput(account: String, counterparty: String = "cp-luis", kind: DebtKind = DebtKind.LENT) =
        DebtInput(id = "d-ana", kind = kind, counterpartyId = counterparty, accountId = account, amountMinor = 20_000_000, dueDate = LocalDate.parse("2026-04-30"))

    /** The link as the feed brings it. */
    private fun link(state: String, lender: String = "me", borrower: String = "u-luis", lenderDebt: String = "d-ana", borrowerDebt: String? = null, currency: String = "COP") = feed.row(
        "debt_link",
        """{"id":"l-1","lender_id":"$lender","borrower_id":"$borrower","lender_debt_id":"$lenderDebt","borrower_debt_id":${borrowerDebt?.let { "\"$it\"" }},
           "currency":"$currency","amount_minor":20000000,"due_date":"2026-04-30","state":"$state"}""",
    )

    private fun event(id: String, kind: String, author: String, state: String = "pending", amount: Long? = 5_000_000, due: String? = null) = feed.row(
        "debt_link_event",
        """{"id":"$id","link_id":"l-1","kind":"$kind","author_id":"$author","amount_minor":$amount,"due_date":${due?.let { "\"$it\"" }},"state":"$state","created_at":"2026-03-10T10:00:00Z"}""",
    )

    @Test
    fun `AC-DBT-010-01 a linked debt to a friend is sent online and never queued`() = runBlocking {
        me()
        friend()
        val wallet = account("Wallet", balance = 100_000_000)
        db.outbox().deleteAll()
        assertEquals("d-ana", done(links.lend(lendInput(wallet))))
        assertEquals("CreateDebt", api.types().single())
        assertEquals("true", api.payload().getValue("linked").jsonPrimitive.content)
        assertTrue(outbox().isEmpty())
        // Stored when the download brings it.
        assertEquals(100_000_000, balance(wallet))
        assertTrue(links.observeLinks().first().isEmpty())
        // AC-DBT-010-02: only to a friend, and only lent.
        assertEquals("BR-SHR-003 not_friend", refused(links.lend(lendInput(wallet, "cp-marta"))))
        assertEquals("BR-SHR-003 not_friend", refused(links.lend(lendInput(wallet, "cp-none"))))
        assertEquals("BR-SHR-003 not_friend", refused(links.lend(lendInput(wallet).copy(counterpartyId = null))))
        assertEquals("BR-DBT-012 lent_only", refused(links.lend(lendInput(wallet, kind = DebtKind.BORROWED))))
        isOnline = false
        assertEquals(SocialAnswer.Offline, links.lend(lendInput(wallet)))
    }

    @Test
    fun `AC-DBT-011-01 the friend accepts it into one of their accounts, or declines it`() = runBlocking {
        me("u-luis")
        val bank = account("Bank")
        val dollars = account("Dollars", currency = "USD")
        link("pending", lender = "u-ana", borrower = "u-luis")
        download()
        assertEquals(listOf("pending"), links.observeLinks().first().map { it.state })
        done(links.accept("l-1", bank, note = "Car"))
        val sent = api.payload()
        assertEquals(listOf("l-1", "true", bank), listOf("linkId", "accept", "accountId").map { sent.getValue(it).jsonPrimitive.content })
        assertEquals(JsonNull, sent.getValue("accountAmountMinor"))
        // AC-DBT-011-04: in another currency the amount in the account is asked.
        assertEquals("BR-DBT-003 account_amount", refused(links.accept("l-1", dollars)))
        done(links.accept("l-1", dollars, accountAmountMinor = 4_100))
        assertEquals("BR-XCT-008 not_found", refused(links.accept("l-1", "a-none")))
        // AC-DBT-011-02: declined.
        done(links.decline("l-1"))
        assertEquals("false", api.payload().getValue("accept").jsonPrimitive.content)
        // Answered once, and only by the borrower.
        link("accepted", lender = "u-ana", borrower = "u-luis", borrowerDebt = "d-luis")
        download()
        assertEquals("BR-DBT-013 answered", refused(links.decline("l-1")))
        assertEquals("BR-XCT-008 not_found", refused(links.decline("l-none")))
        feed.gone("debt_link", "l-1")
        download()
        assertTrue(links.observeLinks().first().isEmpty())
    }

    @Test
    fun `AC-DBT-012-01 the borrower repays online, never through the queue`() = runBlocking {
        me("u-luis")
        val bank = account("Bank", balance = 50_000_000)
        db.debts().upsert(DebtEntity("d-luis", "borrowed", "cp-ana", bank, "COP", 20_000_000, 20_000_000, "2026-04-30", "active", null, 0))
        link("accepted", lender = "u-ana", borrower = "u-luis", borrowerDebt = "d-luis")
        download()
        db.outbox().deleteAll()
        done(links.repay(DebtRecordInput(debtId = "d-luis", action = DebtAction.REPAY, accountId = bank, amountMinor = 5_000_000)))
        assertEquals("AddDebtRecord", api.types().single())
        assertTrue(outbox().isEmpty())
        // Outside the online path a linked debt is neither repaid nor increased, and its movements are not deleted.
        assertEquals("BR-DBT-014", rule(debts.addRecord(DebtRecordInput(debtId = "d-luis", action = DebtAction.REPAY, accountId = bank, amountMinor = 1))))
        assertEquals("BR-DBT-013", rule(debts.addRecord(DebtRecordInput(debtId = "d-luis", action = DebtAction.INCREASE, accountId = bank, amountMinor = 1))))
        // Whatever action it is asked with, a repayment is a repayment.
        done(links.repay(DebtRecordInput(debtId = "d-luis", action = DebtAction.INCREASE, accountId = bank, amountMinor = 1)))
        // Q-DBT-005: the movements of a linked debt are not deleted.
        friend()
        debts.create(DebtInput(id = "d-old", transactionId = "t-old", kind = DebtKind.BORROWED, counterpartyId = "cp-luis", accountId = bank, amountMinor = 1_000_000, dueDate = LocalDate.parse("2026-04-30")))
        feed.row(
            "debt_link",
            """{"id":"l-2","lender_id":"u-ana","borrower_id":"u-luis","lender_debt_id":"d-x","borrower_debt_id":"d-old",
               "currency":"COP","amount_minor":1000000,"due_date":"2026-04-30","state":"accepted"}""",
        )
        download()
        assertEquals("BR-DBT-012", rule(debts.deleteMovement("t-old")))
        // AC-DBT-013-02: notes are personal: Luis changes his own, with nothing sent to Ana to accept.
        db.outbox().deleteAll()
        assertEquals("t-old", (transactions.reclassify("t-old", "Car loan", null, emptyList()) as com.yourfinanceapp.rules.RuleResult.Ok).value)
        assertEquals(listOf("ReclassifyTransaction"), outbox().map { it.type })
        assertEquals("Car loan", db.ledger().transaction("t-old")!!.note)
        // A debt the friend has not accepted yet has no repayments.
        db.debts().upsert(DebtEntity("d-ana", "lent", "cp-luis", bank, "COP", 20_000_000, 20_000_000, "2026-04-30", "active", null, 0))
        link("pending", lender = "u-luis", borrower = "u-ana")
        download()
        assertEquals("BR-DBT-012", rule(debts.addRecord(DebtRecordInput(debtId = "d-ana", action = DebtAction.REPAY, accountId = bank, amountMinor = 1))))
        Unit
    }

    @Test
    fun `AC-DBT-013-05 neither party deletes a movement of a linked debt`() = runBlocking {
        me("u-luis")
        val bank = account("Bank", balance = 50_000_000)
        friend()
        // His borrowed side and her lent side, each the latest movement of its account.
        debts.create(DebtInput(id = "d-mine", transactionId = "t-mine", kind = DebtKind.BORROWED, counterpartyId = "cp-luis", accountId = bank, amountMinor = 1_000_000, dueDate = LocalDate.parse("2026-04-30")))
        link("accepted", lender = "u-ana", borrower = "u-luis", lenderDebt = "d-x", borrowerDebt = "d-mine")
        download()
        val before = balance(bank)
        assertEquals("BR-DBT-012", rule(debts.deleteMovement("t-mine")))
        assertEquals(before, balance(bank))
        val wallet = account("Wallet", balance = 50_000_000)
        debts.create(DebtInput(id = "d-lent", transactionId = "t-lent", kind = DebtKind.LENT, counterpartyId = "cp-luis", accountId = wallet, amountMinor = 1_000_000, dueDate = LocalDate.parse("2026-04-30")))
        link("accepted", lender = "u-luis", borrower = "u-ana", lenderDebt = "d-lent")
        download()
        assertEquals("BR-DBT-012", rule(debts.deleteMovement("t-lent")))
        assertEquals(1_000_000, db.debts().debt("d-lent")!!.outstandingMinor)
    }

    @Test
    fun `AC-DBT-012-04 without a connection nothing is repaid`() = runBlocking {
        me("u-luis")
        val bank = account("Bank", balance = 50_000_000)
        db.debts().upsert(DebtEntity("d-luis", "borrowed", "cp-ana", bank, "COP", 20_000_000, 20_000_000, "2026-04-30", "active", null, 0))
        link("accepted", lender = "u-ana", borrower = "u-luis", borrowerDebt = "d-luis")
        download()
        db.outbox().deleteAll()
        isOnline = false
        assertEquals(SocialAnswer.Offline, links.repay(DebtRecordInput(debtId = "d-luis", action = DebtAction.REPAY, accountId = bank, amountMinor = 5_000_000)))
        assertEquals(50_000_000, balance(bank))
        assertTrue(outbox().isEmpty())
        assertTrue(api.sent.isEmpty())
    }

    @Test
    fun `AC-DBT-012-02 the lender confirms a repayment into one of their accounts`() = runBlocking {
        me()
        val wallet = account("Wallet")
        val dollars = account("Dollars", currency = "USD")
        db.debts().upsert(DebtEntity("d-ana", "lent", "cp-luis", wallet, "COP", 20_000_000, 15_000_000, "2026-04-30", "active", null, 0))
        link("accepted", borrowerDebt = "d-luis")
        event("e-1", "repayment", "u-luis")
        event("e-2", "repayment", "u-luis", state = "confirmed")
        download()
        assertEquals(2, links.observeEvents("l-1").first().size)
        done(links.confirmRepayment("e-1", wallet))
        assertEquals(listOf("e-1", "true", wallet), listOf("eventId", "confirm", "accountId").map { api.payload().getValue(it).jsonPrimitive.content })
        assertEquals("BR-DBT-003 account_amount", refused(links.confirmRepayment("e-1", dollars)))
        done(links.confirmRepayment("e-1", dollars, 4_000))
        assertEquals("BR-XCT-008 not_found", refused(links.confirmRepayment("e-1", "a-none")))
        // AC-DBT-012-03: rejected instead.
        done(links.rejectRepayment("e-1"))
        assertEquals("false", api.payload().getValue("confirm").jsonPrimitive.content)
        assertEquals("BR-DBT-014 answered", refused(links.rejectRepayment("e-2")))
        assertEquals("BR-XCT-008 not_found", refused(links.rejectRepayment("e-none")))
        // Whoever recorded it does not answer it.
        db.profile().upsert(db.profile().get()!!.copy(userId = "u-luis"))
        assertEquals("BR-DBT-014 own_repayment", refused(links.rejectRepayment("e-1")))
    }

    @Test
    fun `AC-DBT-012-07 the lender records online that they were paid, and the borrower answers what the lender recorded`() = runBlocking {
        me()
        val wallet = account("Wallet")
        db.debts().upsert(DebtEntity("d-ana", "lent", "cp-luis", wallet, "COP", 20_000_000, 15_000_000, "2026-04-30", "active", null, 0))
        link("accepted", borrowerDebt = "d-luis")
        event("e-1", "repayment", "me")
        download()
        db.outbox().deleteAll()
        done(links.repay(DebtRecordInput(debtId = "d-ana", action = DebtAction.REPAY, accountId = wallet, amountMinor = 5_000_000)))
        assertEquals("AddDebtRecord", api.types().single())
        // Outside the online path it is refused, as the borrower's.
        assertEquals("BR-DBT-014", rule(debts.addRecord(DebtRecordInput(debtId = "d-ana", action = DebtAction.REPAY, accountId = wallet, amountMinor = 1))))
        assertEquals("BR-DBT-014 own_repayment", refused(links.confirmRepayment("e-1", wallet)))
        // On Luis's phone it is his to answer, with the account it left.
        db.profile().upsert(db.profile().get()!!.copy(userId = "u-luis"))
        done(links.confirmRepayment("e-1", wallet))
        assertEquals(listOf("e-1", "true", wallet), listOf("eventId", "confirm", "accountId").map { api.payload().getValue(it).jsonPrimitive.content })
        done(links.rejectRepayment("e-1"))
        Unit
    }

    @Test
    fun `AC-DBT-013-01 either person proposes a change and the other answers it`() = runBlocking {
        me()
        val wallet = account("Wallet")
        db.debts().upsert(DebtEntity("d-ana", "lent", "cp-luis", wallet, "COP", 20_000_000, 15_000_000, "2026-04-30", "active", null, 0))
        link("accepted", borrowerDebt = "d-luis")
        event("p-luis", "due_date", "u-luis", amount = null, due = "2026-05-31")
        event("p-mine", "adjustment", "me", amount = -1_000)
        download()
        done(links.proposeDueDate("l-1", LocalDate.parse("2026-05-31")))
        assertEquals("due_date", api.payload().getValue("kind").jsonPrimitive.content)
        assertEquals("BR-DBT-005", rule(links.proposeDueDate("l-1", LocalDate.parse("2026-04-01"))))
        // AC-DBT-013-03: an adjustment never leaves the pending balance below zero.
        done(links.proposeAdjustment("l-1", -3_000_000))
        assertEquals("-3000000", api.payload().getValue("amountMinor").jsonPrimitive.content)
        assertEquals("BR-DBT-013 below_zero", refused(links.proposeAdjustment("l-1", -20_000_000)))
        assertEquals("BR-XCT-008 not_found", refused(links.proposeAdjustment("l-none", 1)))
        done(links.answerChange("p-luis", accept = true))
        assertEquals("BR-DBT-013 own_proposal", refused(links.answerChange("p-mine", accept = true)))
        assertEquals("BR-XCT-008 not_found", refused(links.answerChange("p-none", accept = false)))
        // A pending link has no changes; a link whose debt is gone neither.
        link("pending")
        download()
        assertEquals("BR-XCT-008 not_found", refused(links.proposeAdjustment("l-1", 1)))
        link("accepted", lender = "u-luis", borrower = "me", lenderDebt = "d-luis", borrowerDebt = "d-gone")
        download()
        assertEquals("BR-XCT-008 not_found", refused(links.proposeAdjustment("l-1", 1)))
        api.willAnswer(CommandResult.Rejected("BR-DBT-013", "error.br_dbt_013.answered"))
        assertEquals("BR-DBT-013 answered", refused(links.answerChange("p-luis", accept = false)))
        api.willAnswer(CommandResult.TechnicalFailure("signed_out"))
        assertEquals(SocialAnswer.NoConnection, links.answerChange("p-luis", accept = false))
        isOnline = false
        assertEquals(SocialAnswer.Offline, links.answerChange("p-luis", accept = false))
    }

    private fun rule(result: SocialAnswer<*>): String = assertIs<SocialAnswer.Refused>(result, result.toString()).ruleId
}
