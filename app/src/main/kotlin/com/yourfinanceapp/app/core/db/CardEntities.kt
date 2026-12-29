package com.yourfinanceapp.app.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * A card, a thing of its own (DEC-247). A debit card has its [name] and always the [accountId] it spends from. A credit
 * card has the id of its own record in the accounts, where its name, debt and limit are, and may have the [accountId] it
 * is paid from.
 */
@Entity(tableName = "card", indices = [Index("accountId")])
data class CardEntity(
    @PrimaryKey val id: String,
    /** `CardKind` code. */
    val kind: String,
    val name: String? = null,
    val accountId: String? = null,
    val version: Long = 0,
)

@Dao
interface CardDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(card: CardEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertIfMissing(card: CardEntity)
    @Query("select * from card where id = :id") suspend fun card(id: String): CardEntity?
    @Query("select * from card order by name, id") suspend fun all(): List<CardEntity>
    @Query("select * from card order by name, id") fun observe(): Flow<List<CardEntity>>
    @Query("select * from card where accountId = :accountId") suspend fun of(accountId: String): List<CardEntity>

    /**
     * BR-TRX-028: the debit card to keep: the [requested] one while it spends from the account, or [kept], the one it
     * had. One that was deleted or moved never stops what was paid with it.
     */
    suspend fun debitCard(requested: String?, accountId: String?, method: String?, kept: String? = null): String? = when {
        method != com.yourfinanceapp.rules.ledger.PaymentMethod.DEBIT_CARD.code || accountId == null -> null
        requested == null || requested == kept -> kept
        else -> card(requested)?.takeIf { it.name != null && it.accountId == accountId }?.id
    }

    @Query("delete from card where id = :id") suspend fun delete(id: String)

    /** DEC-280: what was paid, or is planned, with a card that goes stays without it, as on the server. */
    @Query("update `transaction` set debitCardId = null where debitCardId is not null and debitCardId not in (select id from card)") suspend fun forgetInMovements()
    @Query("update planned_payment set debitCardId = null where debitCardId is not null and debitCardId not in (select id from card)") suspend fun forgetInPlans()

    /** BR-ACC-027: the debit cards of an account that goes go with it; a credit card stays without it. */
    @Query("delete from card where accountId = :accountId and kind = 'debit'") suspend fun deleteDebitOf(accountId: String)
    @Query("update card set accountId = null where accountId = :accountId") suspend fun unlink(accountId: String)
    @Query("delete from card where version = 0") suspend fun deleteUnsynced()

    /** BR-ACC-030: the planned payment that is the handling fee of a card. */
    @Query("select * from planned_payment where cardId = :cardId") suspend fun fee(cardId: String): PlannedPaymentEntity?
    @Query("select count(*) from planned_payment where cardId is not null and accountId = :accountId") suspend fun feesOf(accountId: String): Int
}
