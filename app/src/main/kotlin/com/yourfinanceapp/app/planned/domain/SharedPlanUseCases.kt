package com.yourfinanceapp.app.planned.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PlanMemberEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.planned.PlanMember
import com.yourfinanceapp.rules.planned.PlanShare
import com.yourfinanceapp.rules.planned.PlanSplit
import com.yourfinanceapp.rules.planned.SharedPlans
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** A member's share of one occurrence and whether they confirmed it (FR-PLN-011). */
data class ShareStatus(val userId: String, val name: String?, val amountMinor: Long, val paid: Boolean)

/**
 * Shared fixed expenses on the device (FR-PLN-009 to FR-PLN-011): the owner's planned payment charged to a
 * joint account, split among its members. Everything that touches the joint account is an online write
 * (BR-ACC-020, DEC-140): checked here with the shared rules, sent at once and stored when the download
 * brings it. The source account a member chooses for their share is their own setting, queued like any other.
 */
class SharedPlanUseCases(
    private val db: AppDatabase,
    private val online: OnlineCommands,
    private val planned: PlannedPaymentUseCases,
) {
    /** FR-PLN-009: the owner of a joint account creates the plan with its split. */
    suspend fun create(input: PlannedPaymentInput): SocialAnswer<String> =
        online.sendChange(OnlineCommands.jointAccount(input.accountId)) { planned.create(input) }

    /** BR-PLN-017: only the owner changes amount, split, recurrence or date; the change applies forward. */
    suspend fun update(input: PlannedPaymentInput): SocialAnswer<String> =
        online.sendChange(OnlineCommands.jointAccount(input.accountId)) { planned.update(input) }

    /** BR-PLN-017: only the owner deletes it; every member is told. */
    suspend fun delete(planId: String): SocialAnswer<String> = guardedSuspend("plans.delete", SocialAnswer.NoConnection) {
        val plan = db.plans().payment(planId) ?: return@guardedSuspend SocialAnswer.Refused("BR-XCT-008", "not_found")
        online.sendChange(OnlineCommands.jointAccount(plan.accountId)) { planned.delete(planId) }
    }

    /** AC-PLN-009-08: whether the user may change the plan; a member is never offered it. */
    suspend fun canChange(planId: String): Boolean = db.sharedPlans().owns(planId)

    /** BR-PLN-015, DEC-125: each current member's share of the plan, the owner first. */
    suspend fun shares(planId: String): List<PlanShare> = db.sharedPlans().plan(planId)?.let { shares(it) }.orEmpty()

    private suspend fun shares(plan: PlannedPaymentEntity): List<PlanShare> {
        val members = db.sharing().members("account", plan.accountId)
            .map { PlanMember(it.userId, owner = it.role == "owner", joinedAt = Instant.ofEpochMilli(it.joinedAt)) }
            // An account nobody shares any more has only its owner left.
            .ifEmpty { listOf(PlanMember(plan.ownerId ?: db.profile().myId(), owner = true, joinedAt = Instant.EPOCH)) }
        val perPerson = plan.perPerson?.let { json -> Json.parseToJsonElement(json).jsonObject.mapValues { it.value.jsonPrimitive.long } }.orEmpty()
        return SharedPlans.shares(PlanSplit.of(plan.split)!!, plan.amountMinor, members, perPerson)
    }

    /**
     * FR-PLN-011: who paid their share of [occurrenceId] and who is pending. A confirmed share shows the
     * amount it had; one of someone who left stays with it.
     */
    suspend fun whoPaid(occurrenceId: String): List<ShareStatus> {
        val plan = db.sharedPlans().planOf(occurrenceId) ?: return emptyList()
        val paid = db.sharedPlans().paid(occurrenceId).associateBy { it.userId }
        val names = db.sharing().members("account", plan.accountId).associate { it.userId to "${it.firstName} ${it.lastName}" }
        val current = shares(plan).map { ShareStatus(it.userId, names[it.userId], paid[it.userId]?.amountMinor ?: it.amountMinor, it.userId in paid) }
        val departed = paid.values.filter { p -> current.none { it.userId == p.userId } }.map { ShareStatus(it.userId, names[it.userId], it.amountMinor, true) }
        return current + departed
    }

    /**
     * FR-PLN-010, DEC-144: the member accepts their share choosing one of their own accounts, and can change
     * it. Both are online writes, never queued (DEC-147); the device keeps the choice once it is accepted.
     */
    suspend fun acceptShare(planId: String, sourceAccountId: String): SocialAnswer<String> = guardedSuspend("plans.accept", SocialAnswer.NoConnection) {
        val plan = db.sharedPlans().plan(planId) ?: return@guardedSuspend SocialAnswer.Refused("BR-XCT-008", "not_found")
        if (sourceAccountId == plan.accountId) return@guardedSuspend SocialAnswer.Refused(SharedPlans.SHARE_RULE, "source")
        db.groups().ownAccount(sourceAccountId) ?: return@guardedSuspend SocialAnswer.Refused("BR-XCT-008", "not_found")
        val payload = buildJsonObject { put("planId", planId); put("sourceAccountId", sourceAccountId) }
        val answer = online.send("AcceptPlanShare", planId, payload, OnlineCommands.jointAccount(plan.accountId))
        if (answer is SocialAnswer.Done) {
            val current = db.sharedPlans().settings(planId)
            db.sharedPlans().upsertSettings(
                PlanMemberEntity(current?.id ?: UUID.randomUUID().toString(), planId, sourceAccountId, current?.categoryId, current?.version ?: 0),
            )
        }
        done(answer, planId)
    }

    /** DEC-148: the plan passed to the user without a category, which they are asked to choose. */
    suspend fun needsCategory(planId: String): Boolean = db.sharedPlans().needsCategory(planId)

    /**
     * FR-PLN-010, DEC-144: the member's share of [occurrenceId] becomes a transfer from their source account
     * into the joint account, online and once. [sourceAmountMinor] is what leaves the source account when
     * its currency differs (BR-PLN-010).
     */
    suspend fun confirmShare(occurrenceId: String, sourceAmountMinor: Long? = null): SocialAnswer<String> = guardedSuspend("plans.share", SocialAnswer.NoConnection) {
        val plan = db.sharedPlans().planOf(occurrenceId) ?: return@guardedSuspend SocialAnswer.Refused("BR-XCT-008", "not_found")
        val me = db.profile().myId()
        val share = shares(plan).filter { it.userId == me }.sumOf { it.amountMinor }
        val confirmed = db.sharedPlans().paid(occurrenceId).any { it.userId == me }
        val source = db.sharedPlans().settings(plan.id)?.sourceAccountId
        (SharedPlans.checkShare(source != null, share, confirmed, db.sharedPlans().state(occurrenceId) == "skipped") as? RuleResult.Rejected)?.let { return@guardedSuspend refused(it) }
        val transactionId = UUID.randomUUID().toString()
        val payload = buildJsonObject { put("occurrenceId", occurrenceId); put("transactionId", transactionId); put("sourceAmountMinor", sourceAmountMinor) }
        done(online.send("ConfirmPlanShare", transactionId, payload, OnlineCommands.jointAccount(plan.accountId)), transactionId)
    }

    /** AC-PLN-009-09: the category proposed for paying the plan: the plan's for its owner, the remembered one for another member. */
    suspend fun proposedCategory(planId: String): String? {
        val plan = db.plans().payment(planId) ?: return null
        val remembered = db.sharedPlans().settings(planId)?.categoryId
        return if (plan.ownerId == null) plan.categoryId ?: remembered else remembered
    }

    /**
     * FR-PLN-009, DEC-126, DEC-145: any member records the payment of [occurrenceId] from the joint account,
     * online; another member uses a category of their own, remembered for the next times. The first payment
     * closes the occurrence for everyone.
     */
    suspend fun pay(occurrenceId: String, categoryId: String? = null, amountMinor: Long? = null): SocialAnswer<String> = guardedSuspend("plans.pay", SocialAnswer.NoConnection) {
        val plan = db.sharedPlans().planOf(occurrenceId) ?: return@guardedSuspend SocialAnswer.Refused("BR-XCT-008", "not_found")
        (SharedPlans.checkPayment(db.sharedPlans().state(occurrenceId) == "pending") as? RuleResult.Rejected)?.let { return@guardedSuspend refused(it) }
        val owner = plan.ownerId == null
        val category = SharedPlans.paymentCategory(owner, plan.categoryId, categoryId, db.sharedPlans().settings(plan.id)?.categoryId)
        (category as? RuleResult.Rejected)?.let { return@guardedSuspend refused(it) }
        val transactionId = UUID.randomUUID().toString()
        val payload = buildJsonObject {
            put("occurrenceId", occurrenceId); put("transactionId", transactionId); put("categoryId", categoryId); put("amountMinor", amountMinor)
        }
        done(online.send("PaySharedOccurrence", transactionId, payload, OnlineCommands.jointAccount(plan.accountId)), transactionId)
    }

    private fun refused(rejected: RuleResult.Rejected) = SocialAnswer.Refused(rejected.violation.ruleId, rejected.violation.detail)

    /** The id of what was sent once it is accepted; any other answer as it came. */
    @Suppress("UNCHECKED_CAST")
    private fun done(answer: SocialAnswer<Unit>, id: String): SocialAnswer<String> =
        if (answer is SocialAnswer.Done) SocialAnswer.Done(id) else answer as SocialAnswer<String>
}
