package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * The home layout of the profile (BR-HOM-006): the movable cards in order, the accounts chosen for the
 * accounts card and the period of each card (DEC-153), as the server keeps them.
 */
@Entity(tableName = "home_layout")
data class HomeLayoutEntity(
    @PrimaryKey val id: Int = 0,
    /** Card codes in order, separated by commas; empty for a home with only its fixed cards. */
    val cards: String,
    /** Account ids in order, separated by commas; empty when the user never chose (BR-HOM-001). */
    val accounts: String = "",
    /** `card=period` pairs separated by commas. */
    val periods: String = "",
)

@Dao
interface HomeDao {
    @Query("select * from home_layout where id = 0") suspend fun get(): HomeLayoutEntity?
    @Query("select * from home_layout where id = 0") fun observe(): kotlinx.coroutines.flow.Flow<HomeLayoutEntity?>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(layout: HomeLayoutEntity)
    @Query("select * from `transaction` where not deleted order by happenedAt desc, recordedAt desc, recordSeq desc, id desc limit :count") suspend fun latest(count: Int): List<TransactionEntity>
}
