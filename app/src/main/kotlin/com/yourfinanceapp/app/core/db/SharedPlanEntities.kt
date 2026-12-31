package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** The user's own settings of a shared fixed expense: the source account of their share and their remembered category (DEC-144, DEC-145). */
@Entity(tableName = "plan_member", indices = [Index(value = ["planId"], unique = true)])
data class PlanMemberEntity(
    @PrimaryKey val id: String,
    val planId: String,
    val sourceAccountId: String?,
    val categoryId: String?,
    val version: Long,
)

/** A member's confirmed share of an occurrence, with its amount at that time (FR-PLN-011, BR-PLN-017). */
@Entity(tableName = "share_payment", indices = [Index("occurrenceId")])
data class SharePaymentEntity(
    @PrimaryKey val id: String,
    val occurrenceId: String,
    val userId: String,
    val amountMinor: Long,
    val transactionId: String,
    val version: Long,
)

/** Shared fixed expenses (FR-PLN-009 to FR-PLN-011). */
@Dao
interface SharedPlanDao {
    @Query("select * from plan_member where planId = :planId") suspend fun settings(planId: String): PlanMemberEntity?
    @Query("select * from planned_payment where id = :id and split is not null") suspend fun plan(id: String): PlannedPaymentEntity?
    @Query("select p.* from planned_payment p join occurrence o on o.plannedPaymentId = p.id where o.id = :occurrenceId and p.split is not null")
    suspend fun planOf(occurrenceId: String): PlannedPaymentEntity?
    @Query("select coalesce((select state from occurrence where id = :occurrenceId), '')") suspend fun state(occurrenceId: String): String

    /** FR-PLN-010: the dates from [from] of the shared fixed expenses whose share [userId] has not confirmed, but for the skipped ones. */
    @Query(
        "select o.* from occurrence o join planned_payment p on p.id = o.plannedPaymentId where p.split is not null and o.state <> 'skipped' and o.dueDate >= :from " +
            "and not exists (select 1 from share_payment s where s.occurrenceId = o.id and s.userId = :userId) order by o.dueDate, o.id",
    )
    suspend fun unconfirmed(userId: String, from: String): List<OccurrenceEntity>
    @Query("select exists (select 1 from planned_payment where id = :id and split is not null and ownerId is null and categoryId is null)")
    suspend fun needsCategory(id: String): Boolean
    /** AC-PLN-009-08: only the owner is offered changing it. */
    @Query("select exists (select 1 from planned_payment where id = :id and split is not null and ownerId is null)") suspend fun owns(id: String): Boolean
    @Query("select * from share_payment where occurrenceId = :occurrenceId order by userId") suspend fun paid(occurrenceId: String): List<SharePaymentEntity>
    @Query("select * from share_payment where occurrenceId = :occurrenceId order by userId") fun observePaid(occurrenceId: String): Flow<List<SharePaymentEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertSettings(settings: PlanMemberEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertPaid(paid: SharePaymentEntity)
    @Query("delete from plan_member where id = :id or planId = :id") suspend fun deleteSettings(id: String)
    @Query("delete from share_payment where id = :id or occurrenceId = :id") suspend fun deletePaid(id: String)
    @Query("delete from share_payment where occurrenceId in (select id from occurrence where plannedPaymentId = :planId)") suspend fun deletePaidOfPlan(planId: String)
}
