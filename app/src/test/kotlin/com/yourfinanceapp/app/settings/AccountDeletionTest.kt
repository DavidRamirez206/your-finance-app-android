package com.yourfinanceapp.app.settings

import com.yourfinanceapp.app.core.db.TagEntity
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.core.sync.RemoteTombstone
import com.yourfinanceapp.app.settings.domain.AccountDeletion
import com.yourfinanceapp.app.settings.domain.DeletionResult
import com.yourfinanceapp.app.settings.domain.DeletionScope
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.SecretStore
import com.yourfinanceapp.app.settings.domain.SignInAgain
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Deleting all data or the profile from the device (FR-SET-009, FR-SET-010, BR-SET-008). */
class AccountDeletionTest : DatabaseTest() {
    private val calls = mutableListOf<DeletionScope>()
    private var answer = 204
    private var online = true
    private var signedOut = false
    private var serverPage = ChangePage(emptyList(), emptyList(), 0, false)

    private val store = object : SecretStore {
        val values = mutableMapOf<String, ByteArray>()
        override fun get(key: String) = values[key]
        override fun put(key: String, value: ByteArray) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
    }
    private val lock by lazy { DeviceLock(store, { false }) }

    private val deletion by lazy {
        AccountDeletion(
            db, { scope -> calls += scope; answer }, { online },
            { ChangeDownloader(db) { serverPage }.download() },
            { signedOut = true }, lock,
        )
    }

    /** Ana's data: an account, an expense with a tag, and a change still waiting to be uploaded. */
    private fun data(): Triple<String, String, String> = runBlocking {
        val wallet = account("Wallet", balance = 50_000_000)
        val trip = tag("Trip")
        later()
        val expense = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH, tagIds = listOf(trip))))
        Triple(wallet, trip, expense)
    }

    private fun delete(scope: DeletionScope, signIn: SignInAgain = SignInAgain.OK) = runBlocking { deletion.delete(scope) { signIn } }

    @Test
    fun `AC-SET-009-01 data removed, profile kept`() = runBlocking {
        val (wallet, trip, expense) = data()
        assertTrue(outbox().isNotEmpty())
        // What the server sends after deleting: tombstones of every row, and the default categories again.
        val fresh = RemoteChange("category", 950, JsonObject(mapOf("id" to JsonPrimitive("cat-new-groceries"), "type" to JsonPrimitive("expense"), "default_key" to JsonPrimitive("food_drinks_groceries"), "nature" to JsonPrimitive("need"), "icon" to JsonPrimitive("cat_food_groceries"), "visible" to JsonPrimitive(true))))
        serverPage = ChangePage(
            listOf(fresh),
            listOf(RemoteTombstone("transaction", expense, 901), RemoteTombstone("account", wallet, 902), RemoteTombstone("tag", trip, 903), RemoteTombstone("category", groceries, 904)),
            950, false,
        )
        assertEquals(DeletionResult.Done, delete(DeletionScope.DATA))
        assertEquals(listOf(DeletionScope.DATA), calls)
        // Pending changes are discarded (BR-SET-008).
        assertEquals(emptyList(), outbox())
        assertNull(db.ledger().transaction(expense))
        assertNull(db.ledger().account(wallet))
        assertNull(db.ledger().tag(trip))
        assertEquals(emptyList(), db.ledger().tagIds(expense))
        assertEquals("food_drinks_groceries", db.ledger().category("cat-new-groceries")!!.defaultKey)
        assertFalse(signedOut)
    }

    @Test
    fun `AC-SET-009-02 wrong password`() {
        val (_, _, expense) = data()
        val waiting = outbox().size
        assertEquals(DeletionResult.NotSignedInAgain(SignInAgain.WRONG_PASSWORD), delete(DeletionScope.DATA, SignInAgain.WRONG_PASSWORD))
        assertEquals(DeletionResult.NotSignedInAgain(SignInAgain.CANCELLED), delete(DeletionScope.PROFILE, SignInAgain.CANCELLED))
        assertEquals(emptyList(), calls)
        assertEquals(waiting, outbox().size)
        assertTrue(runBlocking { db.ledger().transaction(expense) } != null)
    }

    @Test
    fun `AC-AUT-015-07 deleting the profile authenticates with Google again`() {
        data()
        // Another Google account, or cancelling the chooser: nothing is asked of the server.
        assertEquals(DeletionResult.NotSignedInAgain(SignInAgain.OTHER_ACCOUNT), delete(DeletionScope.PROFILE, SignInAgain.OTHER_ACCOUNT))
        assertEquals(DeletionResult.NotSignedInAgain(SignInAgain.CANCELLED), delete(DeletionScope.PROFILE, SignInAgain.CANCELLED))
        assertEquals(emptyList(), calls)
        assertTrue(outbox().isNotEmpty())
        // The same Google account: the profile goes.
        assertEquals(DeletionResult.Done, delete(DeletionScope.PROFILE, SignInAgain.OK))
        assertEquals(listOf(DeletionScope.PROFILE), calls)
        assertTrue(signedOut)
    }

    @Test
    fun `BR-SET-008 connection required and a fresh sign-in`() {
        data()
        online = false
        assertEquals(DeletionResult.Offline, delete(DeletionScope.DATA))
        online = true
        answer = 403
        assertEquals(DeletionResult.SignInExpired, delete(DeletionScope.DATA))
        answer = -1
        assertEquals(DeletionResult.Failed, delete(DeletionScope.PROFILE))
        assertTrue(outbox().isNotEmpty())
    }

    @Test
    fun `AC-SET-010-01 everything removed`() = runBlocking {
        data()
        lock.turnOn("1234", "1234", fingerprint = false)
        assertEquals(DeletionResult.Done, delete(DeletionScope.PROFILE))
        assertEquals(emptyList(), outbox())
        assertEquals(emptyList(), db.ledger().categories())
        assertEquals(emptyList<TagEntity>(), listOfNotNull(db.ledger().tag("tag-Trip")))
        assertTrue(signedOut)
        assertFalse(lock.enabled)
    }
}
