package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** A savings challenge between friends (DEC-210); [closedAt] is set once its end date is over, in UTC milliseconds. */
@Entity(tableName = "challenge")
data class ChallengeEntity(@PrimaryKey val id: String, val ownerId: String, val name: String, val endsOn: String, val closedAt: Long?, val version: Long = 0)

/** A person in a challenge with the percentage reached of their goal; [goalId] means something only for the user's own entry (BR-GOL-008). */
@Entity(tableName = "challenge_entry", indices = [Index("challengeId"), Index("goalId")])
data class ChallengeEntryEntity(
    @PrimaryKey val id: String,
    val challengeId: String,
    val userId: String,
    val goalId: String,
    val percent: Int,
    val place: Int?,
    val version: Long = 0,
)

/** One line of a challenge's standings, with the person's public fields from their membership. */
data class StandingRow(
    val userId: String,
    val percent: Int,
    val place: Int?,
    val firstName: String?,
    val lastName: String?,
    val username: String?,
    val profileIcon: String?,
    val photoVersion: Int?,
)

@Dao
interface ChallengeDao {
    /** Open challenges first, the nearest end first; then the closed ones, newest first. */
    @Query("select * from challenge order by closedAt is not null, case when closedAt is null then endsOn end, closedAt desc, id")
    fun observeChallenges(): Flow<List<ChallengeEntity>>

    @Query("select * from challenge where id = :id") suspend fun challenge(id: String): ChallengeEntity?

    /** BR-GOL-008: highest percentage first. */
    @Query(
        "select e.userId as userId, e.percent as percent, e.place as place, m.firstName as firstName, m.lastName as lastName, " +
            "m.username as username, m.profileIcon as profileIcon, m.photoVersion as photoVersion " +
            "from challenge_entry e left join membership m on m.kind = 'challenge' and m.thingId = e.challengeId and m.userId = e.userId " +
            "where e.challengeId = :challengeId order by e.percent desc, e.userId",
    )
    fun observeStandings(challengeId: String): Flow<List<StandingRow>>

    @Query("select * from challenge_entry order by challengeId, percent desc, userId") fun observeEntries(): Flow<List<ChallengeEntryEntity>>

    /** BR-GOL-007: the user's goals already in an open challenge. */
    @Query("select e.goalId from challenge_entry e join challenge c on c.id = e.challengeId where e.userId = :userId and c.closedAt is null")
    suspend fun goalsInOpenChallenges(userId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertChallenge(challenge: ChallengeEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertEntry(entry: ChallengeEntryEntity)

    @Query("delete from challenge where id = :id") suspend fun deleteChallenge(id: String)
    @Query("delete from challenge_entry where challengeId = :challengeId") suspend fun deleteEntriesOf(challengeId: String)
    @Query("delete from challenge_entry where id = :id") suspend fun deleteEntry(id: String)
}
