package com.yourfinanceapp.app.ui.transactions

import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.upsert
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.support.DatabaseTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import kotlin.test.assertEquals

class OptionsFreshTest : DatabaseTest() {
    @Test
    fun `9_3 a person saved in Settings while a form is open is offered by the form`() = runBlocking {
        val names = com.yourfinanceapp.app.categories.domain.DefaultCategoryNames { null }
        val categories = CategoryUseCases(db, Outbox(db.outbox()), clock, names)
        val options = MutableStateFlow(loadTransactionOptions(db, names, categories))
        assertEquals(emptyList(), options.value.people)
        val scope = CoroutineScope(Dispatchers.IO)
        scope.keepOptionsFresh(db, options) { loadTransactionOptions(db, names, categories) }
        Thread.sleep(300)
        db.counterparties().upsert(CounterpartyEntity("p1", "Luis", "Prueba"))
        // A contact used only once (DEC-182) stays out.
        db.counterparties().upsert(CounterpartyEntity("p2", "Once", "Only", saved = false))
        val fresh = withTimeout(20_000) { options.first { it.people.isNotEmpty() } }
        assertEquals(listOf("Luis Prueba"), fresh.people.map { it.name })
        scope.cancel()
    }
}
