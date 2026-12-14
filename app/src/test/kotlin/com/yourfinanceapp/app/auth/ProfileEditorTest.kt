package com.yourfinanceapp.app.auth

import com.yourfinanceapp.app.core.db.ProfileEntity
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.auth.Headers
import com.yourfinanceapp.rules.auth.WebpSamples
import com.yourfinanceapp.rules.auth.Square
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Profile edits on the device (FR-AUT-006, FR-AUT-008 to FR-AUT-014). */
class ProfileEditorTest : DatabaseTest() {
    private val server = MockWebServer()
    private val identity = FakePasswordAccounts()
    private var online = true
    private var signedOut = false
    private lateinit var editor: ProfileEditor
    private val ana = ProfileEntity(userId = "u-1", username = "ana.perez", firstName = "Ana", lastName = "Pérez", email = "ana@example.com", country = "CO", profileIcon = "avatar_fox", photoVersion = null, version = 5)

    /** A landscape photo of 4000 × 3000 pixels, picked from the gallery. */
    private val beach = PhotoSource("image/jpeg", 3_000_000, 4000, 3000, Headers.jpeg)
    private var encoded: Square? = null
    private val encoder = PhotoEncoder { square -> encoded = square; EncodedPhoto.Done(WebpSamples.stored()) }

    @Before
    fun start() {
        server.start()
        val api = ApiClient(OkHttpClient(), ApiEndpoint(server.url("/").toString().trimEnd('/')), { "token" }, clock)
        editor = ProfileEditor(db, Outbox(db.outbox()), clock, api, identity, { online }, 34)
        runBlocking { db.profile().upsert(ana) }
    }

    @After
    fun stop() = runCatching { server.shutdown() }.let { }

    private fun profile() = runBlocking { db.profile().get()!! }

    private fun row(vararg values: Pair<String, Any?>): RemoteChange {
        val all = mapOf(
            "id" to "u-1", "username" to "ana.perez", "first_name" to "Ana", "last_name" to "Pérez", "email" to "ana@example.com",
            "country" to "CO", "profile_icon" to "avatar_fox", "profile_photo_version" to null,
            "language" to "en", "theme" to "neutral", "appearance_mode" to "automatic", "hide_amounts" to false,
            "number_format" to "comma_dot", "month_start_day" to 1, "email_opt_out" to false,
        ) + values
        return RemoteChange("app_user", 900, JsonObject(all.mapValues { (_, v) -> when (v) { null -> JsonNull; is String -> JsonPrimitive(v); is Boolean -> JsonPrimitive(v); else -> JsonPrimitive(v as Int) } }))
    }

    private fun download(vararg changes: RemoteChange) = runBlocking {
        ChangeDownloader(db) { since -> if (since < 900) ChangePage(changes.toList(), emptyList(), 900, false) else ChangePage(emptyList(), emptyList(), since, false) }.download()
    }

    @Test
    fun `AC-AUT-008-01 taken`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"ruleId":"BR-AUT-007"}"""))
        assertEquals(OnlineChange.Rejected("BR-AUT-007", "username"), editor.changeUsername("luis.gomez"))
        assertEquals("ana.perez", profile().username)
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        assertEquals(OnlineChange.Done, editor.changeUsername("ana.p"))
        assertEquals("ana.p", profile().username)
        assertEquals("PUT /v1/profile/username", server.takeRequest().let { "${it.method} ${it.path}" })
    }

    @Test
    fun `AC-AUT-008-02 invalid characters`() = runBlocking {
        assertEquals(OnlineChange.Rejected("BR-AUT-007", "username"), editor.changeUsername("ana pérez"))
        online = false
        assertEquals(OnlineChange.Offline, editor.changeUsername("ana.p"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `AC-AUT-008-03 name length`() = runBlocking {
        assertEquals("BR-AUT-002", (editor.changeNames("A".repeat(51), "Pérez") as RuleResult.Rejected).violation.ruleId)
        // Offline too: the change waits in the outbox.
        online = false
        assertTrue(editor.changeNames("Anita", "Pérez") is RuleResult.Ok)
        assertEquals("Anita", profile().firstName)
        val command = db.outbox().all().single()
        assertEquals("UpdateProfile" to "profile", command.type to command.entityId)
    }

    @Test
    fun `AC-AUT-009-01 old email until verified`() = runBlocking {
        assertEquals(OnlineChange.Done, editor.changeEmail("ana.new@example.com", confirmed = true))
        assertEquals(listOf("ana.new@example.com"), identity.emailChangeLinks)
        assertEquals("ana@example.com", profile().email)
        assertEquals(OnlineChange.Rejected("BR-AUT-001", "email"), editor.changeEmail("ana.new", confirmed = true))
    }

    @Test
    fun `AC-AUT-009-03 warned before every session ends`() = runBlocking {
        // Nothing is sent until she accepts that every device will be signed out.
        assertEquals(OnlineChange.ConfirmFirst(AuthNotice.EMAIL_CHANGE_SIGNS_OUT), editor.changeEmail("ana.new@example.com", confirmed = false))
        assertEquals(emptyList<String>(), identity.emailChangeLinks)
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("When you confirm the new email, you will be signed out on all your devices", context.getString(AuthNotice.EMAIL_CHANGE_SIGNS_OUT.text))
        assertEquals("Cuando confirmes el correo nuevo, se cerrará tu sesión en todos tus dispositivos", spanish(context).getString(AuthNotice.EMAIL_CHANGE_SIGNS_OUT.text))
        assertEquals(OnlineChange.Done, editor.changeEmail("ana.new@example.com", confirmed = true))
        assertEquals(listOf("ana.new@example.com"), identity.emailChangeLinks)
    }

    @Test
    fun `AC-AUT-009-02 verified`() {
        // After the link is used, the server stores the new email and every device receives it.
        download(row("email" to "ana.new@example.com"))
        assertEquals("ana.new@example.com", profile().email)
    }

    @Test
    fun `AC-AUT-010-01 chosen icon shown`() = runBlocking {
        assertTrue(editor.changeIcon("avatar_owl") is RuleResult.Ok)
        assertEquals("avatar_owl", profile().profileIcon)
        assertEquals("FR-AUT-010", (editor.changeIcon("cat_food_groceries") as RuleResult.Rejected).violation.ruleId)
    }

    @Test
    fun `AC-AUT-012-01 preferences kept`() = runBlocking {
        val settings = SettingsUseCases(db, Outbox(db.outbox()), clock, com.yourfinanceapp.app.settings.domain.AppLanguage(), com.yourfinanceapp.app.categories.domain.DefaultCategoryNames { null })
        settings.setNumberFormat(com.yourfinanceapp.rules.money.NumberFormat.DOT_COMMA)
        assertTrue(editor.changeCountry("mx") is RuleResult.Ok)
        assertEquals("MX", profile().country)
        assertEquals("dot_comma", settings.current().numberFormat)
    }

    @Test
    fun `AC-AUT-011-01 restored at login`() = runBlocking {
        // A new phone: the first download after signing in brings her language, and the app takes it.
        val language = com.yourfinanceapp.app.settings.domain.AppLanguage()
        download(row("language" to "es"))
        SettingsUseCases(db, Outbox(db.outbox()), clock, language, com.yourfinanceapp.app.categories.domain.DefaultCategoryNames { null }).restore()
        assertEquals("es", language.current)
        assertEquals("ana.perez", profile().username)
    }

    @Test
    fun `FR-AUT-008 a change waiting here wins over the download`() = runBlocking {
        editor.changeNames("Anita", "Pérez")
        download(row("first_name" to "Ana"))
        assertEquals("Anita", profile().firstName)
    }

    @Test
    fun `AC-AUT-014-01 replace the photo`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"photoVersion":2}"""))
        // DEC-100: she dragged the photo to its right edge.
        assertEquals(OnlineChange.Done, editor.setPhoto(beach, left = 1800, top = 0, encoder = encoder))
        assertEquals(Square(1000, 0, 3000), encoded)
        val request = server.takeRequest()
        assertEquals("PUT /v1/profile/photo image/webp", "${request.method} ${request.path} ${request.getHeader("Content-Type")}")
        assertEquals(2, profile().photoVersion)
        // Her tablet learns the new version from the change feed.
        download(row("profile_photo_version" to 3))
        assertEquals(3, profile().photoVersion)
    }

    @Test
    fun `AC-AUT-014-12 a new photo never shows the old one from a cache - the key carries the version`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"photoVersion":2}"""))
        editor.setPhoto(beach, 0, 0, encoder)
        val first = PhotoCache.key("u-1", profile().photoVersion)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"photoVersion":3}"""))
        editor.setPhoto(beach, 0, 0, encoder)
        val second = PhotoCache.key("u-1", profile().photoVersion)
        assertEquals("profile-photo:u-1:v2", first)
        assertEquals("profile-photo:u-1:v3", second)
        assertNull(PhotoCache.key("u-1", null))
    }

    @Test
    fun `AC-AUT-014-02 remove the photo`() = runBlocking {
        db.profile().upsert(ana.copy(photoVersion = 2))
        server.enqueue(MockResponse().setResponseCode(204))
        assertEquals(OnlineChange.Done, editor.removePhoto())
        assertNull(profile().photoVersion)
        assertEquals("avatar_fox", profile().profileIcon)
        assertEquals("DELETE", server.takeRequest().method)
    }

    @Test
    fun `AC-AUT-014-03 too large`() = runBlocking {
        val huge = beach.copy(sizeBytes = 12L * 1024 * 1024)
        assertEquals(OnlineChange.Rejected("BR-AUT-011", "size"), editor.setPhoto(huge, 0, 0, encoder))
        assertNull(encoded)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `AC-AUT-014-04 offline`() = runBlocking {
        online = false
        assertEquals(false, editor.photoChangesAvailable())
        assertEquals(OnlineChange.Offline, editor.setPhoto(beach, 0, 0, encoder))
        assertEquals(OnlineChange.Offline, editor.removePhoto())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `DEC-099 HEIC only from Android 9`() {
        val heic = beach.copy(mimeType = "image/heic", header = Headers.heic)
        assertTrue(editor.checkPhoto(heic) is RuleResult.Ok)
        val old = ProfileEditor(db, Outbox(db.outbox()), clock, ApiClient(OkHttpClient(), ApiEndpoint("http://localhost"), { null }, clock), identity, { true }, 27)
        // AC-AUT-014-08: a message of its own, not a general error.
        assertEquals("unsupported_device", (old.checkPhoto(heic) as RuleResult.Rejected).violation.detail)
        assertEquals("format", (editor.checkPhoto(beach.copy(header = Headers.ftyp("mif1", "avif"))) as RuleResult.Rejected).violation.detail)
    }

    @Test
    fun `AC-AUT-014-07 the picker's type is not trusted - a PNG called JPEG is a picture, a page called JPEG is not`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"photoVersion":1}"""))
        assertEquals(OnlineChange.Done, editor.setPhoto(beach.copy(mimeType = "image/jpeg", header = Headers.png), 0, 0, encoder))
        val page = beach.copy(header = "<html><script>alert(1)</script>".toByteArray())
        assertEquals(OnlineChange.Rejected("BR-AUT-011", "content"), editor.setPhoto(page, 0, 0, encoder))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `AC-AUT-014-10 an image that declares too many pixels is refused before it is decoded`() = runBlocking {
        val giant = PhotoSource("image/png", 69, 30_000, 30_000, Headers.png)
        assertEquals(OnlineChange.Rejected("BR-AUT-011", "pixels"), editor.setPhoto(giant, 0, 0, encoder))
        assertNull(encoded)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `AC-AUT-014-13 a photo that cannot be made light enough, or read, says so and nothing is sent`() = runBlocking {
        assertEquals(OnlineChange.Rejected("BR-AUT-011", "compression"), editor.setPhoto(beach, 0, 0) { EncodedPhoto.Refused("compression") })
        assertEquals(OnlineChange.Rejected("BR-AUT-011", "format"), editor.setPhoto(beach, 0, 0) { EncodedPhoto.Refused("format") })
        // An encoder that would send metadata or something that is not the stored form is stopped on the device.
        val withExif = WebpSamples.vp8x(512, 512, 0, WebpSamples.chunk("EXIF", "GPS".toByteArray()))
        assertEquals(OnlineChange.Rejected("BR-AUT-011", "metadata"), editor.setPhoto(beach, 0, 0) { EncodedPhoto.Done(withExif) })
        assertEquals(OnlineChange.Failed, editor.setPhoto(beach, 0, 0) { error("decoder broke") })
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `AC-AUT-014-11 the server's reason for refusing a photo reaches the user`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(422).setBody("""{"ruleId":"BR-AUT-011","messageKey":"error.br_aut_011.animated"}"""))
        assertEquals(OnlineChange.Rejected("BR-AUT-011", "animated"), editor.setPhoto(beach, 0, 0, encoder))
        server.enqueue(MockResponse().setResponseCode(422).setBody("not json"))
        assertEquals(OnlineChange.Rejected("BR-AUT-011", "format"), editor.setPhoto(beach, 0, 0, encoder))
        server.enqueue(MockResponse().setResponseCode(413))
        assertEquals(OnlineChange.Rejected("BR-AUT-011", "size"), editor.setPhoto(beach, 0, 0, encoder))
        server.enqueue(MockResponse().setResponseCode(500))
        assertEquals(OnlineChange.Failed, editor.setPhoto(beach, 0, 0, encoder))
        server.enqueue(MockResponse().setResponseCode(200).setBody("no version"))
        assertEquals(OnlineChange.Done, editor.setPhoto(beach, 0, 0, encoder))
        assertNull(profile().photoVersion)
        server.enqueue(MockResponse().setResponseCode(500))
        assertEquals(OnlineChange.Failed, editor.removePhoto())
    }

    @Test
    fun `AC-AUT-006-01 other devices unaffected`() = runBlocking {
        val signOut = SignOut(db) { signedOut = true }
        assertEquals(SignOutResult.SignedOut, signOut.request(confirmed = false))
        assertTrue(signedOut)
        // Only this device: the server is not called, so the sessions of the other phone stay.
        assertEquals(0, server.requestCount)
        assertNull(db.profile().get())
    }

    @Test
    fun `AC-AUT-006-02 pending warning`() = runBlocking {
        editor.changeNames("Anita", "Pérez")
        editor.changeIcon("avatar_owl")
        val signOut = SignOut(db) { signedOut = true }
        assertEquals(SignOutResult.ConfirmLoss(2), signOut.request(confirmed = false))
        assertEquals(false, signedOut)
        assertEquals(2, db.outbox().count())
        assertEquals(SignOutResult.SignedOut, signOut.request(confirmed = true))
        assertEquals(0, db.outbox().count())
    }

    @Test
    fun `BR-XCT-009 the server's other answers and a missing profile`() = runBlocking {
        assertEquals("BR-AUT-001", (editor.changeCountry("co1") as com.yourfinanceapp.rules.RuleResult.Rejected).violation.ruleId)
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(500))
        assertEquals(OnlineChange.Failed, editor.changeUsername("ana.nueva"))
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(500))
        assertEquals(OnlineChange.Failed, editor.setPhoto(beach, 0, 0, encoder))
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(500))
        assertEquals(OnlineChange.Failed, editor.removePhoto())
        identity.reachable = false
        assertEquals(OnlineChange.Offline, editor.changeEmail("ana.new@example.com", confirmed = true))
        online = false
        assertEquals(OnlineChange.Offline, editor.changeEmail("ana.new@example.com", confirmed = true))
        online = true
        identity.reachable = true
        // Without a profile on the device, local changes are refused and online ones change nothing here.
        db.openHelper.writableDatabase.execSQL("delete from profile")
        assertEquals("BR-AUT-006", (editor.changeIcon("avatar_owl") as com.yourfinanceapp.rules.RuleResult.Rejected).violation.ruleId)
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(200).setBody("{}"))
        assertEquals(OnlineChange.Done, editor.changeUsername("ana.nueva"))
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(204))
        assertEquals(OnlineChange.Done, editor.removePhoto())
        server.shutdown()
        assertEquals(OnlineChange.Offline, editor.changeUsername("ana.otra"))
        assertEquals(OnlineChange.Offline, editor.removePhoto())
    }

    @Test
    fun `DEC-159 the session ends before the data goes, and the Google account is forgotten`() = kotlinx.coroutines.runBlocking {
        db.profile().upsert(com.yourfinanceapp.app.core.db.ProfileEntity(userId = "me", username = "ana", firstName = "Ana", lastName = "R", email = "a@x.co", country = "CO", profileIcon = "avatar_fox", photoVersion = null))
        var profileWhenSignedOut: Boolean? = null
        var forgotten = false
        val traces = object : AccountTraces {
            override suspend fun forgetCredentials() { forgotten = true }
            override suspend fun forgetDevice() = Unit
            override fun clearLocal() = Unit
        }
        val signOut = SignOut(db, traces, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)) { profileWhenSignedOut = kotlinx.coroutines.runBlocking { db.profile().get() != null } }
        assertEquals(SignOutResult.SignedOut, signOut.request(confirmed = true))
        // Signed out while the data was still there: no download can bring the profile back after the tables empty.
        assertEquals(true, profileWhenSignedOut)
        assertEquals(true, forgotten)
        assertEquals(null, db.profile().get())
    }

    @Test
    fun `DEC-159 signing out never hangs on a server or a Google account that does not answer`() = kotlinx.coroutines.runBlocking {
        db.profile().upsert(com.yourfinanceapp.app.core.db.ProfileEntity(userId = "me", username = "ana", firstName = "Ana", lastName = "R", email = "a@x.co", country = "CO", profileIcon = "avatar_fox", photoVersion = null))
        val traces = object : AccountTraces {
            override suspend fun forgetCredentials() { kotlinx.coroutines.awaitCancellation() }
            override suspend fun forgetDevice() { kotlinx.coroutines.awaitCancellation() }
            override fun clearLocal() = Unit
        }
        var signedOut = false
        val started = System.currentTimeMillis()
        assertEquals(SignOutResult.SignedOut, SignOut(db, traces) { signedOut = true }.request(confirmed = true))
        // Out after the server's short wait, not after the Google account (that goes on in the background).
        assertTrue(System.currentTimeMillis() - started < SignOut.DEVICE_WAIT_MS + 2_000)
        assertTrue(signedOut)
        assertEquals(null, db.profile().get())
    }

    @Test
    fun `DEC-159 signing out does not wait for a server call that ignores cancellation`() = kotlinx.coroutines.runBlocking {
        db.profile().upsert(com.yourfinanceapp.app.core.db.ProfileEntity(userId = "me", username = "ana", firstName = "Ana", lastName = "R", email = "a@x.co", country = "CO", profileIcon = "avatar_fox", photoVersion = null))
        val traces = object : AccountTraces {
            override suspend fun forgetCredentials() = Unit
            // A blocking call, as a stuck HTTP request is: cancellation does not stop it.
            override suspend fun forgetDevice() { Thread.sleep(15_000) }
            override fun clearLocal() = Unit
        }
        val started = System.currentTimeMillis()
        assertEquals(SignOutResult.SignedOut, SignOut(db, traces) {}.request(confirmed = true))
        assertTrue(System.currentTimeMillis() - started < SignOut.DEVICE_WAIT_MS + 2_000)
        assertEquals(null, db.profile().get())
    }
}

/** The app's texts in Spanish. */
fun spanish(context: android.content.Context): android.content.Context =
    context.createConfigurationContext(android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag("es")) 
})
