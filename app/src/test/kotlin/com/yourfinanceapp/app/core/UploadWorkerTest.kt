package com.yourfinanceapp.app.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.NotificationPreferenceEntity
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.UploadWorker
import com.yourfinanceapp.app.currencies.data.CurrencyApi
import com.yourfinanceapp.app.currencies.data.CurrencySnapshot
import com.yourfinanceapp.app.currencies.domain.CurrencyRefresher
import com.yourfinanceapp.app.notifications.data.CallOutcome
import com.yourfinanceapp.app.notifications.data.NotificationApi
import com.yourfinanceapp.app.notifications.domain.DeviceMemo
import com.yourfinanceapp.app.notifications.domain.NotificationSync
import com.yourfinanceapp.app.notifications.domain.PushIdentity
import com.yourfinanceapp.app.settings.domain.AppLanguage
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.SharedThingsTest
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The background sync: the outbox first, then, the download and what follows it (BR-XCT-005, FR-XCT-012). */
class UploadWorkerTest : SharedThingsTest() {
    private var currencies: CurrencySnapshot? = CurrencySnapshot("COP", listOf("COP"), emptyList(), emptyList())

    private var onRates: suspend () -> Unit = { }

    private val currencyApi = object : CurrencyApi {
        override suspend fun currencies(ratesSince: String?): CurrencySnapshot? {
            onRates()
            return currencies
        }
    }
    private val notificationApi = object : NotificationApi {
        override suspend fun preferences() = listOf(NotificationPreferenceEntity("budgets", true, null, 0))
        override suspend fun registerDevice(installationId: String, pushToken: String?, timeZone: String) = CallOutcome.DONE
    }

    private val ended by lazy {
        com.yourfinanceapp.app.auth.EndedSession(ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("session-test", Context.MODE_PRIVATE))
    }

    private fun worker(): UploadWorker {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val factory = object : WorkerFactory() {
            override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker = UploadWorker(
                appContext, workerParameters, uploader, downloader, CurrencyRefresher(db, currencyApi),
                NotificationSync(
                    db, notificationApi,
                    object : PushIdentity {
                        override suspend fun pushToken() = "token-1"
                        override fun accountId() = "uid-1"
                    },
                    object : DeviceMemo {
                        override fun installationId() = "i-1"
                        override fun lastRegistration(): String? = null
                        override fun rememberRegistration(value: String) = Unit
                    },
                ),
                SettingsUseCases(db, Outbox(db.outbox()), clock, AppLanguage(), DefaultCategoryNames { null }), ended,
            )
        }
        return TestListenableWorkerBuilder<UploadWorker>(context).setWorkerFactory(factory).build()
    }

    private fun run() = runBlocking { worker().doWork() }

    @Test
    fun `AC-AUT-016-02 the changes of an ended session wait untouched and go up when their user is back`() = runBlocking {
        me()
        account("Wallet")
        isOnline = false
        ended.mark("me")
        val before = db.outbox().all()
        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(emptyList(), api.types())
        assertEquals(before, db.outbox().all())
        ended.clear()
        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(listOf("CreateAccount"), api.types())
        assertEquals(emptyList(), db.outbox().all())
    }

    @Test
    fun `FR-XCT-012 everything goes and comes, and the sync succeeds`() = runBlocking {
        me()
        val wallet = account("Wallet")
        isOnline = false
        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(listOf("CreateAccount"), api.types())
        assertEquals(wallet, db.ledger().account(wallet)!!.id)
    }

    @Test
    fun `AC-AUT-017-02 the first time the rates come beside the data, and then the data is here whole`() = runBlocking {
        val before = mutableListOf<Boolean>()
        onRates = { before += downloader.isFirst() }
        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(listOf(true), before)
        assertFalse(downloader.isFirst())
        // From then on they come after it, as always.
        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(listOf(true, false), before)
    }

    @Test
    fun `AC-AUT-017-02 without the rates the data is shown all the same, and they are tried again`() = runBlocking {
        currencies = null
        assertEquals(ListenableWorker.Result.retry(), run())
        assertFalse(downloader.isFirst())
    }

    @Test
    fun `AC-AUT-017-04 a first download that did not end is still the first one`() = runBlocking {
        feed.reachable = false
        assertEquals(ListenableWorker.Result.retry(), run())
        assertTrue(downloader.isFirst())
    }

    @Test
    fun `ADR-0029 while nobody has entered the sync ends, and entering brings the data`() = runBlocking {
        feed.entered = false
        assertEquals(ListenableWorker.Result.success(), run())
        assertTrue(downloader.isFirst())
        feed.entered = true
        assertEquals(ListenableWorker.Result.success(), run())
        assertFalse(downloader.isFirst())
    }

    @Test
    fun `BR-XCT-005 a technical failure of the outbox tries again later`() = runBlocking {
        me()
        account("Wallet")
        api.willAnswer(CommandResult.TechnicalFailure("network"))
        assertEquals(ListenableWorker.Result.retry(), run())
    }

    @Test
    fun `FR-XCT-012 a failed download or refresh tries again`() = runBlocking {
        me()
        feed.reachable = false
        assertEquals(ListenableWorker.Result.retry(), run())
        feed.reachable = true
        currencies = null
        assertEquals(ListenableWorker.Result.retry(), run())
    }
}
