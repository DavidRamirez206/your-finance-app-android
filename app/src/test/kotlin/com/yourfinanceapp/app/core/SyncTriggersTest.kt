package com.yourfinanceapp.app.core

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.yourfinanceapp.app.core.sync.ForegroundSync
import com.yourfinanceapp.app.core.sync.SyncTriggers
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** FR-XCT-012, ADR-0029: when the device downloads, and that it never polls. */
@RunWith(RobolectricTestRunner::class)
class SyncTriggersTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var work: WorkManager

    @Before
    fun init() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        work = WorkManager.getInstance(context)
    }

    private fun sync(): List<WorkInfo> = work.getWorkInfosForUniqueWork("upload-outbox").get()

    @Test
    fun `AC-XCT-012-03 a safety sync every 12 hours, registered once`() {
        SyncTriggers.scheduleSafetySync(context)
        val first = work.getWorkInfosForUniqueWork(SyncTriggers.SAFETY_SYNC).get().single()
        SyncTriggers.scheduleSafetySync(context)
        val again = work.getWorkInfosForUniqueWork(SyncTriggers.SAFETY_SYNC).get().single()
        // Opening the app again keeps the schedule instead of restarting it.
        assertEquals(first.id, again.id)
        assertEquals(TimeUnit.HOURS.toMillis(12), again.periodicityInfo!!.repeatIntervalMillis)
        // Its run starts the ordinary sync.
        val driver = WorkManagerTestInitHelper.getTestDriver(context)!!
        driver.setAllConstraintsMet(again.id)
        driver.setPeriodDelayMet(again.id)
        // The work runs on a thread of its own.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (sync().isEmpty() && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue(sync().isNotEmpty())
    }

    @Test
    fun `AC-XCT-012-03 coming to the foreground syncs`() {
        val owner = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = registry
        }
        owner.registry.addObserver(ForegroundSync(context))
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        assertTrue(sync().isEmpty())
        owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        assertEquals(1, sync().size)
    }

    @Test
    fun `AC-XCT-012-02 no periodic request is more frequent than the safety sync`() {
        // Every piece of work the app schedules, as at start-up and in the foreground.
        SyncTriggers.scheduleSafetySync(context)
        ForegroundSync(context).onStart(object : LifecycleOwner {
            override val lifecycle: Lifecycle get() = LifecycleRegistry.createUnsafe(this)
        })
        val periodic = listOf(SyncTriggers.SAFETY_SYNC, "upload-outbox", "planned-payments-horizon")
            .associateWith { name -> work.getWorkInfosForUniqueWork(name).get().filter { it.periodicityInfo != null } }
            .filterValues { it.isNotEmpty() }
        assertEquals(setOf(SyncTriggers.SAFETY_SYNC), periodic.keys)
        assertEquals(TimeUnit.HOURS.toMillis(12), periodic.getValue(SyncTriggers.SAFETY_SYNC).single().periodicityInfo!!.repeatIntervalMillis)
    }

    @Test
    fun `BR-NOT-008 a change notice is recognised by its type only`() {
        assertTrue(SyncTriggers.isChangeNotice(mapOf("type" to "changes")))
        assertFalse(SyncTriggers.isChangeNotice(mapOf("type" to "friends", "notificationId" to "n-1")))
        assertFalse(SyncTriggers.isChangeNotice(emptyMap()))
    }
}
