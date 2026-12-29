package com.yourfinanceapp.app.core.db

import com.yourfinanceapp.rules.ledger.OccurredOn
import com.yourfinanceapp.rules.text.TextKey
import java.time.Instant
import java.time.LocalDate

/*
 * Writes that keep the search keys (BR-XCT-012) and the recording order (BR-TRX-025) in step with the
 * row, whoever writes it: the use cases and the download alike.
 */

private fun key(text: String?): String? = text?.let(TextKey::of)

/** BR-TRX-030: when it happened follows the day it has. */
private fun TransactionEntity.placed(): TransactionEntity = copy(
    happenedAt = OccurredOn.instant(occurredOn?.let(LocalDate::parse), Instant.ofEpochMilli(recordedAt), recordedZone).toEpochMilli(),
)

suspend fun LedgerDao.insertTransaction(transaction: TransactionEntity) =
    insertTransactionRow(transaction.placed().copy(noteKey = key(transaction.note), recordSeq = (maxRecordSeq() ?: 0) + 1))

suspend fun LedgerDao.updateTransaction(transaction: TransactionEntity) =
    updateTransactionRow(transaction.placed().copy(noteKey = key(transaction.note), recordSeq = transaction(transaction.id)?.recordSeq ?: transaction.recordSeq))

suspend fun LedgerDao.upsertTransaction(transaction: TransactionEntity) =
    upsertTransactionRow(transaction.placed().copy(noteKey = key(transaction.note), recordSeq = transaction(transaction.id)?.recordSeq ?: ((maxRecordSeq() ?: 0) + 1)))

/** A default category keeps the key of its name in the current language, which [CategoryLabels] sets. */
suspend fun LedgerDao.upsertCategory(category: CategoryEntity) =
    upsertCategoryRow(category.copy(nameKey = key(category.name) ?: category(category.id)?.nameKey ?: category.nameKey))

suspend fun CounterpartyDao.upsert(counterparty: CounterpartyEntity) =
    upsertRow(counterparty.copy(firstNameKey = TextKey.of(counterparty.firstName), lastNameKey = TextKey.of(counterparty.lastName)))

/** DEC-195: a closed account is as if it did not exist for anything new, here as on the server. */
suspend fun LedgerDao.checkEnabled(vararg ids: String?): com.yourfinanceapp.rules.RuleResult<Unit> =
    if (ids.filterNotNull().any { account(it)?.disabled == true }) com.yourfinanceapp.rules.RuleResult.rejected("BR-ACC-026", "closed") else com.yourfinanceapp.rules.RuleResult.ok(Unit)
