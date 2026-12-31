package com.yourfinanceapp.app.core

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.platform.app.InstrumentationRegistry
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.Migrations
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** From the beta on, every version of the local database migrates and keeps the user's data (ADR-0011). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationsTest {
    private val schemas = File("schemas/${AppDatabase::class.java.name}")
    private val file = File.createTempFile("migration", ".db").apply { delete() }

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(), file, AndroidSQLiteDriver(), AppDatabase::class,
    )

    @Test
    fun `ADR-0011 every version since the beta has its migration and its exported schema`() {
        val steps = Migrations.ALL.map { it.startVersion to it.endVersion }
        assertEquals((Migrations.BETA until AppDatabase.VERSION).map { it to it + 1 }, steps)
        for (version in Migrations.BETA..AppDatabase.VERSION) assertTrue(File(schemas, "$version.json").exists(), "schema $version is exported")
        // Debug builds start again only from before the beta.
        assertEquals((1 until Migrations.BETA).toList(), Migrations.BEFORE_BETA.toList())
    }

    @Test
    fun `ADR-0011 the beta's database migrates to the current version with its rows`() {
        helper.createDatabase(Migrations.BETA).also { beta ->
            beta.execSQL("insert into outbox (commandId, type, entityId, payload, recordedAt, recordedZone, state, attempts) values ('c-1', 'CreateTag', 't-1', '{}', 0, 'UTC', 'PENDING', 0)")
            beta.close()
        }
        val current = helper.runMigrationsAndValidate(AppDatabase.VERSION, Migrations.ALL.toList())
        current.prepare("select count(*) from outbox").use { it.step(); assertEquals(1, it.getLong(0)) }
        current.close()
    }

    @Test
    fun `DEC-160 22 to 23 keeps the preferences and adds white text off and sounds on`() {
        helper.createDatabase(22).also { v22 ->
            v22.execSQL("insert into preferences (id, language, theme, appearanceMode, hideAmounts, numberFormat, monthStartDay, emailOptOut, version) values (0, 'es', 'feminine', 'dark', 1, 'dot_comma', 25, 0, 7)")
            v22.close()
        }
        val v23 = helper.runMigrationsAndValidate(23, Migrations.ALL.toList())
        v23.prepare("select theme, monthStartDay, whiteText, soundsEnabled from preferences").use {
            it.step()
            assertEquals(listOf("feminine", "25", "0", "1"), (0..3).map { i -> it.getText(i) })
        }
        v23.close()
    }

    @Test
    fun `DEC-161 23 to 24 starts the dark icon colors on orchid and lavender`() {
        helper.createDatabase(23).also { v23 ->
            v23.execSQL("insert into preferences (id, language, theme, appearanceMode, hideAmounts, numberFormat, monthStartDay, emailOptOut, version, whiteText, soundsEnabled) values (0, 'es', 'feminine', 'dark', 0, 'dot_comma', 1, 0, 3, 1, 1)")
            v23.close()
        }
        val v24 = helper.runMigrationsAndValidate(24, Migrations.ALL.toList())
        v24.prepare("select whiteText, darkIconColors from preferences").use {
            it.step()
            assertEquals(listOf("1", "orchid_lavender"), (0..1).map { i -> it.getText(i) })
        }
        v24.close()
    }

    @Test
    fun `DEC-164 DEC-165 24 to 25 adds the limits of each card and keeps linked debt events, not decided yet`() {
        helper.createDatabase(24).also { v24 ->
            v24.execSQL("insert into debt_link_event (id, linkId, kind, authorId, amountMinor, dueDate, state, createdAt, version) values ('e1', 'l1', 'adjustment', 'me', 500, null, 'accepted', 10, 1)")
            v24.close()
        }
        val v25 = helper.runMigrationsAndValidate(25, Migrations.ALL.toList())
        v25.prepare("select state, decidedAt from debt_link_event").use {
            it.step()
            assertEquals("accepted", it.getText(0))
            assertEquals(true, it.isNull(1))
        }
        v25.execSQL("insert into credit_limit_change (id, accountId, limitMinor, effectiveAt, version) values ('c1', 'a1', 100, 5, 0)")
        v25.close()
    }

    @Test
    fun `DEC-172 DEC-173 25 to 27 marks people, person debts and cards without a cash advance rate`() {
        helper.createDatabase(25).also { v25 ->
            v25.execSQL("insert into counterparty (id, firstName, lastName, linkedUsername, version, firstNameKey, lastNameKey) values ('c1', 'Luis', 'Mora', null, 0, 'luis', 'mora')")
            v25.close()
        }
        val v27 = helper.runMigrationsAndValidate(27, Migrations.ALL.toList())
        v27.prepare("select kind from counterparty").use { it.step(); assertEquals("person", it.getText(0)) }
        v27.close()
    }

    @Test
    fun `DEC-190 28 to 29 adds the operating costs of an income`() {
        helper.createDatabase(28).close()
        val v29 = helper.runMigrationsAndValidate(29, Migrations.ALL.toList())
        v29.execSQL("insert into transaction_operating_cost (transactionId, position, concept, amountMinor) values ('t1', 1, 'Fuel', 15000)")
        v29.prepare("select concept, amountMinor from transaction_operating_cost").use { it.step(); assertEquals("Fuel", it.getText(0)); assertEquals(15000L, it.getLong(1)) }
        v29.close()
    }

    @Test
    fun `DEC-177 29 to 30 adds disabled accounts, enabled by default`() {
        helper.createDatabase(29).close()
        val v30 = helper.runMigrationsAndValidate(30, Migrations.ALL.toList())
        v30.prepare("select dflt_value from pragma_table_info('account') where name = 'disabled'").use { it.step(); assertEquals("0", it.getText(0)) }
        v30.close()
    }

    @Test
    fun `DEC-200 30 to 31 keeps the rates and adds when they were fetched`() {
        helper.createDatabase(30).also { v30 ->
            v30.execSQL("insert into exchange_rate (rateDate, currency, unitsPerUsd, source) values ('2026-12-12', 'EUR', '0.9', 'frankfurter')")
            v30.close()
        }
        val v31 = helper.runMigrationsAndValidate(31, Migrations.ALL.toList())
        v31.prepare("select unitsPerUsd, fetchedAt is null from exchange_rate").use { it.step(); assertEquals("0.9", it.getText(0)); assertEquals(1L, it.getLong(1)) }
        v31.close()
    }

    @Test
    fun `DEC-203 31 to 32 keeps the lists and adds their icon, none by default`() {
        helper.createDatabase(31).also { v31 ->
            v31.execSQL("insert into shopping_list (id, ownerId, name, nameKey, description, currency, version) values ('l1', 'me', 'Party', 'party', null, 'COP', 1)")
            v31.close()
        }
        val v32 = helper.runMigrationsAndValidate(32, Migrations.ALL.toList())
        v32.prepare("select name, icon is null from shopping_list").use { it.step(); assertEquals("Party", it.getText(0)); assertEquals(1L, it.getLong(1)) }
        v32.close()
    }

    @Test
    fun `DEC-204 32 to 33 keeps the preferences and adds the warranty reminders, none by default`() {
        helper.createDatabase(32).also { v32 ->
            v32.execSQL("insert into notification_preference (type, enabled, reminderTime, position) values ('warranties', 1, '09:00', 10)")
            v32.close()
        }
        val v33 = helper.runMigrationsAndValidate(33, Migrations.ALL.toList())
        v33.prepare("select reminderTime, reminderDays is null from notification_preference").use { it.step(); assertEquals("09:00", it.getText(0)); assertEquals(1L, it.getLong(1)) }
        v33.close()
    }

    @Test
    fun `DEC-206 33 to 34 adds the list of reminders, none kept by default`() {
        helper.createDatabase(33).close()
        val v34 = helper.runMigrationsAndValidate(34, Migrations.ALL.toList())
        v34.prepare("select count(*) from pragma_table_info('planned_payment') where name = 'reminders'").use { it.step(); assertEquals(1L, it.getLong(0)) }
        v34.close()
    }

    @Test
    fun `DEC-209 34 to 35 keeps the splits and lets one have no group`() {
        helper.createDatabase(34).apply {
            execSQL("INSERT INTO split (id, userId, groupId, transactionId, mode, version) VALUES ('sp-1', 'me', 'g-1', 't-1', 'equal', 3)")
            close()
        }
        val v35 = helper.runMigrationsAndValidate(35, Migrations.ALL.toList())
        v35.execSQL("INSERT INTO split (id, userId, groupId, transactionId, mode, version) VALUES ('sp-2', 'me', NULL, 't-2', 'equal', 0)")
        v35.prepare("select groupId from split where id = 'sp-1'").use { it.step(); assertEquals("g-1", it.getText(0)) }
        v35.close()
    }

    @Test
    fun `DEC-210 35 to 36 adds the savings challenges`() {
        helper.createDatabase(35).close()
        val v36 = helper.runMigrationsAndValidate(36, Migrations.ALL.toList())
        v36.execSQL("INSERT INTO challenge (id, ownerId, name, endsOn, closedAt, version) VALUES ('c-1', 'me', 'Trip', '2027-01-10', NULL, 0)")
        v36.execSQL("INSERT INTO challenge_entry (id, challengeId, userId, goalId, percent, place, version) VALUES ('e-1', 'c-1', 'me', 'g-1', 40, NULL, 0)")
        v36.prepare("select percent from challenge_entry where challengeId = 'c-1'").use { it.step(); assertEquals(40L, it.getLong(0)) }
        v36.close()
    }

    @Test
    fun `DEC-217 36 to 37 keeps the activity of shared things and drops the chats`() {
        helper.createDatabase(36).apply {
            execSQL("INSERT INTO conversation (id, kind, thingKind, thingId, version) VALUES ('c-house', 'membership', 'account', 'a-1', 2), ('c-luis', 'direct', NULL, NULL, 3)")
            execSQL(
                "INSERT INTO chat_message (id, conversationId, authorId, authorName, kind, body, event, amountMinor, currency, receivedAt, version, position, edited, deleted) VALUES " +
                    "('m-1', 'c-house', 'u-1', 'Luis G', 'event', NULL, 'spent', 1200, 'COP', 10, 4, 1, 0, 0), ('m-2', 'c-luis', 'u-1', 'Luis G', 'text', 'Hi', NULL, NULL, NULL, 11, 5, 2, 0, 0)",
            )
            close()
        }
        val v37 = helper.runMigrationsAndValidate(37, Migrations.ALL.toList())
        v37.prepare("select id, event, amountMinor from activity").use {
            it.step(); assertEquals(listOf("m-1", "spent", "1200"), (0..2).map { i -> it.getText(i) }); assertEquals(false, it.step())
        }
        v37.prepare("select id from conversation").use { it.step(); assertEquals("c-house", it.getText(0)); assertEquals(false, it.step()) }
        v37.prepare("select count(*) from sqlite_master where name in ('chat_message', 'conversation_member', 'chat_pending', 'chat_unread')").use { it.step(); assertEquals(0L, it.getLong(0)) }
        v37.close()
    }

    @Test
    fun `DEC-227 37 to 38 keeps the transactions, with nothing typed in another currency`() {
        helper.createDatabase(37).apply {
            execSQL(
                "INSERT INTO `transaction` (id, type, amountMinor, currency, installments, origin, recordedAt, recordedZone, deleted, version, syncState, recordSeq, authorKnown, rejectedRepayment) VALUES " +
                    "('t-1', 'expense', 4000000, 'COP', 1, 'manual', 10, 'America/Bogota', 0, 3, 'SYNCED', 1, 1, 0)",
            )
            close()
        }
        val v38 = helper.runMigrationsAndValidate(38, Migrations.ALL.toList())
        v38.prepare("select amountMinor, currency, originalAmountMinor is null, originalCurrency is null from `transaction`").use {
            it.step(); assertEquals(listOf("4000000", "COP", "1", "1"), (0..3).map { i -> it.getText(i) }); assertEquals(false, it.step())
        }
        v38.close()
    }

    @Test
    fun `DEC-237 40 to 41 keeps the preferences, with the suggested limit of small expenses`() {
        helper.createDatabase(40).apply {
            execSQL("insert into preferences (id, language, theme, appearanceMode, hideAmounts, numberFormat, monthStartDay, emailOptOut, version, whiteText, soundsEnabled, darkIconColors) values (0, 'es', 'feminine', 'dark', 1, 'dot_comma', 25, 0, 7, 0, 1, 'orchid_lavender')")
            close()
        }
        val v41 = helper.runMigrationsAndValidate(41, Migrations.ALL.toList())
        v41.prepare("select language, monthStartDay, smallExpenseMinor is null, smallExpenseCurrency is null from preferences").use {
            it.step(); assertEquals(listOf("es", "25", "1", "1"), (0..3).map { i -> it.getText(i) }); assertEquals(false, it.step())
        }
        v41.close()
    }

    @Test
    fun `DEC-232 38 to 39 keeps every category with the one type it had`() {
        helper.createDatabase(38).apply {
            execSQL("INSERT INTO `category` (id, parentId, type, name, defaultKey, nature, icon, visible, version, nameKey) VALUES ('c-1', NULL, 'income', 'Tutoring', NULL, 'none', 'cat_other_other', 1, 4, 'tutoring')")
            close()
        }
        val v39 = helper.runMigrationsAndValidate(39, Migrations.ALL.toList())
        v39.prepare("select type, bothTypes, name from `category`").use { it.step(); assertEquals(listOf("income", "0", "Tutoring"), (0..2).map { i -> it.getText(i) }); assertEquals(false, it.step()) }
        v39.close()
    }

    @Test
    fun `DEC-241 41 to 42 keeps the installment plans and downloads their rate again`() {
        helper.createDatabase(41).apply {
            execSQL("INSERT INTO `planned_payment` (id, type, name, accountId, amountMinor, currency, paymentMethod, frequency, paymentDate, installmentPlanId, nameAuto, reminder, version) VALUES ('pp-1', '', 'Visa', '', 42400000, '', '', '', '', 'plan-1', 0, '', 0)")
            execSQL("INSERT INTO `sync_state` (id, `cursor`, offsetSamples, resyncNeeded, generation) VALUES (0, 70, '', 0, 0)")
            close()
        }
        val v42 = helper.runMigrationsAndValidate(42, Migrations.ALL.toList())
        v42.prepare("select name, amountMinor, planRate is null, planMethod is null from planned_payment").use {
            it.step(); assertEquals(listOf("Visa", "42400000", "1", "1"), (0..3).map { i -> it.getText(i) }); assertEquals(false, it.step())
        }
        v42.prepare("select `cursor`, resyncNeeded from sync_state").use { it.step(); assertEquals("70" to "1", it.getText(0) to it.getText(1)) }
        v42.prepare("select count(*) from pragma_table_info('transaction') where name = 'prepaidPlan'").use { it.step(); assertEquals("1", it.getText(0)) }
        v42.close()
    }

    @Test
    fun `DEC-247 DEC-248 42 to 43 makes a card of each debit card and credit card, and keeps the accounts without the name`() {
        helper.createDatabase(42).apply {
            for ((id, type, card, owner) in listOf(listOf("a-1", "savings", "'Visa debit'", "null"), listOf("a-2", "credit_card", "null", "null"), listOf("a-3", "checking", "'Of another'", "'luis'"), listOf("a-4", "cash", "null", "null"))) {
                execSQL("INSERT INTO `account` (id, name, nameKey, description, type, currency, color, initialBalanceMinor, balanceMinor, excludedFromStatistics, minAlertEnabled, maxAlertEnabled, debitCard, disabled, lastSequence, version, syncState, ownerId) " +
                    "VALUES ('$id', 'N $id', '$id', '', '$type', 'COP', '#000000', 0, 1500, 0, 0, 0, $card, 0, 4, 9, 'SYNCED', $owner)")
            }
            close()
        }
        val v43 = helper.runMigrationsAndValidate(43, Migrations.ALL.toList())
        v43.prepare("select id, kind, coalesce(name, '-'), coalesce(accountId, '-') from card order by id").use {
            it.step(); assertEquals(listOf("a-1", "debit", "Visa debit", "a-1"), (0..3).map { i -> it.getText(i) })
            it.step(); assertEquals(listOf("a-2", "credit", "-", "-"), (0..3).map { i -> it.getText(i) })
            assertEquals(false, it.step())
        }
        v43.prepare("select count(*), sum(balanceMinor), min(lastSequence), min(version), count(ownerId) from account").use { it.step(); assertEquals(listOf("4", "6000", "4", "9", "1"), (0..4).map { i -> it.getText(i) }) }
        v43.close()
    }

    @Test
    fun `DEC-250 43 to 44 keeps the debts and downloads again what part of an expense they are`() {
        helper.createDatabase(43).apply {
            execSQL("INSERT INTO `debt` (id, kind, counterpartyId, accountId, currency, principalMinor, outstandingMinor, dueDate, status, createdAt, version, source) VALUES ('d-1', 'lent', 'cp', 'a', 'COP', 500, 200, '2026-04-30', 'active', 1, 7, 'person')")
            execSQL("INSERT INTO `debt_link` (id, lenderId, borrowerId, lenderDebtId, currency, amountMinor, dueDate, state, version) VALUES ('l-1', 'me', 'luis', 'd-1', 'COP', 500, '2026-04-30', 'accepted', 7)")
            execSQL("INSERT INTO `sync_state` (id, `cursor`, offsetSamples, resyncNeeded, generation) VALUES (0, 70, '', 0, 0)")
            close()
        }
        val v44 = helper.runMigrationsAndValidate(44, Migrations.ALL.toList())
        v44.prepare("select outstandingMinor, sharedMinor is null, sharedTransactionId is null, sharedAt is null, sharedCategoryId is null from debt").use {
            it.step(); assertEquals(listOf("200", "1", "1", "1", "1"), (0..4).map { i -> it.getText(i) })
        }
        v44.prepare("select resyncNeeded from sync_state").use { it.step(); assertEquals("1", it.getText(0)) }
        v44.close()
    }

    @Test
    fun `DEC-253 44 to 45 adds the pockets, empty, and keeps the goals`() {
        helper.createDatabase(44).apply {
            execSQL("INSERT INTO `goal` (id, name, targetMinor, currency, manualSavedMinor, desiredDate, color, icon, version) VALUES ('g-1', 'Trip', 100, 'COP', 5, '2027-01-01', '#000000', 'goal_trip', 3)")
            execSQL("INSERT INTO `sync_state` (id, `cursor`, offsetSamples, resyncNeeded, generation) VALUES (0, 70, '', 0, 0)")
            close()
        }
        val v45 = helper.runMigrationsAndValidate(45, Migrations.ALL.toList())
        v45.prepare("select (select count(*) from pocket), (select count(*) from pocket_move), (select count(*) from goal_pocket), (select name from goal), (select resyncNeeded from sync_state)").use {
            it.step(); assertEquals(listOf("0", "0", "0", "Trip", "0"), (0..4).map { i -> it.getText(i) })
        }
        v45.close()
    }

    @Test
    fun `DEC-258 45 to 46 what was recorded happened when it was recorded`() {
        helper.createDatabase(45).apply {
            execSQL("INSERT INTO `transaction` (id, type, amountMinor, currency, installments, origin, recordedAt, recordedZone, deleted, version, syncState, recordSeq, authorKnown, rejectedRepayment) VALUES ('t-1', 'expense', 100, 'COP', 1, 'manual', 1234, 'UTC', 0, 0, 'synced', 0, 0, 0)")
            close()
        }
        val v46 = helper.runMigrationsAndValidate(46, Migrations.ALL.toList())
        v46.prepare("select happenedAt, occurredOn is null, recordedAt from `transaction`").use { it.step(); assertEquals(listOf("1234", "1", "1234"), (0..2).map { i -> it.getText(i) }) }
        v46.close()
    }

    @Test
    fun `DEC-260 46 to 47 debts keep their due date and nothing was forgiven`() {
        helper.createDatabase(46).apply {
            execSQL("INSERT INTO `debt` (id, kind, counterpartyId, accountId, currency, principalMinor, outstandingMinor, dueDate, status, createdAt, version, source) VALUES ('d-1', 'lent', 'p-1', 'a-1', 'COP', 100, 40, '2026-12-30', 'active', 1234, 3, 'person')")
            close()
        }
        val v47 = helper.runMigrationsAndValidate(47, Migrations.ALL.toList())
        v47.prepare("select dueDate, monthlyRate is null, forgivenMinor, outstandingMinor, version from `debt`").use { it.step(); assertEquals(listOf("2026-12-30", "1", "0", "40", "3"), (0..4).map { i -> it.getText(i) }) }
        v47.close()
    }

    @Test
    fun `DEC-262 47 to 48 planned payments have no destination until one is a transfer`() {
        helper.createDatabase(47).apply {
            execSQL("INSERT INTO `planned_payment` (id, type, name, categoryId, accountId, amountMinor, currency, paymentMethod, frequency, paymentDate, nameAuto, reminder, version) VALUES ('p-1', 'expense', 'Rent', 'c-1', 'a-1', 100, 'COP', 'cash', 'one_time', '2026-12-30', 0, 'none', 3)")
            close()
        }
        val v48 = helper.runMigrationsAndValidate(48, Migrations.ALL.toList())
        v48.prepare("select destinationAccountId is null, name, version from `planned_payment`").use { it.step(); assertEquals(listOf("1", "Rent", "3"), (0..2).map { i -> it.getText(i) }) }
        v48.close()
    }

    @Test
    fun `DEC-263 48 to 49 nothing came back yet and every installment keeps its interest`() {
        helper.createDatabase(48).apply {
            execSQL("INSERT INTO `transaction` (id, type, amountMinor, currency, accountId, categoryId, installments, origin, recordedAt, recordedZone, deleted, version, syncState, recordSeq, authorKnown, rejectedRepayment, happenedAt) VALUES ('t-1', 'expense', 100, 'COP', 'a-1', 'c-1', 3, 'manual', 5, 'UTC', 0, 7, 'SYNCED', 1, 1, 0, 5)")
            close()
        }
        val v49 = helper.runMigrationsAndValidate(49, Migrations.ALL.toList())
        v49.prepare("select refundedMinor, interestFree, amountMinor, version from `transaction`").use { it.step(); assertEquals(listOf(0L, 0L, 100L, 7L), (0..3).map { i -> it.getLong(i) }) }
        v49.close()
    }

    @Test
    fun `DEC-267 49 to 50 there is one of each item and nothing was recorded yet`() {
        helper.createDatabase(49).apply {
            execSQL("INSERT INTO `shopping_item` (id, listId, name, priceMinor, bought, createdBy, createdAt, version) VALUES ('i-1', 'l-1', 'Milk', 100, 1, 'me', 5, 3)")
            close()
        }
        val v50 = helper.runMigrationsAndValidate(50, Migrations.ALL.toList())
        v50.prepare("select quantity, recorded, priceMinor, bought, version from `shopping_item`").use { it.step(); assertEquals(listOf(1L, 0L, 100L, 1L, 3L), (0..4).map { i -> it.getLong(i) }) }
        v50.close()
    }

    @Test
    fun `DEC-268 50 to 51 no card has its days until the user gives them`() {
        helper.createDatabase(50).apply {
            execSQL("INSERT INTO `account` (id, name, nameKey, description, type, currency, color, initialBalanceMinor, balanceMinor, excludedFromStatistics, minAlertEnabled, maxAlertEnabled, disabled, lastSequence, version, syncState) VALUES ('a-1', 'Visa', 'visa', '', 'credit_card', 'COP', '#2E7D32', 0, -500, 0, 0, 0, 0, 2, 7, 'SYNCED')")
            close()
        }
        val v51 = helper.runMigrationsAndValidate(51, Migrations.ALL.toList())
        v51.prepare("select cutoffDay is null and paymentDay is null, balanceMinor, version from `account`").use { it.step(); assertEquals(listOf(1L, -500L, 7L), (0..2).map { i -> it.getLong(i) }) }
        v51.close()
    }

    @Test
    fun `DEC-270 51 to 52 the debts there were have their movement`() {
        helper.createDatabase(51).apply {
            execSQL("INSERT INTO `debt` (id, kind, counterpartyId, accountId, currency, principalMinor, outstandingMinor, status, originTransactionId, createdAt, version, source, forgivenMinor) VALUES ('d-1', 'lent', 'cp', 'a-1', 'COP', 100, 60, 'active', 't-1', 5, 3, 'person', 0)")
            close()
        }
        val v52 = helper.runMigrationsAndValidate(52, Migrations.ALL.toList())
        v52.prepare("select existed, outstandingMinor, version from `debt`").use { it.step(); assertEquals(listOf(0L, 60L, 3L), (0..2).map { i -> it.getLong(i) }) }
        v52.close()
    }

    @Test
    fun `DEC-271 52 to 53 what was paid in one installment goes on without interest`() {
        helper.createDatabase(52).apply {
            execSQL("INSERT INTO `transaction` (id, type, amountMinor, currency, sourceAccountId, destinationAccountId, paymentMethod, installments, origin, recordedAt, recordedZone, deleted, version, syncState, rejectedRepayment, authorKnown, refundedMinor, interestFree, happenedAt, recordSeq) VALUES ('t-1', 'transfer', 100, 'COP', 'v', 'a', 'bank_transfer', 1, 'manual', 5, 'UTC', 0, 7, 'SYNCED', 0, 1, 0, 0, 5, 1)")
            close()
        }
        val v53 = helper.runMigrationsAndValidate(53, Migrations.ALL.toList())
        v53.prepare("select interestInOne, amountMinor, version from `transaction`").use { it.step(); assertEquals(listOf(0L, 100L, 7L), (0..2).map { i -> it.getLong(i) }) }
        v53.close()
    }

    @Test
    fun `DEC-272 53 to 54 the installments there were have no insurance`() {
        helper.createDatabase(53).apply {
            execSQL("INSERT INTO `occurrence` (id, plannedPaymentId, dueDate, state, principalMinor, interestMinor, version) VALUES ('o-1', 'p-1', '2026-04-10', 'pending', 100, 2, 7)")
            close()
        }
        val v54 = helper.runMigrationsAndValidate(54, Migrations.ALL.toList())
        v54.prepare("select insuranceMinor, principalMinor, interestMinor, version from `occurrence`").use { it.step(); assertEquals(listOf(0L, 100L, 2L, 7L), (0..3).map { i -> it.getLong(i) }) }
        v54.close()
    }

    @Test
    fun `DEC-278 DEC-285 54 to 55 the pockets there were take no part of the incomes, and everything is downloaded again`() {
        helper.createDatabase(54).apply {
            execSQL("INSERT INTO `pocket` (id, accountId, name, color, icon, amountMinor, version) VALUES ('p-1', 'a-1', 'Trip', '#2E7D32', 'goal_trip', 100, 7)")
            execSQL("INSERT INTO `pocket_move` (id, pocketId, deltaMinor, amountAfterMinor, recordedAt, version) VALUES ('m-1', 'p-1', 100, 100, 5, 7)")
            execSQL("INSERT INTO `sync_state` (id, `cursor`, offsetSamples, resyncNeeded, generation) VALUES (0, 70, '', 0, 3)")
            // The change of a due date kept twice, and one that still waits for the server.
            for ((id, date, version) in listOf(Triple("c-1", "2026-05-01", 0), Triple("c-2", "2026-05-01", 9), Triple("c-3", "2026-06-01", 0))) {
                execSQL("INSERT INTO `debt_due_date_change` (id, debtId, previousDueDate, newDueDate, version) VALUES ('$id', 'd-1', '2026-04-01', '$date', $version)")
            }
            close()
        }
        val v55 = helper.runMigrationsAndValidate(55, Migrations.ALL.toList())
        v55.prepare("select incomePercent is null, amountMinor, (select transactionId is null and incomePercent is null from pocket_move) from pocket").use { it.step(); assertEquals(listOf(1L, 100L, 1L), (0..2).map { i -> it.getLong(i) }) }
        v55.prepare("select group_concat(id) from (select id from debt_due_date_change order by id)").use { it.step(); assertEquals("c-2,c-3", it.getText(0)) }
        // DEC-285: what a refused change left behind goes with the next full download.
        v55.prepare("select resyncNeeded from sync_state").use { it.step(); assertEquals(1L, it.getLong(0)) }
        v55.close()
    }

    @Test
    fun `DEC-211 55 to 56 when a budget was created stays unknown until it is downloaded again`() {
        helper.createDatabase(55).apply {
            execSQL("INSERT INTO `budget` (id, name, period, amountMinor, currency, tendencyAlert, exceededAlert, version) VALUES ('b-1', 'Food', 'monthly', 100, 'COP', 0, 0, 7)")
            close()
        }
        val v56 = helper.runMigrationsAndValidate(56, Migrations.ALL.toList())
        v56.prepare("select createdAt is null, amountMinor from budget").use { it.step(); assertEquals(1L to 100L, it.getLong(0) to it.getLong(1)) }
        v56.close()
    }

    @Test
    fun `DEC-295 56 to 57 no card says how it charges yet, and every plan keeps its interest from the first payment`() {
        helper.createDatabase(56).apply {
            execSQL("INSERT INTO `account` (id, name, nameKey, description, type, currency, color, initialBalanceMinor, balanceMinor, excludedFromStatistics, minAlertEnabled, maxAlertEnabled, lastSequence, version, syncState, disabled) VALUES ('a-1', 'Visa', 'visa', '', 'credit_card', 'COP', '#000000', 0, -100, 0, 0, 0, 1, 7, 'SYNCED', 0)")
            execSQL("INSERT INTO `planned_payment` (id, type, name, accountId, amountMinor, currency, paymentMethod, frequency, paymentDate, installmentPlanId, nameAuto, reminder, planRate, planMethod, version) VALUES ('p-1', 'expense', 'Visa', 'a-1', 100, 'COP', 'bank_transfer', 'one_time', '2026-04-10', 'i-1', 1, 'none', '0.02', 'constant_principal', 7)")
            close()
        }
        val v57 = helper.runMigrationsAndValidate(57, Migrations.ALL.toList())
        v57.prepare("select installmentMethod is null, firstInterestFree, advanceInstallments is null, abroadInstallments is null, purchaseInstallments is null, interestInOne, balanceMinor from account").use {
            it.step(); assertEquals(listOf(1L, 0L, 1L, 1L, 1L, 0L, -100L), (0..6).map { i -> it.getLong(i) })
        }
        v57.prepare("select planMethod, planFirstInterestFree from planned_payment").use { it.step(); assertEquals("constant_principal" to 0L, it.getText(0) to it.getLong(1)) }
        v57.close()
    }

    @Test
    fun `DEC-304 DEC-305 57 to 58 nothing is said of the statement of any card, nor since when it has its days`() {
        helper.createDatabase(57).apply {
            execSQL("INSERT INTO `account` (id, name, nameKey, description, type, currency, color, initialBalanceMinor, balanceMinor, excludedFromStatistics, minAlertEnabled, maxAlertEnabled, lastSequence, version, syncState, disabled, firstInterestFree, interestInOne) VALUES ('a-1', 'Visa', 'visa', '', 'credit_card', 'COP', '#000000', 0, -100, 0, 0, 0, 1, 7, 'SYNCED', 0, 1, 0)")
            execSQL("INSERT INTO `planned_payment` (id, type, name, accountId, amountMinor, currency, paymentMethod, frequency, paymentDate, installmentPlanId, nameAuto, reminder, planFirstInterestFree, version) VALUES ('p-1', 'expense', 'Visa', 'a-1', 100, 'COP', 'bank_transfer', 'one_time', '2026-04-10', 'i-1', 1, 'none', 0, 7)")
            close()
        }
        val v58 = helper.runMigrationsAndValidate(58, Migrations.ALL.toList())
        v58.prepare("select statementOn is null, statementMoreMinor is null, statementLateMinor is null, statementOnly is null, cycleSince is null, firstInterestFree, balanceMinor from account").use {
            it.step(); assertEquals(listOf(1L, 1L, 1L, 1L, 1L, 1L, -100L), (0..6).map { i -> it.getLong(i) })
        }
        v58.prepare("select planStartOn is null, planPrincipalMinor is null, amountMinor from planned_payment").use { it.step(); assertEquals(listOf(1L, 1L, 100L), (0..2).map { i -> it.getLong(i) }) }
        v58.close()
    }

    @Test
    fun `DEC-311 ADR-0044 58 to 59 every planned payment keeps the general time, and this phone has told nothing yet`() {
        helper.createDatabase(58).apply {
            execSQL("INSERT INTO `planned_payment` (id, type, name, accountId, amountMinor, currency, paymentMethod, frequency, paymentDate, nameAuto, reminder, reminders, planFirstInterestFree, version) VALUES ('p-1', 'expense', 'Rent', 'a-1', 100, 'COP', 'cash', 'one_time', '2026-04-01', 0, 'one_day', 'one_day,same_day', 0, 7)")
            execSQL("INSERT INTO `notification` (id, type, title, body, read, createdAt, version) VALUES ('n-1', 'budgets', 'T', 'B', 0, 5, 7)")
            close()
        }
        val v59 = helper.runMigrationsAndValidate(59, Migrations.ALL.toList())
        v59.prepare("select remindAt is null, remindSetAt is null, reminders from planned_payment").use { it.step(); assertEquals(Triple(1L, 1L, "one_day,same_day"), Triple(it.getLong(0), it.getLong(1), it.getText(2))) }
        v59.prepare("select (select count(*) from notification), (select count(*) from raised_notification), (select count(*) from fired_alert), (select count(*) from notice_state)").use {
            it.step(); assertEquals(listOf(1L, 0L, 0L, 0L), (0..3).map { i -> it.getLong(i) })
        }
        v59.close()
    }

    @Test
    fun `AC-AUT-017-03 59 to 60 a phone in use has its data already, and never tells of a first download`() {
        helper.createDatabase(59).apply {
            execSQL("INSERT INTO `sync_state` (id, `cursor`, offsetSamples, resyncNeeded, generation) VALUES (1, 70, '12', 0, 3)")
            close()
        }
        val v60 = helper.runMigrationsAndValidate(60, Migrations.ALL.toList())
        v60.prepare("select `cursor`, generation, total, received, complete from sync_state").use { it.step(); assertEquals(listOf(70L, 3L, 0L, 0L, 1L), (0..4).map { i -> it.getLong(i) }) }
        v60.close()
    }

    @Test
    fun `ADR-0011 the published release, version 36, updates with its rows and downloads everything again`() {
        helper.createDatabase(36).apply {
            execSQL("INSERT INTO `sync_state` (id, `cursor`, offsetSamples, resyncNeeded, generation) VALUES (0, 70, '', 0, 3)")
            execSQL("INSERT INTO outbox (commandId, type, entityId, payload, recordedAt, recordedZone, state, attempts) VALUES ('c-1', 'CreateTag', 't-1', '{}', 0, 'UTC', 'PENDING', 0)")
            execSQL("INSERT INTO `occurrence` (id, plannedPaymentId, dueDate, state, principalMinor, interestMinor, version) VALUES ('o-1', 'p-1', '2026-04-10', 'pending', 100, 2, 7)")
            close()
        }
        val now = helper.runMigrationsAndValidate(AppDatabase.VERSION, Migrations.ALL.toList())
        now.prepare("select `cursor`, resyncNeeded, generation from sync_state").use { it.step(); assertEquals(listOf(70L, 1L, 3L), (0..2).map { i -> it.getLong(i) }) }
        now.prepare("select (select count(*) from outbox), (select count(*) from `occurrence`)").use { it.step(); assertEquals(1L to 1L, it.getLong(0) to it.getLong(1)) }
        now.close()
    }
}
