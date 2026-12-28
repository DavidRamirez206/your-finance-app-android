package com.yourfinanceapp.app.settings

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.auth.AccountTraces
import com.yourfinanceapp.app.auth.SignOut
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.db.ProfileEntity
import com.yourfinanceapp.app.core.db.TagEntity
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

    private val store = object : SecretStore {
        val values = mutableMapOf<String, ByteArray>()
        override fun get(key: String) = values[key]
        override fun put(key: String, value: ByteArray) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
    }
    private val lock by lazy { DeviceLock(store, { false }) }

    /** The app's own sign-out: what a deletion leaves on the phone is what it leaves. */
    private fun signOut(of: AppDatabase) = SignOut(of, object : AccountTraces {
        override suspend fun forgetDevice() = Unit
        override fun clearLocal() = lock.turnOff()
    }) { signedOut = true }

    private val deletion by lazy { AccountDeletion({ scope -> calls += scope; answer }, { online }, signOut(db)) }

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
    fun `AC-SET-009-03 deleting all data ends the session on the phone, and the sign-in says so`() = runBlocking {
        val (wallet, _, expense) = data()
        db.preferences().upsert(PreferencesEntity(language = "es", theme = "feminine", hideAmounts = true))
        lock.turnOn("1234", "1234", fingerprint = false)
        assertTrue(outbox().isNotEmpty())
        assertEquals(DeletionResult.Done, delete(DeletionScope.DATA))
        assertEquals(listOf(DeletionScope.DATA), calls)
        // Pending changes are discarded (BR-SET-008) and nothing of the account stays here.
        assertEquals(emptyList(), outbox())
        assertNull(db.ledger().transaction(expense))
        assertNull(db.ledger().account(wallet))
        assertTrue(signedOut)
        assertFalse(lock.enabled)
        // The sign-in shows in the user's language; the other settings come back with the profile.
        assertEquals(PreferencesEntity(language = "es"), db.preferences().get())
        // It is told once.
        assertEquals(DeletionScope.DATA, deletion.takeDeleted())
        assertNull(deletion.takeDeleted())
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
        assertFalse(signedOut)
        assertNull(deletion.takeDeleted())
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

    /** On a phone the deletion is asked from the main thread, where Room refuses to clear the tables. */
    @Test
    fun `AC-SET-010-01 the profile goes from the phone too when the deletion starts on the main thread`() = runBlocking {
        val phone = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).build()
        try {
            phone.profile().upsert(ProfileEntity(userId = "u1", username = "ana.x", firstName = "Ana", lastName = "Pérez", email = "ana@example.com", country = "CO", profileIcon = "avatar_fox", photoVersion = null))
            val onPhone = AccountDeletion({ 204 }, { true }, signOut(phone))
            assertEquals(DeletionResult.Done, onPhone.delete(DeletionScope.PROFILE) { SignInAgain.OK })
            assertNull(phone.profile().get())
            assertTrue(signedOut)
        } finally {
            phone.close()
        }
    }
}
