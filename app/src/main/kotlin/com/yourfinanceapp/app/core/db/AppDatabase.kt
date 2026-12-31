package com.yourfinanceapp.app.core.db

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * The device database: the source of truth for everything the app shows (ADR-0002). It mirrors the
 * user's server tables and adds the outbox and the sync state.
 */
@Database(
    entities = [
        AccountEntity::class, CategoryEntity::class, TagEntity::class, CounterpartyEntity::class, TransactionEntity::class, TransactionTagEntity::class, TransactionOperatingCostEntity::class,
        AccountEntryEntity::class, PlannedPaymentEntity::class, PlannedPaymentTagEntity::class, OccurrenceEntity::class, OutboxEntity::class, SyncStateEntity::class,
        CurrencyEntity::class, ExchangeRateEntity::class, NotificationEntity::class, NotificationPreferenceEntity::class,
        DebtEntity::class, DebtRecordEntity::class, DebtDueDateChangeEntity::class, PreferencesEntity::class, ProfileEntity::class,
        FriendEntity::class, FriendRequestEntity::class, BlockedUserEntity::class, MembershipEntity::class, InvitationEntity::class,
        ShoppingListEntity::class, ShoppingItemEntity::class, GroupEntity::class, GroupSharedAccountEntity::class, SharedAccountEntity::class,
        SharedTransactionEntity::class, SharedCategoryEntity::class, GroupBudgetEntity::class, SplitEntity::class, SplitShareEntity::class,
        GroupActivityEntity::class, ConversationEntity::class, ActivityEntity::class, AccountMemberSettingEntity::class,
        GoalEntity::class, GoalAccountEntity::class, BudgetEntity::class, BudgetScopeEntity::class, DebtLinkEntity::class, DebtLinkEventEntity::class,
        PlanMemberEntity::class, SharePaymentEntity::class, HomeLayoutEntity::class,
        CreditLimitChangeEntity::class, CardEntity::class, PocketEntity::class, PocketMoveEntity::class, GoalPocketEntity::class,
        ChallengeEntity::class, ChallengeEntryEntity::class,
        RaisedNotificationEntity::class, FiredAlertEntity::class, NoticeStateEntity::class,
    ],
    version = AppDatabase.VERSION,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun ledger(): LedgerDao
    abstract fun plans(): PlanDao
    abstract fun outbox(): OutboxDao
    abstract fun sync(): SyncDao
    abstract fun currencies(): CurrencyDao
    abstract fun notifications(): NotificationDao
    abstract fun counterparties(): CounterpartyDao
    abstract fun debts(): DebtDao
    abstract fun reload(): ReloadDao
    abstract fun preferences(): PreferencesDao
    abstract fun home(): HomeDao
    abstract fun profile(): ProfileDao
    abstract fun social(): SocialDao
    abstract fun sharing(): SharingDao
    abstract fun shopping(): ShoppingDao
    abstract fun groups(): GroupDao
    abstract fun activity(): ActivityDao
    abstract fun planning(): PlanningDao
    abstract fun challenges(): ChallengeDao
    abstract fun links(): DebtLinkDao
    abstract fun sharedPlans(): SharedPlanDao
    abstract fun creditLimits(): CreditLimitDao
    abstract fun cards(): CardDao
    abstract fun pockets(): PocketDao
    abstract fun notices(): NoticeDao

    companion object {
        const val NAME = "your-finance-app.db"
        const val VERSION = 60
    }
}
