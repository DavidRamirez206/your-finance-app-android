package com.yourfinanceapp.app.smoke

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yourfinanceapp.app.core.di.SmokeEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertTrue

/**
 * The build as R8 leaves it, on a phone: the app starts, opens its encrypted database and works in the background; with the smoke
 * account of local.properties (`yfa.smoke.email`, `yfa.smoke.password`) and the backend of
 * `yfa.apiBaseUrl` reachable, it also signs in, syncs, writes a tag and removes it, and signs out.
 * Run with `./gradlew connectedMinifiedAndroidTest -Pyfa.testBuildType=minified`.
 */
@RunWith(AndroidJUnit4::class)
class MinifiedSmokeTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val smoke = EntryPointAccessors.fromApplication(app, SmokeEntryPoint::class.java).smoke()

    @Test
    fun startsAndOpensItsDatabase() = runBlocking {
        assertTrue(smoke.waitingChanges() >= 0)
    }

    @Test
    fun worksInTheBackground() = runBlocking {
        assertTrue(smoke.worksInTheBackground(), "a one-time work reached its end")
    }

    @Test
    fun signsInSyncsWritesAndSignsOut() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        val email = arguments.getString("yfa.smoke.email")
        val password = arguments.getString("yfa.smoke.password")
        assumeTrue("no smoke account in local.properties", !email.isNullOrBlank() && !password.isNullOrBlank())
        assertTrue(smoke.signIn(email!!, password!!), "signed in")
        assertTrue(smoke.download(), "first download")
        assertTrue(smoke.writeTagAndRemoveIt("smoke ${System.currentTimeMillis() % 100_000}"), "a write reached the server")
        smoke.signOut()
    }
}
