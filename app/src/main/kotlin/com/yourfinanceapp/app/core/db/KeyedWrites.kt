package com.yourfinanceapp.app.core.db

import com.yourfinanceapp.rules.text.TextKey

/*
 * Writes that keep the search keys (BR-XCT-012) and the recording order (BR-TRX-025) in step with the
 * row, whoever writes it: the use cases and the download alike.
 */

private fun key(text: String?): String? = text?.let(TextKey::of)

suspend fun LedgerDao.insertTransaction(transaction: TransactionEntity) =
    insertTransactionRow(transaction.copy(noteKey = key(transaction.note), recordSeq = (maxRecordSeq() ?: 0) + 1))

suspend fun LedgerDao.updateTransaction(transaction: TransactionEntity) =
    updateTransactionRow(transaction.copy(noteKey = key(transaction.note), recordSeq = transaction(transaction.id)?.recordSeq ?: transaction.recordSeq))

suspend fun LedgerDao.upsertTransaction(transaction: TransactionEntity) =
    upsertTransactionRow(transaction.copy(noteKey = key(transaction.note), recordSeq = transaction(transaction.id)?.recordSeq ?: ((maxRecordSeq() ?: 0) + 1)))

/** A default category keeps the key of its name in the current language, which [CategoryLabels] sets. */
suspend fun LedgerDao.upsertCategory(category: CategoryEntity) =
    upsertCategoryRow(category.copy(nameKey = key(category.name) ?: category(category.id)?.nameKey ?: category.nameKey))

suspend fun CounterpartyDao.upsert(counterparty: CounterpartyEntity) =
    upsertRow(counterparty.copy(firstNameKey = TextKey.of(counterparty.firstName), lastNameKey = TextKey.of(counterparty.lastName)))
