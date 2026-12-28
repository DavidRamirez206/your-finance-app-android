package com.yourfinanceapp.app.sharing.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.sharing.Contributions
import com.yourfinanceapp.rules.sharing.JointMovement

/**
 * BR-SHR-007: what each member put into a shared thing that lives on a joint account: transfers into the
 * account minus the outflows they recorded from it. Joint accounts use it as it is; a shared goal uses it
 * for its account, a shared fixed expense or a linked debt for the movements that belong to it, chosen
 * with [belongs]. The key is the member's user id; null stands for "Deleted user" (BR-ACC-024).
 */
class MemberContributions(private val db: AppDatabase) {
    suspend fun ofAccount(accountId: String, from: Long = 0, until: Long = Long.MAX_VALUE, belongs: (TransactionEntity) -> Boolean = { true }): Map<String?, Long> {
        val me = db.profile().myId()
        return Contributions.jointAccount(
            // BR-TRX-031: an expense that came back took nothing out, and what came back is nobody's contribution.
            db.activity().movementsOf(accountId, from, until).filter { belongs(it) && !com.yourfinanceapp.rules.ledger.TransactionOrigin.fromCode(it.origin).givesBack && it.refundedMinor < it.amountMinor }.map {
                val into = it.destinationAccountId == accountId
                JointMovement(
                    authorId = if (it.authorKnown) it.recordedBy ?: me else null, type = TransactionType.fromCode(it.type),
                    intoAccount = into || it.type == TransactionType.INCOME.code, amountMinor = if (into) it.destinationAmountMinor ?: it.amountMinor else it.amountMinor - it.refundedMinor,
                )
            },
        )
    }
}
