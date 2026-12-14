package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** A linked debt (BR-DBT-012): the lender's debt and, once accepted, the friend's. Both people have it. */
@Entity(tableName = "debt_link", indices = [Index("lenderDebtId"), Index("borrowerDebtId")])
data class DebtLinkEntity(
    @PrimaryKey val id: String,
    val lenderId: String,
    val borrowerId: String,
    val lenderDebtId: String,
    val borrowerDebtId: String?,
    val currency: String,
    val amountMinor: Long,
    /** ISO date. */
    val dueDate: String,
    /** pending or accepted. */
    val state: String,
    val version: Long,
)

/** A repayment waiting for the lender, an adjustment or a due date proposed (BR-DBT-013, BR-DBT-014). */
@Entity(tableName = "debt_link_event", indices = [Index("linkId")])
data class DebtLinkEventEntity(
    @PrimaryKey val id: String,
    val linkId: String,
    /** repayment, adjustment or due_date. */
    val kind: String,
    val authorId: String?,
    val amountMinor: Long?,
    val dueDate: String?,
    val state: String,
    val createdAt: Long,
    val version: Long,
    /** When the other person accepted or declined it (DEC-165); null while pending. */
    val decidedAt: Long? = null,
)

/** Linked debts (FR-DBT-010 to FR-DBT-013). */
@Dao
interface DebtLinkDao {
    @Query("select * from debt_link order by id") fun observeLinks(): Flow<List<DebtLinkEntity>>
    @Query("select * from debt_link where id = :id") suspend fun link(id: String): DebtLinkEntity?
    @Query("select * from debt_link where :debtId in (lenderDebtId, borrowerDebtId)") suspend fun linkOf(debtId: String): DebtLinkEntity?
    @Query("select * from debt_link_event where linkId = :linkId order by createdAt, id") fun observeEvents(linkId: String): Flow<List<DebtLinkEventEntity>>
    @Query("select * from debt_link_event where id = :id") suspend fun event(id: String): DebtLinkEventEntity?
    /** DEC-165: the adjustments both people accepted, which changed the outstanding amount of both debts. */
    @Query("select * from debt_link_event where linkId = :linkId and kind = 'adjustment' and state = 'accepted'") suspend fun acceptedAdjustments(linkId: String): List<DebtLinkEventEntity>
    /** A link the given user borrows in. */
    @Query("select * from debt_link where id = :id and borrowerId = :userId") suspend fun borrowed(id: String, userId: String): DebtLinkEntity?
    /** A link the given user lends in. */
    @Query("select * from debt_link where id = :id and lenderId = :userId") suspend fun lent(id: String, userId: String): DebtLinkEntity?
    @Query("select * from debt_link_event where id = :id and kind = 'repayment'") suspend fun repayment(id: String): DebtLinkEventEntity?
    @Query("select * from debt_link_event where id = :id and kind <> 'repayment'") suspend fun proposal(id: String): DebtLinkEventEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertLink(link: DebtLinkEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertEvent(event: DebtLinkEventEntity)
    @Query("delete from debt_link_event where linkId = :linkId") suspend fun deleteEventsOf(linkId: String)
    @Query("delete from debt_link where id = :id") suspend fun deleteLink(id: String)
}
