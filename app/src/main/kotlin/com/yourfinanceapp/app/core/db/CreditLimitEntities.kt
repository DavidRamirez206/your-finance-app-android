package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/** A limit of a credit card from [effectiveAt], a UTC instant in milliseconds (DEC-164, BR-STA-009). */
@Entity(tableName = "credit_limit_change", indices = [Index("accountId")])
data class CreditLimitChangeEntity(
    @PrimaryKey val id: String,
    val accountId: String,
    val limitMinor: Long,
    val effectiveAt: Long,
    val version: Long = 0,
)

@Dao
interface CreditLimitDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(change: CreditLimitChangeEntity)
    @Query("select * from credit_limit_change where accountId = :accountId order by effectiveAt") suspend fun of(accountId: String): List<CreditLimitChangeEntity>
    @Query("delete from credit_limit_change where id = :id") suspend fun delete(id: String)
    @Query("delete from credit_limit_change where accountId = :accountId") suspend fun deleteOf(accountId: String)
}
