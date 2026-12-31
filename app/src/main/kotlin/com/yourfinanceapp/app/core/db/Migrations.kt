package com.yourfinanceapp.app.core.db

import androidx.room.migration.Migration
import androidx.sqlite.execSQL

/**
 * Migrations of the local database (ADR-0011). Version [BETA] is the first that reaches testers: from it on,
 * every new version keeps the user's data and comes with its migration here and its test
 * (`MigrationsTest`). A version change without its migration fails that test, never on a phone.
 */
object Migrations {
    /** The schema of the beta; older versions only ever existed on developers' debug builds. */
    const val BETA = 22

    /** From [BETA] to [AppDatabase.VERSION], one step each. */
    val ALL: Array<Migration> = arrayOf(
        // DEC-160, ADR-0034: two preferences of the profile.
        migration(
            22, 23,
            "ALTER TABLE `preferences` ADD COLUMN `whiteText` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `preferences` ADD COLUMN `soundsEnabled` INTEGER NOT NULL DEFAULT 1",
        ),
        // DEC-161: the colors of the feminine icons in dark mode.
        migration(23, 24, "ALTER TABLE `preferences` ADD COLUMN `darkIconColors` TEXT NOT NULL DEFAULT 'orchid_lavender'"),
        // DEC-164: the limits of each credit card; DEC-165: when an adjustment of a linked debt was accepted.
        migration(
            24, 25,
            "CREATE TABLE IF NOT EXISTS `credit_limit_change` (`id` TEXT NOT NULL, `accountId` TEXT NOT NULL, `limitMinor` INTEGER NOT NULL, " +
                "`effectiveAt` INTEGER NOT NULL, `version` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_credit_limit_change_accountId` ON `credit_limit_change` (`accountId`)",
            "ALTER TABLE `debt_link_event` ADD COLUMN `decidedAt` INTEGER",
        ),
        // DEC-172: banks saved like people, and bank loans with their terms.
        migration(
            25, 26,
            "ALTER TABLE `counterparty` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'person'",
            "ALTER TABLE `debt` ADD COLUMN `source` TEXT NOT NULL DEFAULT 'person'",
            "ALTER TABLE `debt` ADD COLUMN `interestRate` TEXT",
            "ALTER TABLE `debt` ADD COLUMN `rateType` TEXT",
            "ALTER TABLE `debt` ADD COLUMN `termMonths` INTEGER",
        ),
        // DEC-173: a credit card's cash advance rate.
        migration(26, 27, "ALTER TABLE `account` ADD COLUMN `cashAdvanceRate` TEXT"),
        // DEC-182: people and banks used only once.
        migration(27, 28, "ALTER TABLE `counterparty` ADD COLUMN `saved` INTEGER NOT NULL DEFAULT 1"),
        // DEC-190: the itemized operating costs of an income with a gross amount.
        migration(
            28, 29,
            "CREATE TABLE IF NOT EXISTS `transaction_operating_cost` (`transactionId` TEXT NOT NULL, `position` INTEGER NOT NULL, `concept` TEXT NOT NULL, `amountMinor` INTEGER NOT NULL, PRIMARY KEY(`transactionId`, `position`))",
        ),
        // DEC-177: disabled accounts.
        migration(29, 30, "ALTER TABLE `account` ADD COLUMN `disabled` INTEGER NOT NULL DEFAULT 0"),
        // DEC-200: when each rate was fetched.
        migration(30, 31, "ALTER TABLE `exchange_rate` ADD COLUMN `fetchedAt` INTEGER"),
        // DEC-203: the icon of a shopping list.
        migration(31, 32, "ALTER TABLE `shopping_list` ADD COLUMN `icon` TEXT"),
        // DEC-204: the warranty reminders chosen by the user.
        migration(32, 33, "ALTER TABLE `notification_preference` ADD COLUMN `reminderDays` TEXT"),
        // DEC-206: up to three reminders of a planned payment.
        migration(33, 34, "ALTER TABLE `planned_payment` ADD COLUMN `reminders` TEXT"),
        // DEC-209: a split with friends belongs to no group (SQLite only drops NOT NULL by rebuilding the table),
        // and carries the currency of its expense.
        migration(
            34, 35,
            "CREATE TABLE IF NOT EXISTS `split_new` (`id` TEXT NOT NULL, `userId` TEXT NOT NULL, `groupId` TEXT, `transactionId` TEXT NOT NULL, `mode` TEXT NOT NULL, `version` INTEGER NOT NULL, `currency` TEXT, PRIMARY KEY(`id`))",
            "INSERT INTO `split_new` (`id`, `userId`, `groupId`, `transactionId`, `mode`, `version`) SELECT `id`, `userId`, `groupId`, `transactionId`, `mode`, `version` FROM `split`",
            "DROP TABLE `split`",
            "ALTER TABLE `split_new` RENAME TO `split`",
            "CREATE INDEX IF NOT EXISTS `index_split_groupId` ON `split` (`groupId`)",
            "CREATE INDEX IF NOT EXISTS `index_split_transactionId` ON `split` (`transactionId`)",
        ),
        // DEC-210: savings challenges between friends and everyone's percentage.
        migration(
            35, 36,
            "CREATE TABLE IF NOT EXISTS `challenge` (`id` TEXT NOT NULL, `ownerId` TEXT NOT NULL, `name` TEXT NOT NULL, `endsOn` TEXT NOT NULL, `closedAt` INTEGER, `version` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `challenge_entry` (`id` TEXT NOT NULL, `challengeId` TEXT NOT NULL, `userId` TEXT NOT NULL, `goalId` TEXT NOT NULL, `percent` INTEGER NOT NULL, `place` INTEGER, `version` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_challenge_entry_challengeId` ON `challenge_entry` (`challengeId`)",
            "CREATE INDEX IF NOT EXISTS `index_challenge_entry_goalId` ON `challenge_entry` (`goalId`)",
        ),
        // DEC-217: the app has no chat; what the server posted in the chat of a shared thing is its activity.
        migration(
            36, 37,
            "CREATE TABLE IF NOT EXISTS `activity` (`id` TEXT NOT NULL, `conversationId` TEXT NOT NULL, `authorId` TEXT, `authorName` TEXT, `event` TEXT NOT NULL, `amountMinor` INTEGER, `currency` TEXT, `receivedAt` INTEGER NOT NULL, `version` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "INSERT INTO `activity` (`id`, `conversationId`, `authorId`, `authorName`, `event`, `amountMinor`, `currency`, `receivedAt`, `version`) SELECT `id`, `conversationId`, `authorId`, `authorName`, `event`, `amountMinor`, `currency`, `receivedAt`, `version` FROM `chat_message` WHERE `event` IS NOT NULL",
            "CREATE INDEX IF NOT EXISTS `index_activity_conversationId_receivedAt` ON `activity` (`conversationId`, `receivedAt`)",
            "DROP TABLE `chat_message`",
            "CREATE TABLE IF NOT EXISTS `conversation_new` (`id` TEXT NOT NULL, `thingKind` TEXT NOT NULL, `thingId` TEXT NOT NULL, `version` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "INSERT INTO `conversation_new` (`id`, `thingKind`, `thingId`, `version`) SELECT `id`, `thingKind`, `thingId`, `version` FROM `conversation` WHERE `thingKind` IS NOT NULL AND `thingId` IS NOT NULL",
            "DROP TABLE `conversation`",
            "ALTER TABLE `conversation_new` RENAME TO `conversation`",
            "CREATE INDEX IF NOT EXISTS `index_conversation_thingKind_thingId` ON `conversation` (`thingKind`, `thingId`)",
            "DROP TABLE `conversation_member`",
            "DROP TABLE `chat_pending`",
            "DROP TABLE `chat_unread`",
        ),
        // DEC-227: a transaction keeps the amount and the currency the user typed.
        migration(37, 38, "ALTER TABLE `transaction` ADD COLUMN `originalAmountMinor` INTEGER", "ALTER TABLE `transaction` ADD COLUMN `originalCurrency` TEXT"),
        // DEC-232: a category may serve for income and expense at once.
        migration(38, 39, "ALTER TABLE `category` ADD COLUMN `bothTypes` INTEGER NOT NULL DEFAULT 0"),
        // DEC-235: the debit card of a savings or checking account.
        migration(39, 40, "ALTER TABLE `account` ADD COLUMN `debitCard` TEXT"),
        // DEC-237: up to how much an expense is small for the user.
        migration(40, 41, "ALTER TABLE `preferences` ADD COLUMN `smallExpenseMinor` INTEGER", "ALTER TABLE `preferences` ADD COLUMN `smallExpenseCurrency` TEXT"),
        // DEC-241: installments paid ahead. The rate and method of the plans already on the device come with a new download.
        migration(
            41, 42,
            "ALTER TABLE `transaction` ADD COLUMN `prepaidPlan` TEXT",
            "ALTER TABLE `planned_payment` ADD COLUMN `planRate` TEXT",
            "ALTER TABLE `planned_payment` ADD COLUMN `planMethod` TEXT",
            "UPDATE `sync_state` SET `resyncNeeded` = 1 WHERE EXISTS (SELECT 1 FROM `planned_payment` WHERE `installmentPlanId` IS NOT NULL)",
        ),
        // DEC-247, DEC-248: cards are things of their own, with the ids the server gives the ones there were; an account no longer has the name of one.
        migration(
            42, 43,
            "CREATE TABLE IF NOT EXISTS `card` (`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `name` TEXT, `accountId` TEXT, `version` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_card_accountId` ON `card` (`accountId`)",
            "INSERT INTO `card` (`id`, `kind`, `name`, `accountId`, `version`) SELECT `id`, 'debit', `debitCard`, `id`, 0 FROM `account` WHERE `debitCard` IS NOT NULL AND `ownerId` IS NULL",
            "INSERT OR IGNORE INTO `card` (`id`, `kind`, `version`) SELECT `id`, 'credit', 0 FROM `account` WHERE `type` = 'credit_card'",
            "CREATE TABLE IF NOT EXISTS `account_new` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `nameKey` TEXT NOT NULL, `description` TEXT NOT NULL, `type` TEXT NOT NULL, `currency` TEXT NOT NULL, `color` TEXT NOT NULL, `initialBalanceMinor` INTEGER NOT NULL, `balanceMinor` INTEGER NOT NULL, `excludedFromStatistics` INTEGER NOT NULL, `minAlertEnabled` INTEGER NOT NULL, `minAlertThresholdMinor` INTEGER, `maxAlertEnabled` INTEGER NOT NULL, `maxAlertThresholdMinor` INTEGER, `creditLimitMinor` INTEGER, `interestRate` TEXT, `rateType` TEXT, `termMonths` INTEGER, `cashAdvanceRate` TEXT, `disabled` INTEGER NOT NULL, `lastSequence` INTEGER NOT NULL, `version` INTEGER NOT NULL, `syncState` TEXT NOT NULL, `ownerId` TEXT, `createdAt` INTEGER, PRIMARY KEY(`id`))",
            "INSERT INTO `account_new` (`id`, `name`, `nameKey`, `description`, `type`, `currency`, `color`, `initialBalanceMinor`, `balanceMinor`, `excludedFromStatistics`, `minAlertEnabled`, `minAlertThresholdMinor`, `maxAlertEnabled`, `maxAlertThresholdMinor`, `creditLimitMinor`, `interestRate`, `rateType`, `termMonths`, `cashAdvanceRate`, `disabled`, `lastSequence`, `version`, `syncState`, `ownerId`, `createdAt`) SELECT `id`, `name`, `nameKey`, `description`, `type`, `currency`, `color`, `initialBalanceMinor`, `balanceMinor`, `excludedFromStatistics`, `minAlertEnabled`, `minAlertThresholdMinor`, `maxAlertEnabled`, `maxAlertThresholdMinor`, `creditLimitMinor`, `interestRate`, `rateType`, `termMonths`, `cashAdvanceRate`, `disabled`, `lastSequence`, `version`, `syncState`, `ownerId`, `createdAt` FROM `account`",
            "DROP TABLE `account`",
            "ALTER TABLE `account_new` RENAME TO `account`",
            "CREATE INDEX IF NOT EXISTS `index_account_nameKey` ON `account` (`nameKey`)",
            "ALTER TABLE `planned_payment` ADD COLUMN `cardId` TEXT",
        ),
        // DEC-250: the parts of shared expenses, downloaded again for the debts that were already one.
        migration(
            43, 44,
            "ALTER TABLE `debt` ADD COLUMN `sharedMinor` INTEGER",
            "ALTER TABLE `debt` ADD COLUMN `sharedTransactionId` TEXT",
            "ALTER TABLE `debt` ADD COLUMN `sharedAt` INTEGER",
            "ALTER TABLE `debt` ADD COLUMN `sharedCategoryId` TEXT",
            "UPDATE `sync_state` SET `resyncNeeded` = 1 WHERE EXISTS (SELECT 1 FROM `debt_link`)",
        ),
        // DEC-253: pockets, which nobody has yet.
        migration(
            44, 45,
            "CREATE TABLE IF NOT EXISTS `pocket` (`id` TEXT NOT NULL, `accountId` TEXT NOT NULL, `name` TEXT NOT NULL, `color` TEXT NOT NULL, `icon` TEXT NOT NULL, `amountMinor` INTEGER NOT NULL, `version` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_pocket_accountId` ON `pocket` (`accountId`)",
            "CREATE TABLE IF NOT EXISTS `pocket_move` (`id` TEXT NOT NULL, `pocketId` TEXT NOT NULL, `deltaMinor` INTEGER NOT NULL, `amountAfterMinor` INTEGER NOT NULL, `recordedAt` INTEGER NOT NULL, `version` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "CREATE INDEX IF NOT EXISTS `index_pocket_move_pocketId` ON `pocket_move` (`pocketId`)",
            "CREATE TABLE IF NOT EXISTS `goal_pocket` (`goalId` TEXT NOT NULL, `pocketId` TEXT NOT NULL, PRIMARY KEY(`goalId`, `pocketId`))",
            "CREATE INDEX IF NOT EXISTS `index_goal_pocket_pocketId` ON `goal_pocket` (`pocketId`)",
        ),
        // DEC-258: the day a transaction happened. What is stored happened when it was recorded.
        migration(
            45, 46,
            "ALTER TABLE `transaction` ADD COLUMN `occurredOn` TEXT",
            "ALTER TABLE `transaction` ADD COLUMN `happenedAt` INTEGER NOT NULL DEFAULT 0",
            "UPDATE `transaction` SET `happenedAt` = `recordedAt`",
            "CREATE INDEX IF NOT EXISTS `index_transaction_happenedAt` ON `transaction` (`happenedAt`)",
        ),
        // DEC-260: a debt may have no due date, a monthly interest and an amount that was forgiven.
        migration(
            46, 47,
            "CREATE TABLE IF NOT EXISTS `debt_new` (`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `counterpartyId` TEXT NOT NULL, `accountId` TEXT NOT NULL, `currency` TEXT NOT NULL, `principalMinor` INTEGER NOT NULL, `outstandingMinor` INTEGER NOT NULL, `dueDate` TEXT, `status` TEXT NOT NULL, `originTransactionId` TEXT, `createdAt` INTEGER NOT NULL, `version` INTEGER NOT NULL, `source` TEXT NOT NULL, `interestRate` TEXT, `rateType` TEXT, `termMonths` INTEGER, `sharedMinor` INTEGER, `sharedTransactionId` TEXT, `sharedAt` INTEGER, `sharedCategoryId` TEXT, `monthlyRate` TEXT, `forgivenMinor` INTEGER NOT NULL, PRIMARY KEY(`id`))",
            "INSERT INTO `debt_new` (`id`, `kind`, `counterpartyId`, `accountId`, `currency`, `principalMinor`, `outstandingMinor`, `dueDate`, `status`, `originTransactionId`, `createdAt`, `version`, `source`, `interestRate`, `rateType`, `termMonths`, `sharedMinor`, `sharedTransactionId`, `sharedAt`, `sharedCategoryId`, `forgivenMinor`) SELECT `id`, `kind`, `counterpartyId`, `accountId`, `currency`, `principalMinor`, `outstandingMinor`, `dueDate`, `status`, `originTransactionId`, `createdAt`, `version`, `source`, `interestRate`, `rateType`, `termMonths`, `sharedMinor`, `sharedTransactionId`, `sharedAt`, `sharedCategoryId`, 0 FROM `debt`",
            "DROP TABLE `debt`",
            "ALTER TABLE `debt_new` RENAME TO `debt`",
        ),
        // DEC-262: a planned transfer has a destination.
        migration(47, 48, "ALTER TABLE `planned_payment` ADD COLUMN `destinationAccountId` TEXT"),
        // DEC-263, DEC-264: what came back of an expense, and installments without interest.
        migration(
            48, 49,
            "ALTER TABLE `transaction` ADD COLUMN `refundedMinor` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `transaction` ADD COLUMN `interestFree` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `shared_transaction` ADD COLUMN `refundedMinor` INTEGER NOT NULL DEFAULT 0",
        ),
        // DEC-267: how many of each item of a shopping list, and which ones were recorded as an expense.
        migration(
            49, 50,
            "ALTER TABLE `shopping_item` ADD COLUMN `quantity` INTEGER NOT NULL DEFAULT 1",
            "ALTER TABLE `shopping_item` ADD COLUMN `recorded` INTEGER NOT NULL DEFAULT 0",
        ),
        // DEC-268: the cut-off and payment days of a credit card.
        migration(50, 51, "ALTER TABLE `account` ADD COLUMN `cutoffDay` INTEGER", "ALTER TABLE `account` ADD COLUMN `paymentDay` INTEGER"),
        // DEC-270: debts owed before they were recorded.
        migration(51, 52, "ALTER TABLE `debt` ADD COLUMN `existed` INTEGER NOT NULL DEFAULT 0"),
        // DEC-271: card movements in one installment with interest.
        migration(52, 53, "ALTER TABLE `transaction` ADD COLUMN `interestInOne` INTEGER NOT NULL DEFAULT 0"),
        // DEC-272: the insurance of a bank loan.
        // What the previous release did not know (cards, pockets, refunds) was skipped when it was downloaded, so
        // everything is downloaded again once nothing is waiting to be uploaded.
        migration(
            53, 54, "ALTER TABLE `occurrence` ADD COLUMN `insuranceMinor` INTEGER NOT NULL DEFAULT 0",
            "UPDATE `sync_state` SET `resyncNeeded` = 1",
        ),
        // DEC-278: the part of each new income that goes to a pocket.
        migration(
            54, 55, "ALTER TABLE `pocket` ADD COLUMN `incomePercent` TEXT", "ALTER TABLE `pocket_move` ADD COLUMN `transactionId` TEXT",
            "ALTER TABLE `pocket_move` ADD COLUMN `incomePercent` TEXT",
            // DEC-280: the debit card that pays.
            "ALTER TABLE `transaction` ADD COLUMN `debitCardId` TEXT", "ALTER TABLE `planned_payment` ADD COLUMN `debitCardId` TEXT",
            // The changes of date that were kept twice: the one made here and the one the server answered.
            "DELETE FROM `debt_due_date_change` WHERE version = 0 AND EXISTS (SELECT 1 FROM `debt_due_date_change` s WHERE s.debtId = `debt_due_date_change`.debtId AND s.newDueDate = `debt_due_date_change`.newDueDate AND s.version > 0)",
            // What was given up could leave rows behind and balances of its own: everything is downloaded again.
            "UPDATE `sync_state` SET `resyncNeeded` = 1",
        ),
        // DEC-211: when a budget was created.
        migration(55, 56, "ALTER TABLE `budget` ADD COLUMN `createdAt` INTEGER"),
        // DEC-295: how a credit card charges, and how each plan does.
        migration(
            56, 57,
            "ALTER TABLE `account` ADD COLUMN `installmentMethod` TEXT",
            "ALTER TABLE `account` ADD COLUMN `firstInterestFree` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `account` ADD COLUMN `advanceInstallments` INTEGER",
            "ALTER TABLE `account` ADD COLUMN `abroadInstallments` INTEGER",
            "ALTER TABLE `account` ADD COLUMN `purchaseInstallments` INTEGER",
            "ALTER TABLE `account` ADD COLUMN `interestInOne` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `planned_payment` ADD COLUMN `planFirstInterestFree` INTEGER NOT NULL DEFAULT 0",
        ),
        // DEC-304: what the user said that the statement of a credit card asks for.
        migration(
            57, 58,
            "ALTER TABLE `account` ADD COLUMN `statementOn` TEXT",
            "ALTER TABLE `account` ADD COLUMN `statementMoreMinor` INTEGER",
            "ALTER TABLE `account` ADD COLUMN `statementLateMinor` INTEGER",
            "ALTER TABLE `account` ADD COLUMN `statementOnly` TEXT",
            // DEC-305: what a card asks for on each date; what the server has arrives with the next synchronization, which downloads everything.
            "ALTER TABLE `account` ADD COLUMN `cycleSince` TEXT",
            "ALTER TABLE `planned_payment` ADD COLUMN `planStartOn` TEXT",
            "ALTER TABLE `planned_payment` ADD COLUMN `planPrincipalMinor` INTEGER",
        ),
        // DEC-311, ADR-0044: the time of the reminders of a planned payment, and what this phone raises by itself.
        migration(
            58, 59,
            "ALTER TABLE `planned_payment` ADD COLUMN `remindAt` TEXT",
            "ALTER TABLE `planned_payment` ADD COLUMN `remindSetAt` INTEGER",
            "ALTER TABLE `transaction` ADD COLUMN `warrantySetAt` INTEGER",
            "CREATE TABLE IF NOT EXISTS `raised_notification` (`id` TEXT NOT NULL, `raisedAt` INTEGER NOT NULL, `shown` INTEGER NOT NULL, `cleared` INTEGER NOT NULL, `againAt` INTEGER, `occurrenceId` TEXT, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `fired_alert` (`key` TEXT NOT NULL, PRIMARY KEY(`key`))",
            "CREATE TABLE IF NOT EXISTS `notice_state` (`id` INTEGER NOT NULL, `remindedUntil` INTEGER, `alertedUntil` INTEGER, PRIMARY KEY(`id`))",
        ),
        // DEC-322: how much of the first download has come. A phone in use has its data already.
        migration(
            59, 60,
            "ALTER TABLE `sync_state` ADD COLUMN `total` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `sync_state` ADD COLUMN `received` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `sync_state` ADD COLUMN `complete` INTEGER NOT NULL DEFAULT 0",
            "UPDATE `sync_state` SET `complete` = 1",
        ),
    )

    /** A migration made of SQL statements, the same on the app's database and on the test driver. */
    private fun migration(from: Int, to: Int, vararg statements: String) = object : Migration(from, to) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) = statements.forEach(db::execSQL)

        override fun migrate(connection: androidx.sqlite.SQLiteConnection) = statements.forEach { connection.execSQL(it) }
    }

    /** Debug builds only: a database from before the beta starts again empty (its data is on the server). */
    val BEFORE_BETA: IntArray = (1 until BETA).toList().toIntArray()
}
