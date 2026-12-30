package com.yourfinanceapp.app.pockets.domain

import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PocketMoveEntity
import com.yourfinanceapp.app.core.db.TransactionEntity
import com.yourfinanceapp.rules.account.Pockets
import com.yourfinanceapp.rules.ledger.TransactionType
import java.math.BigDecimal

/** An income as it is, or was: what entered which account. */
data class AccountIncome(val accountId: String, val amountMinor: Long) {
    companion object {
        /** Null when it is not an income: transfers, loans and what a purchase gives back are not one (BR-ACC-035). */
        fun of(transaction: TransactionEntity): AccountIncome? =
            if (transaction.type == TransactionType.INCOME.code && !transaction.deleted) transaction.accountId?.let { AccountIncome(it, transaction.amountMinor) } else null
    }
}

/** BR-ACC-035: the part of each new income that goes to the pockets of its account, exactly as the server shares it. Runs inside the caller's transaction. */
class PocketIncome(private val db: AppDatabase) {
    /** Shares the income [transactionId], which was [before] and is [after] now. Call it before the balance is checked. */
    suspend fun share(transactionId: String, recordedAt: Long, before: AccountIncome?, after: AccountIncome?) {
        val given = db.pockets().movesOfIncome(transactionId).groupBy { it.pocketId }
        // Only a new income of the account is shared: correcting one from before the pocket took its part changes nothing.
        val isNew = after != null && before?.accountId != after.accountId
        for (accountId in listOfNotNull(before?.accountId, after?.accountId).distinct()) {
            val income = after?.takeIf { it.accountId == accountId }
            val pockets = db.pockets().of(accountId).associateBy { it.id }
            val parts = pockets.values.mapNotNull { pocket ->
                val moves = given[pocket.id].orEmpty()
                // A corrected income keeps the percentage it was shared with.
                val applied = moves.firstNotNullOfOrNull { it.incomePercent }
                val percent = applied ?: pocket.incomePercent?.takeIf { isNew && income != null } ?: return@mapNotNull null
                Pockets.IncomePart(pocket.id, BigDecimal(percent), pocket.amountMinor, moves.sumOf { it.deltaMinor }, moves.size)
            }
            for (move in Pockets.shareIncome(transactionId, income?.amountMinor, parts)) {
                db.pockets().upsert(pockets.getValue(move.pocketId).copy(amountMinor = move.afterMinor))
                db.pockets().addMove(PocketMoveEntity(move.id, move.pocketId, move.deltaMinor, move.afterMinor, recordedAt, transactionId = transactionId, incomePercent = move.percent.toPlainString()))
            }
        }
    }

    /**
     * An income the server had rejected was corrected where it waited: the server will see it once, already
     * corrected, so what it left in each pocket is one move.
     */
    suspend fun asOne(transactionId: String) {
        for ((pocketId, moves) in db.pockets().movesOfIncome(transactionId).groupBy { it.pocketId }) {
            moves.forEach { db.pockets().deleteMove(it.id) }
            val left = moves.sumOf { it.deltaMinor }
            if (left != 0L) db.pockets().addMove(moves.last().copy(id = Pockets.moveId(transactionId, pocketId, 0), deltaMinor = left))
        }
    }

    /** The income was given up and never reached the server: its parts leave the pockets. */
    suspend fun forget(transactionId: String) {
        for ((pocketId, moves) in db.pockets().movesOfIncome(transactionId).groupBy { it.pocketId }) {
            db.pockets().pocket(pocketId)?.let { db.pockets().upsert(it.copy(amountMinor = maxOf(0, it.amountMinor - moves.sumOf { move -> move.deltaMinor }))) }
            moves.forEach { db.pockets().deleteMove(it.id) }
        }
    }
}
