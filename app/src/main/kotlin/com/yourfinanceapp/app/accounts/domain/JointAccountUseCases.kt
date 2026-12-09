package com.yourfinanceapp.app.accounts.domain

import com.yourfinanceapp.app.accounts.data.JointAccountApi
import com.yourfinanceapp.app.accounts.data.MemberAlerts
import com.yourfinanceapp.app.core.db.AccountMemberSettingEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.ChatMessageEntity
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.notification.BalanceAlerts
import com.yourfinanceapp.rules.sharing.Contributions
import com.yourfinanceapp.rules.sharing.JointMovement
import kotlinx.coroutines.flow.Flow

/**
 * Joint accounts (FR-ACC-016 to FR-ACC-021, ADR-0027). A joint account is among the user's accounts and
 * counts in their totals, but it is never written on the device first: each change is checked here like
 * any other, sent to the server, and stored only when the download that follows brings it (BR-ACC-020).
 * Offline it is refused at once. Sharing, leaving and removing members are the common sharing actions.
 */
class JointAccountUseCases(
    private val db: AppDatabase,
    private val online: OnlineCommands,
    private val api: JointAccountApi,
    private val isOnline: () -> Boolean,
    private val refresh: suspend () -> Unit,
) {
    /** BR-ACC-025: someone besides the owner is a member. */
    suspend fun isJoint(accountId: String): Boolean = db.sharing().isJoint(accountId)

    /**
     * FR-ACC-017, FR-ACC-018, BR-ACC-022: runs [change], a change of transactions that touches the joint
     * account [accountId] (record, edit, reclassify, delete, confirm a planned payment or an installment),
     * with all its checks, and sends it instead of storing it.
     */
    suspend fun <T> write(accountId: String, change: suspend () -> RuleResult<T>): SocialAnswer<T> =
        online.sendChange(OnlineCommands.jointAccount(accountId), change)

    /** FR-CHT-003: the events of a shared thing's chat, in the server's order. */
    fun observeChat(kind: String, thingId: String): Flow<List<ChatMessageEntity>> = db.chat().observeMessages(kind, thingId)

    /**
     * FR-SHR-005, BR-SHR-007: what each member put into the account between [from] and [until] (UTC
     * milliseconds, inclusive): transfers in minus the outflows they recorded. The key is the member's
     * user id; null stands for "Deleted user".
     */
    suspend fun contributions(accountId: String, from: Long, until: Long): Map<String?, Long> = guardedSuspend("joint.contributions", emptyMap()) {
        val me = db.profile().myId()
        Contributions.jointAccount(
            db.chat().movementsOf(accountId, from, until).map {
                JointMovement(
                    authorId = if (it.authorKnown) it.recordedBy ?: me else null, type = TransactionType.fromCode(it.type),
                    intoAccount = it.destinationAccountId == accountId || (it.accountId == accountId && it.type == TransactionType.INCOME.code),
                    amountMinor = if (it.destinationAccountId == accountId) it.destinationAmountMinor ?: it.amountMinor else it.amountMinor,
                )
            },
        )
    }

    /** FR-ACC-020: the alerts of a member who is not the owner; the owner's are the account's own. */
    fun observeAlerts(accountId: String): Flow<AccountMemberSettingEntity?> = db.chat().observeSetting(accountId)

    /** FR-ACC-020, BR-ACC-006, BR-ACC-007: each member's own thresholds, online only. */
    suspend fun setAlerts(accountId: String, alerts: MemberAlerts): SocialAnswer<Unit> = guardedSuspend("joint.setAlerts", SocialAnswer.NoConnection) {
        if (alerts.minEnabled) (BalanceAlerts.checkMinimumThreshold(alerts.minThresholdMinor) as? RuleResult.Rejected)?.let { return@guardedSuspend SocialAnswer.Refused(it.violation.ruleId, "threshold") }
        if (alerts.maxEnabled) (BalanceAlerts.checkMaximumThreshold(alerts.maxThresholdMinor) as? RuleResult.Rejected)?.let { return@guardedSuspend SocialAnswer.Refused(it.violation.ruleId, "threshold") }
        if (!isOnline()) return@guardedSuspend SocialAnswer.Offline
        val answer = api.setAlerts(accountId, alerts)
        if (answer is SocialAnswer.Done) guardedSuspend("joint.refresh", Unit) { refresh() }
        answer
    }
}
