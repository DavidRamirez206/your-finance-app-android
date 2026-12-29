package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Money of an account set aside under a name (FR-ACC-027); the balance of the account still holds [amountMinor]. */
@Entity(tableName = "pocket", indices = [Index("accountId")])
data class PocketEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val name: String,
    val color: String,
    val icon: String,
    val amountMinor: Long = 0,
    val version: Long = 0,
    /** BR-ACC-035: the part of each new income of the account that goes here, in percent; null when none. */
    val incomePercent: String? = null,
)

/** Money put in a pocket, positive, or taken out of it, negative (FR-ACC-028). */
@Entity(tableName = "pocket_move", indices = [Index("pocketId")])
data class PocketMoveEntity(
    @PrimaryKey val id: String,
    val pocketId: String,
    val deltaMinor: Long,
    val amountAfterMinor: Long,
    val recordedAt: Long,
    val version: Long = 0,
    /** BR-ACC-035: the income that made the move and the percentage it had then; null when the user made it. */
    val transactionId: String? = null,
    val incomePercent: String? = null,
)

/** A pocket that saves for a goal; each pocket for at most one (BR-GOL-009). */
@Entity(tableName = "goal_pocket", primaryKeys = ["goalId", "pocketId"], indices = [Index("pocketId")])
data class GoalPocketEntity(val goalId: String, val pocketId: String)

/** What the pockets of an account hold together. */
data class PocketedAccount(val accountId: String, val amountMinor: Long)

@Dao
interface PocketDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(pocket: PocketEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun addMove(move: PocketMoveEntity)
    @Query("select * from pocket where id = :id") suspend fun pocket(id: String): PocketEntity?
    @Query("select * from pocket order by name collate nocase, id") suspend fun all(): List<PocketEntity>
    @Query("select * from pocket where accountId = :accountId order by name collate nocase, id") suspend fun of(accountId: String): List<PocketEntity>
    @Query("select * from pocket where accountId = :accountId order by name collate nocase, id") fun observe(accountId: String): Flow<List<PocketEntity>>
    @Query("select * from pocket_move where pocketId = :pocketId order by recordedAt desc, id") fun observeMoves(pocketId: String): Flow<List<PocketMoveEntity>>
    @Query("select * from pocket_move where id = :id") suspend fun move(id: String): PocketMoveEntity?

    /** BR-ACC-032: what of the balance of the account is set aside. */
    @Query("select coalesce(sum(amountMinor), 0) from pocket where accountId = :accountId") suspend fun pocketedMinor(accountId: String): Long
    @Query("select accountId, sum(amountMinor) as amountMinor from pocket group by accountId") suspend fun pocketed(): List<PocketedAccount>
    @Query("select accountId, sum(amountMinor) as amountMinor from pocket group by accountId") fun observePocketed(): Flow<List<PocketedAccount>>

    /** BR-ACC-035: what an income put in the pockets, and what it took back when it changed. */
    @Query("select * from pocket_move where transactionId = :transactionId") suspend fun movesOfIncome(transactionId: String): List<PocketMoveEntity>
    /** Pockets that hold part of an income still waiting to be uploaded: their rows from the server would undo it. */
    @Query("select distinct pocketId from pocket_move where transactionId in (select id from `transaction` where syncState <> 'SYNCED')") suspend fun withWaitingIncomes(): List<String>
    @Query("delete from pocket_move where pocketId = :pocketId and version = 0 and transactionId is not null") suspend fun deleteUnsyncedIncomeMoves(pocketId: String)

    @Query("delete from pocket_move where id = :id") suspend fun deleteMove(id: String)
    @Query("delete from pocket_move where pocketId = :pocketId") suspend fun deleteMovesOf(pocketId: String)
    @Query("delete from pocket where id = :id") suspend fun delete(id: String)
    @Query("delete from pocket_move where version = 0") suspend fun deleteUnsyncedMoves()
    @Query("delete from pocket where version = 0") suspend fun deleteUnsynced()

    // The pockets of the goals (BR-GOL-009).
    @Query("select pocketId from goal_pocket where goalId = :goalId order by pocketId") suspend fun ofGoal(goalId: String): List<String>
    @Query("select goalId from goal_pocket where pocketId = :pocketId") suspend fun goalOf(pocketId: String): String?
    @Query("select g.goalId from goal_pocket g join pocket p on p.id = g.pocketId where p.accountId = :accountId") suspend fun goalsOfAccount(accountId: String): List<String>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun link(links: List<GoalPocketEntity>)
    @Query("delete from goal_pocket where goalId = :goalId") suspend fun unlinkGoal(goalId: String)
    @Query("delete from goal_pocket where pocketId = :pocketId") suspend fun unlink(pocketId: String)
}

/** What the pockets of each account hold, by its id. */
suspend fun PocketDao.pocketedByAccount(): Map<String, Long> = pocketed().associate { it.accountId to it.amountMinor }

/** A pocket goes with its history and its place in a goal. */
suspend fun PocketDao.remove(pocketId: String) {
    deleteMovesOf(pocketId)
    unlink(pocketId)
    delete(pocketId)
}

suspend fun PocketDao.removeOf(accountId: String) = of(accountId).forEach { remove(it.id) }
