package com.yourfinanceapp.app.debts.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.DebtLinkEntity
import com.yourfinanceapp.app.core.db.DebtLinkEventEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.debt.DebtAction
import com.yourfinanceapp.rules.debt.DebtKind
import com.yourfinanceapp.rules.debt.Debts
import com.yourfinanceapp.rules.debt.DueDates
import com.yourfinanceapp.rules.debt.LinkProposal
import com.yourfinanceapp.rules.debt.LinkedDebts
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Linked debts between friends (FR-DBT-010 to FR-DBT-013, DEC-141 to DEC-143). Every step needs the server
 * (BR-XCT-009, BR-DBT-014): it is checked here with the shared rules, sent at once with its idempotency key
 * and never queued (DEC-140); the device stores what the download brings.
 */
class LinkedDebtUseCases(private val db: AppDatabase, private val online: OnlineCommands, private val debts: DebtUseCases) {
    fun observeLinks(): Flow<List<DebtLinkEntity>> = db.links().observeLinks()

    /** BR-DBT-013, BR-DBT-014: what both see of a linked debt: repayments, adjustments and due dates. */
    fun observeEvents(linkId: String): Flow<List<DebtLinkEventEntity>> = db.links().observeEvents(linkId)

    /** FR-DBT-010: a lent debt to the friend the counterparty is linked to; their money leaves the account at once. */
    suspend fun lend(input: DebtInput): SocialAnswer<String> = guardedSuspend("links.lend", SocialAnswer.NoConnection) {
        val counterparty = input.counterpartyId?.let { db.counterparties().counterparty(it) }
        val friend = counterparty?.linkedUsername?.let { username -> db.social().friends().firstOrNull { it.username == username } }
        (LinkedDebts.checkFriend(isFriend = friend != null, toSelf = false) as? RuleResult.Rejected)?.let { return@guardedSuspend refused(it) }
        if (input.kind != DebtKind.LENT) return@guardedSuspend SocialAnswer.Refused(LinkedDebts.LINK_RULE, "lent_only")
        online.sendChange(OnlineCommands.COMMANDS) { debts.create(input.copy(linked = true)) }
    }

    /** FR-DBT-011, DEC-143: the friend accepts the debt into one of their accounts, in any currency, at the rate they confirm. */
    suspend fun accept(linkId: String, accountId: String, accountAmountMinor: Long? = null, note: String? = null): SocialAnswer<String> = send("AnswerLinkedDebt", linkId) {
        val link = pendingForMe(linkId)
        val account = db.ledger().account(accountId) ?: throw Refusal(SocialAnswer.Refused("BR-XCT-008", "not_found"))
        if (account.currency != link.currency && accountAmountMinor == null) throw Refusal(SocialAnswer.Refused("BR-DBT-003", "account_amount"))
        buildJsonObject {
            put("linkId", linkId); put("accept", true); put("debtId", UUID.randomUUID().toString()); put("transactionId", UUID.randomUUID().toString())
            put("accountId", accountId); put("accountAmountMinor", accountAmountMinor); put("note", note)
        }
    }

    /** FR-DBT-011, DEC-124: declining deletes the debt, or leaves it to the lender as an ordinary one. */
    suspend fun decline(linkId: String): SocialAnswer<String> = send("AnswerLinkedDebt", linkId) {
        pendingForMe(linkId)
        buildJsonObject { put("linkId", linkId); put("accept", false) }
    }

    /** The link of one of the user's debts; null for an ordinary debt. */
    suspend fun linkOf(debtId: String): DebtLinkEntity? = guardedSuspend("links.of", null) { db.links().linkOf(debtId) }

    /** BR-XCT-010: a repayment that would be refused is told before the user confirms it; nothing is sent. */
    suspend fun checkRepay(input: DebtRecordInput): RuleResult<String> =
        kotlinx.coroutines.withContext(com.yourfinanceapp.app.core.sync.OnlineWrite) { debts.checkRecord(input.copy(action = DebtAction.REPAY)) }

    /** FR-DBT-010: the friend [counterpartyId] is linked to, when they still are one. */
    suspend fun friendOf(counterpartyId: String?): com.yourfinanceapp.app.core.db.FriendEntity? = guardedSuspend("links.friend", null) {
        val username = counterpartyId?.let { db.counterparties().counterparty(it) }?.linkedUsername ?: return@guardedSuspend null
        db.social().friends().firstOrNull { it.username == username }
    }

    /** FR-DBT-012, DEC-252: the borrower repays, or the lender was paid; it counts for both and waits for the other. */
    suspend fun repay(input: DebtRecordInput): SocialAnswer<String> =
        online.sendChange(OnlineCommands.COMMANDS) { debts.addRecord(input.copy(action = DebtAction.REPAY)) }

    /** FR-DBT-012: whoever did not record it confirms a repayment: the account where it arrived, or the one it left. */
    suspend fun confirmRepayment(eventId: String, accountId: String, accountAmountMinor: Long? = null): SocialAnswer<String> = send("AnswerLinkedRepayment", eventId) {
        val link = repaymentForMe(eventId)
        val account = db.ledger().account(accountId) ?: throw Refusal(SocialAnswer.Refused("BR-XCT-008", "not_found"))
        if (account.currency != link.currency && accountAmountMinor == null) throw Refusal(SocialAnswer.Refused("BR-DBT-003", "account_amount"))
        buildJsonObject {
            put("eventId", eventId); put("confirm", true); put("recordId", UUID.randomUUID().toString()); put("transactionId", UUID.randomUUID().toString())
            put("accountId", accountId); put("accountAmountMinor", accountAmountMinor)
        }
    }

    /** FR-DBT-012, DEC-141: whoever did not record a repayment rejects it; it stops counting for both. */
    suspend fun rejectRepayment(eventId: String): SocialAnswer<String> = send("AnswerLinkedRepayment", eventId) {
        repaymentForMe(eventId)
        buildJsonObject { put("eventId", eventId); put("confirm", false) }
    }

    /** FR-DBT-013, DEC-142: an adjustment of the amount, positive or negative, that the other accepts. */
    suspend fun proposeAdjustment(linkId: String, deltaMinor: Long): SocialAnswer<String> = propose(linkId) { debt ->
        LinkedDebts.adjust(debt.outstandingMinor, deltaMinor).orRefuse()
        buildJsonObject { put("kind", LinkProposal.ADJUSTMENT.code); put("amountMinor", deltaMinor) }
    }

    /** FR-DBT-013: a new due date, later than the current one, that the other accepts. */
    suspend fun proposeDueDate(linkId: String, dueDate: LocalDate): SocialAnswer<String> = propose(linkId) { debt ->
        Debts.extendDueDate(DueDates(debt.dueDate?.let(LocalDate::parse)), dueDate, LocalDate.now()).orRefuse()
        buildJsonObject { put("kind", LinkProposal.DUE_DATE.code); put("dueDate", dueDate.toString()) }
    }

    /** FR-DBT-013: the other person accepts the proposal, which applies to both, or declines it. */
    suspend fun answerChange(eventId: String, accept: Boolean): SocialAnswer<String> = send("AnswerLinkedChange", eventId) {
        val event = db.links().proposal(eventId) ?: throw Refusal(SocialAnswer.Refused("BR-XCT-008", "not_found"))
        LinkedDebts.checkProposalAnswer(event.authorId == db.profile().myId(), event.state == "pending").orRefuse()
        buildJsonObject { put("eventId", eventId); put("accept", accept) }
    }

    // ---- plumbing ----

    private class Refusal(val answer: SocialAnswer.Refused) : RuntimeException()

    private fun refused(rejected: RuleResult.Rejected) = SocialAnswer.Refused(rejected.violation.ruleId, rejected.violation.detail)

    private fun <T> RuleResult<T>.orRefuse(): T = when (this) {
        is RuleResult.Ok -> value
        is RuleResult.Rejected -> throw Refusal(refused(this))
    }

    private suspend fun pendingForMe(linkId: String): DebtLinkEntity {
        val link = db.links().borrowed(linkId, db.profile().myId()) ?: throw Refusal(SocialAnswer.Refused("BR-XCT-008", "not_found"))
        LinkedDebts.checkAnswer(link.state == "pending").orRefuse()
        return link
    }

    private suspend fun repaymentForMe(eventId: String): DebtLinkEntity {
        val event = db.links().repayment(eventId) ?: throw Refusal(SocialAnswer.Refused("BR-XCT-008", "not_found"))
        val link = db.links().link(event.linkId) ?: throw Refusal(SocialAnswer.Refused("BR-XCT-008", "not_found"))
        LinkedDebts.checkRepaymentAnswer(event.state == "pending", recordedByMe = event.authorId == db.profile().myId()).orRefuse()
        return link
    }

    private suspend fun propose(linkId: String, details: suspend (com.yourfinanceapp.app.core.db.DebtEntity) -> JsonObject): SocialAnswer<String> {
        val id = UUID.randomUUID().toString()
        return send("ProposeLinkedChange", id) {
            val me = db.profile().myId()
            val link = db.links().link(linkId)?.takeIf { it.state == "accepted" } ?: throw Refusal(SocialAnswer.Refused("BR-XCT-008", "not_found"))
            val mine = (if (link.lenderId == me) link.lenderDebtId else link.borrowerDebtId)?.let { db.debts().debt(it) }
                ?: throw Refusal(SocialAnswer.Refused("BR-XCT-008", "not_found"))
            JsonObject(mapOf("id" to kotlinx.serialization.json.JsonPrimitive(id), "linkId" to kotlinx.serialization.json.JsonPrimitive(linkId)) + details(mine))
        }
    }

    private suspend fun send(type: String, entityId: String, build: suspend () -> JsonObject): SocialAnswer<String> = guardedSuspend("links.$type", SocialAnswer.NoConnection) {
        val payload = try {
            build()
        } catch (e: Refusal) {
            return@guardedSuspend e.answer
        }
        when (val answer = online.send(type, entityId, payload)) {
            is SocialAnswer.Done -> SocialAnswer.Done(entityId)
            is SocialAnswer.Refused -> answer
            SocialAnswer.Offline -> SocialAnswer.Offline
            SocialAnswer.NoConnection -> SocialAnswer.NoConnection
        }
    }
}
