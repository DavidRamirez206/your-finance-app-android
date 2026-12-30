package com.yourfinanceapp.app.auth

import com.yourfinanceapp.app.core.db.NotificationEntity
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.notifications.domain.DeviceMemo
import com.yourfinanceapp.app.notifications.domain.LocalPush
import com.yourfinanceapp.app.notifications.domain.PushIdentity
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.SecretStore
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.HistoryFilterState
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** DEC-159: after signing out, nothing of the first account stays on the device for the second one. */
class AccountSwitchTest : SharedThingsTest() {
    private val server = MockWebServer()

    private class Memory : SecretStore {
        val values = mutableMapOf<String, ByteArray>()
        override fun get(key: String) = values[key]
        override fun put(key: String, value: ByteArray) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
    }

    private class Shade : LocalPush {
        var cleared = 0
        override fun show(id: String, title: String, body: String) = Unit
        override fun clearAll() { cleared++ }
    }

    private class Token : PushIdentity {
        var deleted = 0
        override suspend fun pushToken() = "token-1"
        override fun accountId() = "uid-1"
        override suspend fun deleteToken() { deleted++ }
    }

    @After
    fun stop() = runCatching { server.shutdown() }.let { }

    /** Every table of the local database with its row count. */
    private fun rowsLeft(): Map<String, Int> {
        val sqlite = db.openHelper.readableDatabase
        val tables = sqlite.query("select name from sqlite_master where type = 'table' and name not like 'sqlite_%' and name not in ('android_metadata', 'room_master_table')").use { c ->
            generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList()
        }
        return tables.associateWith { table -> sqlite.query("select count(*) from `$table`").use { it.moveToFirst(); it.getInt(0) } }.filterValues { it > 0 }
    }

    @Test
    fun `AC-AUT-006-03 signing out leaves no trace of the first account`() = runBlocking {
        // Ana's data on the device: profile, accounts, transactions, notifications, filters.
        me("ana")
        db.preferences().upsert(PreferencesEntity(language = "es", theme = "feminine", hideAmounts = true, monthStartDay = 15))
        val wallet = account("Wallet", balance = 10_000)
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 100, accountId = wallet, categoryId = restaurant, paymentMethod = PaymentMethod.CASH)))
        db.notifications().upsert(NotificationEntity("n-1", "accounts", "Wallet", "Below its minimum", createdAt = 1))
        val lock = DeviceLock(Memory(), { false })
        lock.turnOn("1234", "1234", fingerprint = false)
        val store = MemoryAuthStore().apply {
            pendingRegistration = PendingRegistration("ana@example.com", "Ana", "Pérez", "CO", "COP")
            sends = listOf(Instant.EPOCH)
        }
        val filters = HistoryFilterState().apply { openFromAccountDetail(wallet) }
        val shade = Shade()
        val token = Token()
        server.enqueue(MockResponse().setResponseCode(204))
        val api = ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "ana-token" }, clock)
        val memo = object : DeviceMemo {
            override fun installationId() = "install-1"
            override fun lastRegistration(): String? = null
            override fun rememberRegistration(value: String) = Unit
        }
        var socketClosed = false
        val traces = DeviceAccountTraces(api, memo, token, lock, store, shade, listOf(filters::reset, { socketClosed = true }))
        var signedOut = false
        assertEquals(SignOutResult.SignedOut, SignOut(db, traces) { signedOut = true }.request(confirmed = true))

        // The server forgot this installation for Ana, while her session still existed.
        val forget = server.takeRequest()
        assertEquals("DELETE /v1/devices/install-1", "${forget.method} ${forget.path}")
        assertEquals("Bearer ana-token", forget.getHeader("Authorization"))
        assertEquals(1, token.deleted)
        // Nothing in any table but the language the app is read in (DEC-222), and the file compacted.
        assertEquals(mapOf("preferences" to 1), rowsLeft())
        assertEquals(PreferencesEntity(language = "es"), db.preferences().get())
        // Nothing outside the database.
        assertFalse(lock.enabled)
        assertNull(store.pendingRegistration)
        assertEquals(emptyList(), store.sends)
        assertEquals(1, shade.cleared)
        assertEquals(emptySet(), filters.filters.value.accountIds)
        assertTrue(socketClosed)
        assertTrue(signedOut)

        // Luis signs in next: he sees only what the server sends for him.
        me("luis")
        assertEquals("luis", db.profile().myId())
        assertEquals(mapOf("preferences" to 1, "profile" to 1, "currency" to 1), rowsLeft())
    }

    @Test
    fun `DEC-159 signing out leaves neither photos nor shared pictures on the phone`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val files = listOf("photos/profile-photo_u-luis_3.webp", "shared/card.png", "shared/camera.jpg").map { java.io.File(context.cacheDir, it).apply { parentFile!!.mkdirs(); writeText("x") } }
        val memo = object : DeviceMemo {
            override fun installationId() = "install-1"
            override fun lastRegistration(): String? = null
            override fun rememberRegistration(value: String) = Unit
        }
        val api = ApiClient(OkHttpClient(), ApiEndpoint("http://localhost"), { null }, clock)
        DeviceAccountTraces(api, memo, Token(), DeviceLock(Memory(), { false }), MemoryAuthStore(), Shade(), emptyList(), context).clearLocal()
        assertEquals(emptyList(), files.filter { it.exists() })
    }

    @Test
    fun `DEC-159 a step that fails does not keep the session open nor the data`() = runBlocking {
        me("ana")
        account("Wallet")
        val failing = object : AccountTraces {
            override suspend fun forgetDevice() = error("no network")
            override fun clearLocal() = error("keystore gone")
        }
        var signedOut = false
        assertEquals(SignOutResult.SignedOut, SignOut(db, failing) { signedOut = true }.request(confirmed = true))
        assertTrue(signedOut)
        assertEquals(emptyMap(), rowsLeft())
    }

    @Test
    fun `DEC-159 a push still on its way for a previous account is not shown after signing out`() {
        val shown = mutableListOf<String>()
        val local = object : LocalPush {
            override fun show(id: String, title: String, body: String) { shown += title }
        }
        var signedIn = false
        var syncs = 0
        val handler = com.yourfinanceapp.app.notifications.domain.PushHandler(local, signedIn = { signedIn }) { syncs++ }
        val push = com.yourfinanceapp.app.notifications.domain.IncomingPush(mapOf("notificationId" to "n-1"), "Wallet", "Below its minimum")
        handler.received(push)
        assertEquals(emptyList(), shown)
        assertEquals(0, syncs)
        signedIn = true
        handler.received(push)
        assertEquals(listOf("Wallet"), shown)
        // A check that fails counts as nobody signed in.
        com.yourfinanceapp.app.notifications.domain.PushHandler(local, signedIn = { error("no auth") }) { syncs++ }.received(push)
        assertEquals(1, shown.size)
    }
}
