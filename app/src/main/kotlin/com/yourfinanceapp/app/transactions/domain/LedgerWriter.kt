package com.yourfinanceapp.app.transactions.domain

import com.yourfinanceapp.app.core.RuleStop
import com.yourfinanceapp.app.core.sync.requireWritable
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.AccountEntryEntity
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.orStop
import com.yourfinanceapp.app.core.time.RecordedTime
import com.yourfinanceapp.rules.ledger.AccountLimits
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.LatestTransaction
import com.yourfinanceapp.rules.ledger.LedgerEntry
import java.time.Instant

/**
 * The effects of transactions on account balances, shared by every feature that records transactions
 * (transactions, installments, debts). Runs inside the caller's local transaction and raises [RuleStop].
 */
class LedgerWriter(private val db: AppDatabase) {
    /** What bounds the balance: its floor, and what its pockets set aside (BR-ACC-004, BR-ACC-032). */
    suspend fun limits(account: AccountEntity) = AccountLimits(AccountType.fromCode(account.type), account.creditLimitMinor, db.pockets().pocketedMinor(account.id))

    /**
     * Replaces the effect [old] of a transaction with [new] in one operation (BR-TRX-012); every
     * resulting balance respects its account's bound (BR-TRX-008, BR-ACC-004).
     */
    suspend fun replaceEffects(transactionId: String, recordedAt: Long, old: Map<String, Long>, new: Map<String, Long>) {
        val accounts = (old.keys + new.keys).sorted().associateWith { db.ledger().account(it) ?: throw RuleStop("BR-XCT-008", "the account no longer exists") }
        db.requireWritable(accounts.keys)
        val balances = accounts.mapValues { (id, account) ->
            val balance = Math.addExact(Math.subtractExact(account.balanceMinor, old[id] ?: 0L), new[id] ?: 0L)
            if (balance != account.balanceMinor) limits(account).checkBalance(balance).orStop()
            balance
        }
        for ((id, account) in accounts) {
            val balance = balances.getValue(id)
            val newDelta = new[id]
            var lastSequence = account.lastSequence
            when {
                id in old && newDelta != null -> db.ledger().updateEntry(id, transactionId, newDelta, balance)
                id in old -> db.ledger().deleteEntry(id, transactionId)
                else -> {
                    lastSequence += 1
                    db.ledger().insertEntry(AccountEntryEntity(id, lastSequence, transactionId, newDelta!!, balance, recordedAt))
                }
            }
            db.ledger().setBalance(id, balance, lastSequence)
        }
    }

    /** BR-TRX-010: the transaction is the latest of every account it affects. */
    suspend fun requireLatest(transactionId: String, accountIds: Collection<String>) {
        val latest = accountIds.associateWith { accountId ->
            listOfNotNull(db.ledger().latestEntry(accountId)?.let { LedgerEntry(accountId, it.sequence, it.transactionId) })
        }
        LatestTransaction.checkFullEdit(transactionId, latest).orStop()
    }

    /** The recorded time of a new transaction on [accountIds]: never before their latest one (BR-XCT-007). */
    suspend fun notBeforeLatest(now: RecordedTime, accountIds: Collection<String>): RecordedTime {
        val latest = accountIds.mapNotNull { db.ledger().latestEntry(it)?.recordedAt }.maxOrNull()
        return if (latest != null && now.instant.toEpochMilli() < latest) now.copy(instant = Instant.ofEpochMilli(latest)) else now
    }
}
