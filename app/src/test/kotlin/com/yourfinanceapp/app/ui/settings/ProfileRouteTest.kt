package com.yourfinanceapp.app.ui.settings

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.auth.FakePasswordAccounts
import com.yourfinanceapp.app.auth.FirebaseIdentity
import com.yourfinanceapp.app.auth.ProfileEditor
import com.yourfinanceapp.app.auth.SignOut
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.settings.domain.AccountDeletion
import com.yourfinanceapp.app.settings.domain.AppLanguage
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.support.RouteTest
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Test

/** The profile as the user changes it (FR-AUT-008 to FR-AUT-014): what is asked, sent and told, and the photo from its source to its place. */
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class ProfileRouteTest : RouteTest() {
    private val server = MockWebServer()
    private val identity = FakePasswordAccounts()
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** The camera, gallery and files of the phone: they keep the request until the test answers it. */
    private var apps = true
    private var request = 0
    private var camera: Uri? = null
    private val phone = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            if (!apps) throw ActivityNotFoundException()
            request = requestCode
            if (contract is ActivityResultContracts.TakePicture) camera = input as Uri
        }
    }

    private val model by lazy {
        val api = ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token" }, clock)
        val signOut = SignOut(db) { }
        ProfileViewModel(
            ProfileEditor(db, Outbox(db.outbox()), clock, api, identity, { isOnline }, 34), SettingsUseCases(db, Outbox(db.outbox()), clock, AppLanguage(), names),
            signOut, AccountDeletion({ 500 }, { isOnline }, signOut), FirebaseIdentity(app), api,
        )
    }

    @Composable
    private fun Profile() = CompositionLocalProvider(LocalActivityResultRegistryOwner provides object : ActivityResultRegistryOwner { override val activityResultRegistry = phone }) { ProfileRoute(model) }

    private fun profile() = runBlocking { db.profile().get()!! }

    private fun picture(to: File) = to.outputStream().use { Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }

    private fun options() { tap("profile-avatar"); tap("photo-viewer-edit"); node("photo-options") }

    @After
    fun stop() = runCatching { server.shutdown() }.let { }

    @Test
    fun `FR-AUT-008 the names are changed after confirming, and declining changes nothing`() {
        me()
        show { Profile() }
        val before = profile().firstName
        type("profile-first", "Lucía")
        tap("profile-save-names")
        tap("confirm-no")
        assertTrue(outbox().isEmpty())
        assertEquals(before, profile().firstName)
        tap("profile-save-names")
        confirm(R.string.msg_done_aut_profile_saved)
        assertEquals("Lucía", profile().firstName)
        assertEquals(1, outbox().size)
    }

    @Test
    fun `BR-SET-001 the question and what was typed are still there when Android restores the app`() {
        me()
        val restore = showRestorable { Profile() }
        type("profile-first", "Lucía")
        tap("profile-save-names")
        node("confirm-yes")
        restore()
        confirm(R.string.msg_done_aut_profile_saved)
        assertEquals("Lucía", profile().firstName)
    }

    @Test
    fun `FR-AUT-009 the new email is confirmed first, and offline it is told`() {
        me()
        val restore = showRestorable { Profile() }
        type("profile-email", "nueva@example.com")
        isOnline = false
        tap("profile-save-email")
        told(R.string.msg_offline, error = true)
        isOnline = true
        tap("profile-save-email")
        waitFor("the question") { exists("confirm-yes") }
        assertTrue(identity.emailChangeLinks.isEmpty())
        restore()
        confirm(R.string.msg_done_aut_email_requested)
        assertEquals(listOf("nueva@example.com"), identity.emailChangeLinks.toList())
    }

    @Test
    fun `AC-AUT-014-04 without a connection the photo is not offered and it says why, but the icon is`() {
        me()
        isOnline = false
        show { Profile() }
        options()
        node("photo-offline")
        assertTrue(listOf("camera", "gallery", "file", "remove").none { exists("photo-option-$it") })
        tap("photo-option-icon")
        node("avatars")
    }

    @Test
    fun `FR-AUT-014 a phone with nothing to take or choose photos says so`() {
        me()
        apps = false
        show { Profile() }
        options()
        tap("photo-option-camera")
        told(R.string.set_photo_no_camera, error = true)
        options()
        tap("photo-option-gallery")
        told(R.string.set_photo_no_picker, error = true)
        options()
        tap("photo-option-file")
        told(R.string.set_photo_no_picker, error = true)
    }

    @Test
    fun `FR-AUT-014 the picture taken is placed and sent, also when Android closed the app behind the camera`() {
        me()
        server.start()
        server.enqueue(MockResponse().setBody("""{"photoVersion":4}"""))
        val restore = showRestorable { Profile() }
        options()
        tap("photo-option-camera")
        waitFor("the camera") { camera != null }
        picture(File(app.cacheDir, "shared/camera.jpg"))
        restore()
        compose.runOnUiThread { phone.dispatchResult(request, true) }
        waitFor("the photo to place") { exists("photo-placer") }
        // Closed again while placing it: the photo comes back.
        restore()
        waitFor("the photo again") { exists("photo-placer") }
        tap("photo-place-save")
        told(R.string.msg_done_aut_photo_set, error = false)
        closed("photo-placer")
        assertEquals(4, profile().photoVersion)
    }

    @Test
    fun `AC-AUT-014-02 the photo is removed after confirming, also when Android restores the question`() {
        me()
        runBlocking { db.profile().upsert(profile().copy(photoVersion = 3)) }
        server.start()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = MockResponse().setResponseCode(if (request.method == "DELETE") 204 else 404)
        }
        val restore = showRestorable { Profile() }
        options()
        tap("photo-option-remove")
        node("confirm-yes")
        restore()
        confirm(R.string.msg_done_aut_photo_removed)
        assertEquals(null, profile().photoVersion)
    }

    @Test
    fun `FR-SET-008 the optional emails are turned off after confirming, also when Android restores the question`() {
        me()
        val restore = showRestorable { PrivacyRoute(model) }
        tap("privacy-emails")
        tap("confirm-no")
        assertTrue(outbox().isEmpty())
        tap("privacy-emails")
        restore()
        confirm(R.string.msg_done_set_saved)
        assertEquals(true, runBlocking { db.preferences().get()!!.emailOptOut })
    }

    @Test
    fun `AC-SET-009-02 a refused password deletes nothing, keeps the sheet and says why in it`() {
        me()
        val restore = showRestorable { PrivacyRoute(model, hasPassword = true) }
        tap("privacy-delete-data")
        tap("confirm-no")
        assertTrue(!exists("password-sheet"))
        tap("privacy-delete-data")
        restore()
        tap("confirm-yes")
        type("password", "wrong")
        isOnline = false
        tap("password-confirm")
        waitFor("the reason") { shown("No connection") }
        node("password-sheet")
        // Typing again takes the reason away, and the password is not kept by Android.
        type("password", "other")
        waitFor("no reason") { !shown("No connection") }
        restore()
        node("password-sheet")
        assertTrue(!shown("other"))
        assertEquals("me", profile().userId)
        assertTrue(notices.isEmpty())
    }

    @Test
    fun `AC-AUT-015-07 who has no password is not asked for one, and cancelling deletes nothing`() {
        me()
        show { PrivacyRoute(model, hasPassword = false) }
        tap("privacy-delete-profile")
        tap("confirm-yes")
        waitFor("the answer") { notices.singleOrNull()?.second == true }
        assertTrue(!exists("password-sheet"))
        assertEquals("me", profile().userId)
    }
}
