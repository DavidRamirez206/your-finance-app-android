package com.yourfinanceapp.app.auth

import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.core.guardedSuspend
import androidx.room.withTransaction
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.db.ProfileEntity
import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.auth.Credentials
import com.yourfinanceapp.rules.auth.ProfileIcons
import com.yourfinanceapp.rules.auth.ProfilePhotos
import com.yourfinanceapp.rules.auth.Square
import com.yourfinanceapp.rules.text.Usernames
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The picked image, as the device describes it before reading its pixels. [header] is the start of the file
 * (ProfilePhotos.HEADER_BYTES): its signature must match [mimeType], so a file only named as a picture is
 * refused (DEC-132).
 */
class PhotoSource(val mimeType: String?, val sizeBytes: Long, val width: Int, val height: Int, val header: ByteArray) {
    fun copy(mimeType: String? = this.mimeType, sizeBytes: Long = this.sizeBytes, header: ByteArray = this.header) =
        PhotoSource(mimeType, sizeBytes, width, height, header)
}

/** Crops the chosen square, reduces it to 512 × 512 and encodes it as WebP of at most 1 MB (ADR-0020). */
fun interface PhotoEncoder {
    suspend fun encode(square: Square): EncodedPhoto
}

/**
 * DEC-134: each user has one photo that is overwritten, so whatever keeps a copy (the image cache of the
 * screens, the disk) must tell the new one from the old: the key carries the photo's version, which changes
 * with every upload and reaches every device in the change feed. No version, no photo, no key.
 */
object PhotoCache {
    fun key(userId: String, photoVersion: Int?): String? = photoVersion?.let { "profile-photo:$userId:v$it" }
}

/** How encoding the photo ended; [Refused.reason] is a reason of BR-AUT-011 (format, pixels, compression). */
sealed interface EncodedPhoto {
    class Done(val webp: ByteArray) : EncodedPhoto

    data class Refused(val reason: String) : EncodedPhoto
}

/** How an online profile change ended. */
sealed interface OnlineChange {
    data object Done : OnlineChange

    data class Rejected(val ruleId: String, val detail: String?) : OnlineChange

    /** BR-XCT-009: needs a connection; nothing was changed. */
    data object Offline : OnlineChange

    /** Nothing was done yet: the user must first accept [notice] (DEC-103). */
    data class ConfirmFirst(val notice: AuthNotice) : OnlineChange

    data object Failed : OnlineChange
}

/**
 * Editing the profile (FR-AUT-008 to FR-AUT-014). Names, country and profile icon change offline, through
 * the outbox; the username, the email and the photo need the server.
 */
class ProfileEditor(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    private val api: ApiClient,
    private val accounts: PasswordAccounts,
    private val isOnline: () -> Boolean,
    private val sdk: Int,
) {
    fun observe(): Flow<ProfileEntity?> = db.profile().observe()

    /** FR-AUT-008, BR-AUT-002. */
    suspend fun changeNames(firstName: String, lastName: String): RuleResult<String> {
        val names = Credentials.checkNames(firstName, lastName)
        if (names is RuleResult.Rejected) return names.let { RuleResult.rejected(it.violation.ruleId, it.violation.detail) }
        val (first, last) = (names as RuleResult.Ok).value
        return change({ copy(firstName = first, lastName = last) }) { put("firstName", first); put("lastName", last) }
    }

    /** FR-AUT-012: only the defaults of new things follow the country; nothing else changes. */
    suspend fun changeCountry(country: String): RuleResult<String> {
        val code = country.trim().uppercase()
        if (!code.matches(Regex("[A-Z]{2}"))) return RuleResult.rejected("BR-AUT-001", "country")
        return change({ copy(country = code) }) { put("country", code) }
    }

    /** FR-AUT-010. */
    suspend fun changeIcon(icon: String): RuleResult<String> {
        if (!ProfileIcons.isProfileIcon(icon)) return RuleResult.rejected("FR-AUT-010", "profile_icon")
        return change({ copy(profileIcon = icon) }) { put("profileIcon", icon) }
    }

    private suspend fun change(update: ProfileEntity.() -> ProfileEntity, field: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): RuleResult<String> =
        safely("profile.update") {
            val current = db.profile().get() ?: return@safely RuleResult.rejected("BR-AUT-006", "profile")
            val time = clock.now()
            db.withTransaction {
                db.profile().upsert(current.update())
                outbox.enqueue(COMMAND, ENTITY, buildJsonObject(field), time)
            }
            RuleResult.ok(ENTITY)
        }

    /** FR-AUT-008, BR-AUT-007: the format is checked here, uniqueness by the server. */
    suspend fun changeUsername(username: String): OnlineChange = guardedSuspend("profile.username", OnlineChange.Failed) {
        val candidate = username.trim()
        if (!Usernames.isValid(candidate)) return@guardedSuspend OnlineChange.Rejected("BR-AUT-007", "username")
        if (!isOnline()) return@guardedSuspend OnlineChange.Offline
        val answer = api.put("/v1/profile/username", buildJsonObject { put("username", candidate) }.toString())
        return@guardedSuspend when (answer.code) {
            200 -> {
                db.profile().get()?.let { db.profile().upsert(it.copy(username = candidate)) }
                OnlineChange.Done
            }
            422 -> OnlineChange.Rejected("BR-AUT-007", "username")
            ApiAnswer.NETWORK -> OnlineChange.Offline
            else -> OnlineChange.Failed
        }
    }

    /**
     * FR-AUT-009, BR-AUT-009: a link goes to the new email; the old one stays in use until the link is
     * used, and the server takes the new one from the next session.
     */
    suspend fun changeEmail(newEmail: String, confirmed: Boolean): OnlineChange = guardedSuspend("profile.email", OnlineChange.Failed) {
        val checked = Credentials.checkEmail(newEmail)
        if (checked is RuleResult.Rejected) return@guardedSuspend OnlineChange.Rejected(checked.violation.ruleId, checked.violation.detail)
        if (!isOnline()) return@guardedSuspend OnlineChange.Offline
        // DEC-103: verifying the new email ends every session; the user accepts that first.
        if (!confirmed) return@guardedSuspend OnlineChange.ConfirmFirst(AuthNotice.EMAIL_CHANGE_SIGNS_OUT)
        return@guardedSuspend when (accounts.changeEmail((checked as RuleResult.Ok).value)) {
            IdentityOutcome.OK -> OnlineChange.Done
            IdentityOutcome.EMAIL_IN_USE -> OnlineChange.Rejected("BR-AUT-001", "email")
            IdentityOutcome.OFFLINE -> OnlineChange.Offline
            else -> OnlineChange.Failed
        }
    }

    /** AC-AUT-014-04: setting or removing the photo is offered only with a connection. */
    fun photoChangesAvailable(): Boolean = isOnline()

    /** BR-AUT-011: whether the picked image can be used, before it is placed in the circle. */
    fun checkPhoto(source: PhotoSource): RuleResult<Unit> = when (val content = ProfilePhotos.checkSource(source.sizeBytes, sdk, source.header)) {
        is RuleResult.Rejected -> content
        is RuleResult.Ok -> ProfilePhotos.checkPixels(source.width, source.height)
    }

    /** FR-AUT-014, DEC-100: [left] and [top] are where the user left the photo in the circle. */
    suspend fun setPhoto(source: PhotoSource, left: Int, top: Int, encoder: PhotoEncoder): OnlineChange = guardedSuspend("profile.photo", OnlineChange.Failed) {
        val checked = checkPhoto(source)
        if (checked is RuleResult.Rejected) return@guardedSuspend OnlineChange.Rejected(checked.violation.ruleId, checked.violation.detail)
        if (!isOnline()) return@guardedSuspend OnlineChange.Offline
        val bytes = when (val encoded = encoder.encode(ProfilePhotos.crop(source.width, source.height, left, top))) {
            is EncodedPhoto.Refused -> return@guardedSuspend OnlineChange.Rejected("BR-AUT-011", encoded.reason)
            is EncodedPhoto.Done -> encoded.webp
        }
        // The same check the server makes: nothing that would be refused there is sent.
        (ProfilePhotos.checkStored(bytes) as? RuleResult.Rejected)?.let { return@guardedSuspend OnlineChange.Rejected("BR-AUT-011", it.violation.detail) }
        val answer = api.put("/v1/profile/photo", bytes, "image/webp")
        return@guardedSuspend when (answer.code) {
            200 -> {
                val version = runCatching { Json.parseToJsonElement(answer.body).jsonObject.getValue("photoVersion").jsonPrimitive.int }.getOrNull()
                db.profile().get()?.let { db.profile().upsert(it.copy(photoVersion = version)) }
                OnlineChange.Done
            }
            413 -> OnlineChange.Rejected("BR-AUT-011", "size")
            // The server says why: the reason is the last part of its message key.
            422 -> OnlineChange.Rejected(
                "BR-AUT-011",
                runCatching { Json.parseToJsonElement(answer.body).jsonObject.getValue("messageKey").jsonPrimitive.content.substringAfterLast('.') }.getOrDefault("format"),
            )
            ApiAnswer.NETWORK -> OnlineChange.Offline
            else -> OnlineChange.Failed
        }
    }

    /** FR-AUT-014: the profile icon shows again. */
    suspend fun removePhoto(): OnlineChange = guardedSuspend("profile.photo", OnlineChange.Failed) {
        if (!isOnline()) return@guardedSuspend OnlineChange.Offline
        return@guardedSuspend when (api.delete("/v1/profile/photo").code) {
            204 -> {
                db.profile().get()?.let { db.profile().upsert(it.copy(photoVersion = null)) }
                OnlineChange.Done
            }
            ApiAnswer.NETWORK -> OnlineChange.Offline
            else -> OnlineChange.Failed
        }
    }

    companion object {
        const val COMMAND = "UpdateProfile"

        /** The outbox entity of profile changes, so the download keeps them while they wait. */
        const val ENTITY = "profile"
    }
}

/** How a sign-out request ended (FR-AUT-006). */
sealed interface SignOutResult {
    data object SignedOut : SignOutResult

    /** AC-AUT-006-02: [pending] changes were not uploaded and would be lost; the user confirms first. */
    data class ConfirmLoss(val pending: Int) : SignOutResult
}

/** What signing out removes besides the device's database (DEC-159). */
interface AccountTraces {
    /** The account chosen with Google is forgotten, so the next sign-in asks which account to use. */
    suspend fun forgetCredentials() = Unit

    /** While still signed in: the server forgets this installation and its push token is dropped. */
    suspend fun forgetDevice()

    /** FR-AUT-016: the session ended by itself: no push reaches the phone and none stays shown. */
    suspend fun silence() = Unit

    /** The app lock, the registration kept for the email, the notifications shown and what lives in memory. */
    fun clearLocal()

    companion object {
        val NONE = object : AccountTraces {
            override suspend fun forgetDevice() = Unit
            override fun clearLocal() = Unit
        }
    }
}

/**
 * Signing out on this device only (FR-AUT-006): other devices stay signed in. Nothing of the account stays
 * on the device for the next one (DEC-159): the database is emptied and compacted, so its rows are not left
 * in free pages, and every other trace goes too; only the language stays (DEC-222). Changes still waiting are
 * lost; with any, the user confirms first.
 */
class SignOut(
    private val db: AppDatabase,
    private val traces: AccountTraces = AccountTraces.NONE,
    /** Where the cleaning runs, whatever happens to the screen that asked (it also compacts and forgets the Google account). */
    private val background: kotlinx.coroutines.CoroutineScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
    private val signOut: () -> Unit,
) {
    suspend fun request(confirmed: Boolean): SignOutResult {
        // When the queue cannot be read, the user is asked as if changes were waiting: nothing is lost unasked.
        val pending = guardedSuspend("signOut.count", -1) { db.outbox().count() }
        if (pending != 0 && !confirmed) return SignOutResult.ConfirmLoss(maxOf(pending, 0))
        // Each step on its own, and none may keep the user waiting: telling the server is given a few seconds
        // (without a connection it is skipped; the server forgets the device when its token expires).
        // It runs apart and is awaited a few seconds at most, so even a step that does not answer to
        // cancellation cannot keep the user waiting; it finishes, or fails, in the background.
        val telling = background.async { guardedSuspend("signOut.device", Unit) { traces.forgetDevice() } }
        kotlinx.coroutines.withTimeoutOrNull(DEVICE_WAIT_MS) { telling.await() }
        // The session ends before the data goes: a download still running can no longer bring the profile
        // back once the tables are empty.
        guarded("signOut", Unit) { signOut() }
        // Room clears only off the main thread; doing it there failed and left the profile in place. The
        // profile going away is what takes the app back to the entry, at once; the screen that asked for this
        // goes with it, so the cleaning runs apart and is finished even if nobody waits for it any more.
        clearDevice()
        return SignOutResult.SignedOut
    }

    /** Removes everything of the account from the device; false when its data is still here. */
    suspend fun clearDevice(): Boolean {
        val cleared = background.async {
            // DEC-222: only the language stays, so the sign-in shows in the one the user reads.
            val language = guardedSuspend("signOut.language", null) { db.preferences().get()?.language }
            val gone = guardedSuspend("signOut.clear", false) { db.clearAllTables(); true }
            if (language != null) guardedSuspend("signOut.language", Unit) { db.preferences().upsert(PreferencesEntity(language = language)) }
            guarded("signOut.local", Unit) { traces.clearLocal() }
            gone
        }.await()
        // What may take long goes on after the user is already out.
        background.launch {
            guardedSuspend("signOut.credentials", Unit) { kotlinx.coroutines.withTimeoutOrNull(CREDENTIALS_WAIT_MS) { traces.forgetCredentials() } }
            guarded("signOut.compact", Unit) {
                val sqlite = db.openHelper.writableDatabase
                sqlite.execSQL("VACUUM")
                // The write-ahead log may still hold pages of the removed rows.
                sqlite.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            }
        }
        return cleared
    }

    companion object {
        const val DEVICE_WAIT_MS = 4_000L
        const val CREDENTIALS_WAIT_MS = 5_000L
    }
}
