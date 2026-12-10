package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.flow.first

/** Own accounts, visible categories with their paths, tags, people and the most frequent categories. */
suspend fun loadTransactionOptions(db: AppDatabase, names: DefaultCategoryNames, categoryCases: CategoryUseCases): TransactionOptions {
    val categories = db.ledger().categories().filter { it.visible }
    val byId = categories.associateBy { it.id }
    fun name(id: String?): String? = byId[id]?.let { names.nameOf(it) }
    return TransactionOptions(
        accounts = db.ledger().observeAccountsOnce().filter { it.ownerId == null }
            .map { AccountOption(it.id, it.name, AccountType.fromCode(it.type), it.currency, it.color, it.balanceMinor) },
        categories = categories.filter { it.type == "income" || it.type == "expense" }.mapNotNull { c ->
            val own = names.nameOf(c) ?: return@mapNotNull null
            val path = c.parentId?.let { parent -> name(parent)?.let { "$it › $own" } } ?: own
            CategoryOption(c.id, path, TransactionType.fromCode(c.type), c.icon, c.parentId, own)
        }.sortedBy { it.path.lowercase() },
        tags = db.ledger().tags().map { NamedOption(it.id, it.name, it.color) },
        frequent = listOf(TransactionType.INCOME, TransactionType.EXPENSE).associateWith { t ->
            runCatching { categoryCases.observeChoices(t.code).first().mostFrequent.map { it.id } }.getOrDefault(emptyList())
        },
        people = db.counterparties().all().filter { it.kind == "person" && it.saved }
            .map { NamedOption(it.id, listOf(it.firstName, it.lastName).filter(String::isNotBlank).joinToString(" ")) }.sortedBy { it.name.lowercase() },
        names = db.counterparties().all().associate { it.id to listOf(it.firstName, it.lastName).filter(String::isNotBlank).joinToString(" ") },
    )
}
