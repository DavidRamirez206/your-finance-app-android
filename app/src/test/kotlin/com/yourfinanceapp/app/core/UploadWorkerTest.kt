package com.yourfinanceapp.app.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.chat.data.ChatApi
import com.yourfinanceapp.app.chat.data.SendAnswer
import com.yourfinanceapp.app.chat.domain.ChatUseCases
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

/** The background sync: chat messages first, then the outbox, the download and what follows it (BR-XCT-005, FR-XCT-012). */
class UploadWorkerTest : SharedThingsTest() {
    private var currencies: CurrencySnapshot? = CurrencySnapshot("COP", listOf("COP"), emptyList(), emptyList())
    private var chatBroken = false

    private val currencyApi = object : CurrencyApi {
        override suspend fun currencies(ratesSince: String?) = currencies
    }
    private val notificationApi = object : NotificationApi {
        override suspend fun preferences() = listOf(NotificationPreferenceEntity("budgets", true, null, 0))
        override suspend fun registerDevice(installationId: String, pushToken: String?, timeZone: String) = CallOutcome.DONE
    }
    private val chatApi = object : ChatApi {
        override suspend fun openDirect(userId: String) = SocialAnswer.NoConnection
        override suspend fun createGroup(id: String, name: String, people: List<String>) = SocialAnswer.NoConnection
        override suspend fun rename(id: String, name: String) = SocialAnswer.NoConnection
        override suspend fun add(id: String, people: List<String>) = SocialAnswer.NoConnection
        override suspend fun remove(id: String, userId: String) = SocialAnswer.NoConnection
        override suspend fun send(id: String, conversationId: String, text: String): SendAnswer = if (chatBroken) error("broken") else SendAnswer.Stored(1, "2026-03-10T15:00:00Z")
        override suspend fun edit(id: String, text: String) = SocialAnswer.NoConnection
        override suspend fun delete(id: String) = SocialAnswer.NoConnection
        override suspend fun reportMessage(id: String, reason: String, text: String?) = SocialAnswer.NoConnection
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
                SettingsUseCases(db, Outbox(db.outbox()), clock, AppLanguage(), DefaultCategoryNames { null }),
                ChatUseCases(db, chatApi, { true }),
            )
        }
        return TestListenableWorkerBuilder<UploadWorker>(context).setWorkerFactory(factory).build()
    }

    private fun run() = runBlocking { worker().doWork() }

    @Test
    fun `FR-XCT-012 everything goes and comes, and the sync succeeds`() = runBlocking {
        me()
        val wallet = account("Wallet")
        isOnline = false
        ChatUseCases(db, chatApi, { false }).send("c-1", "hola")
        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(emptyList(), db.chatQueue().allPending())
        assertEquals(listOf("CreateAccount"), api.types())
        assertEquals(wallet, db.ledger().account(wallet)!!.id)
    }

    @Test
    fun `BR-XCT-005 a technical failure of the outbox tries again later`() = runBlocking {
        me()
        account("Wallet")
        api.willAnswer(CommandResult.TechnicalFailure("network"))
        assertEquals(ListenableWorker.Result.retry(), run())
    }

    @Test
    fun `FR-XCT-012 a failed download or refresh tries again, and a broken chat does not stop the rest`() = runBlocking {
        me()
        chatBroken = true
        ChatUseCases(db, chatApi, { false }).send("c-1", "hola")
        feed.reachable = false
        assertEquals(ListenableWorker.Result.retry(), run())
        feed.reachable = true
        currencies = null
        assertEquals(ListenableWorker.Result.retry(), run())
        assertEquals(1, db.chatQueue().allPending().size)
    }
}
