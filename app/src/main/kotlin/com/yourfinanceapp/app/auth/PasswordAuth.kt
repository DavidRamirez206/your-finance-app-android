package com.yourfinanceapp.app.auth

import com.yourfinanceapp.app.core.guardedSuspend
import android.content.SharedPreferences
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.auth.Credentials
import com.yourfinanceapp.rules.auth.Registration
import com.yourfinanceapp.rules.auth.ResendCheck
import com.yourfinanceapp.rules.auth.VerificationResends
import java.io.IOException
import java.time.Clock
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.yourfinanceapp.app.core.net.ApiEndpoint

/** How an operation with the identity provider ended. */
enum class IdentityOutcome { OK, EMAIL_IN_USE, WRONG_CREDENTIALS, OFFLINE, FAILED }

/** Email and password accounts at the identity provider (ADR-0010); Firebase in the app, a fake in tests. */
interface PasswordAccounts {
    /** Creates the account and signs it in, unverified (FR-AUT-001). */
    suspend fun create(email: String, password: String): IdentityOutcome

    /** Sends the verification email to the signed-in account (FR-AUT-002, FR-AUT-003). */
    suspend fun sendVerification(): IdentityOutcome

    suspend fun signIn(email: String, password: String): IdentityOutcome

    /** Whether the signed-in account's email is verified, asking the provider again; null when it cannot be asked. */
    suspend fun refreshVerified(): Boolean?

    /** Sends a link to [newEmail]; the email changes only when it is used (BR-AUT-009). */
    suspend fun changeEmail(newEmail: String): IdentityOutcome

    fun signedInEmail(): String?

    fun signOut()
}

/** What the device keeps between registering and verifying, and when it sent verification emails (DEC-097). */
interface AuthDeviceStore {
    fun pending(): PendingRegistration?
    fun savePending(registration: PendingRegistration?)
    fun resends(): List<Instant>
    fun saveResends(times: List<Instant>)
}

/** Registration data waiting for the verification; never the password. */
data class PendingRegistration(val email: String, val firstName: String, val lastName: String, val country: String, val localCurrency: String, val numberFormat: String? = null)

class SharedPreferencesAuthStore(private val prefs: SharedPreferences) : AuthDeviceStore {
    override fun pending(): PendingRegistration? = prefs.getString(PENDING, null)?.let { text ->
        runCatching {
            val o = Json.parseToJsonElement(text).jsonObject
            fun f(k: String) = o.getValue(k).jsonPrimitive.content
            PendingRegistration(f("email"), f("firstName"), f("lastName"), f("country"), f("localCurrency"), o["numberFormat"]?.jsonPrimitive?.content)
        }.getOrNull()
    }

    override fun savePending(registration: PendingRegistration?) {
        val text = registration?.let {
            buildJsonObject {
                put("email", it.email); put("firstName", it.firstName); put("lastName", it.lastName)
                put("country", it.country); put("localCurrency", it.localCurrency)
                it.numberFormat?.let { format -> put("numberFormat", format) }
            }.toString()
        }
        prefs.edit().apply { if (text == null) remove(PENDING) else putString(PENDING, text) }.apply()
    }

    override fun resends(): List<Instant> = prefs.getString(RESENDS, null)?.let { text ->
        runCatching { Json.parseToJsonElement(text).jsonArray.map { Instant.parse(it.jsonPrimitive.content) } }.getOrNull()
    }.orEmpty()

    override fun saveResends(times: List<Instant>) {
        prefs.edit().putString(RESENDS, JsonArray(times.map { JsonPrimitive(it.toString()) }).toString()).apply()
    }

    companion object {
        const val FILE = "authentication"
        private const val PENDING = "pending-registration"
        private const val RESENDS = "verification-resends"
    }
}

/** Where a registration or a sign-in with email and password stands. */
sealed interface PasswordAuthState {
    data class SignedIn(val profile: Profile) : PasswordAuthState

    /** The verification email was sent; the user verifies it and signs in (BR-AUT-006). */
    data object VerificationSent : PasswordAuthState

    /** Signed in at the provider but the email is not verified: nothing else is allowed (BR-AUT-006). */
    data object NotVerified : PasswordAuthState

    /** Verified on another device without the registration data there: names, country and currency are asked. */
    data object NeedsProfile : PasswordAuthState

    /** A field breaks a rule; [field] names it. */
    data class Rejected(val ruleId: String, val field: String?) : PasswordAuthState

    /** BR-AUT-006: wrong email or wrong password, the same answer for both. */
    data object WrongCredentials : PasswordAuthState

    /** FR-AUT-001 A1: "this email cannot be used", nothing more. */
    data object EmailUnavailable : PasswordAuthState

    /** BR-AUT-005: another email can be asked for at [retryAt]. */
    data class TryLater(val retryAt: Instant) : PasswordAuthState

    /** The device has no connection (BR-XCT-009). */
    data object Offline : PasswordAuthState

    /** Connected, but the server or the identity provider did not answer. */
    data object Unavailable : PasswordAuthState
}

/**
 * Registration with email and password and sign-in (FR-AUT-001 to FR-AUT-004, BR-AUT-001 to BR-AUT-006).
 * The account exists at the identity provider from the start, but the profile is created only once the
 * email is verified; until then the registration data waits on this device.
 */
class PasswordAuth(
    private val accounts: PasswordAccounts,
    private val profiles: ProfileApi,
    private val store: AuthDeviceStore,
    private val clock: Clock,
    private val isOnline: () -> Boolean,
) {
    suspend fun register(input: Registration, numberFormat: String? = null): PasswordAuthState = guardedSuspend("auth.register", PasswordAuthState.Unavailable) {
        val checked = when (val result = Credentials.checkRegistration(input)) {
            is RuleResult.Rejected -> return@guardedSuspend PasswordAuthState.Rejected(result.violation.ruleId, result.violation.detail)
            is RuleResult.Ok -> result.value
        }
        if (!isOnline()) return@guardedSuspend PasswordAuthState.Offline
        return@guardedSuspend when (accounts.create(checked.email, checked.password)) {
            IdentityOutcome.OK -> {
                store.savePending(PendingRegistration(checked.email, checked.firstName, checked.lastName, checked.country!!, checked.localCurrency!!, numberFormat))
                when (accounts.sendVerification()) {
                    IdentityOutcome.OK -> {
                        store.saveResends(store.resends() + clock.instant())
                        PasswordAuthState.VerificationSent
                    }
                    // The account exists: the user can ask for the email again.
                    else -> PasswordAuthState.NotVerified
                }
            }
            IdentityOutcome.EMAIL_IN_USE -> PasswordAuthState.EmailUnavailable
            IdentityOutcome.OFFLINE -> PasswordAuthState.Offline
            else -> PasswordAuthState.Unavailable
        }
    }

    /** FR-AUT-003, BR-AUT-005: at most one email every 60 seconds and 5 per hour from this device. */
    fun resendCheck(): ResendCheck = VerificationResends.check(store.resends(), clock.instant())

    suspend fun resendVerification(): PasswordAuthState = guardedSuspend("auth.resend", PasswordAuthState.Unavailable) {
        val now = clock.instant()
        val check = VerificationResends.check(store.resends(), now)
        if (!check.allowed) return@guardedSuspend PasswordAuthState.TryLater(check.retryAt!!)
        if (!isOnline()) return@guardedSuspend PasswordAuthState.Offline
        return@guardedSuspend when (accounts.sendVerification()) {
            IdentityOutcome.OK -> {
                store.saveResends(store.resends().filter { java.time.Duration.between(it, now) < VerificationResends.WINDOW } + now)
                PasswordAuthState.VerificationSent
            }
            IdentityOutcome.OFFLINE -> PasswordAuthState.Offline
            else -> PasswordAuthState.Unavailable
        }
    }

    /** FR-AUT-004: the same answer for an unknown email and a wrong password (BR-AUT-006). */
    suspend fun signIn(email: String, password: String): PasswordAuthState = guardedSuspend("auth.signIn", PasswordAuthState.Unavailable) {
        if (!isOnline()) return@guardedSuspend PasswordAuthState.Offline
        return@guardedSuspend when (accounts.signIn(email.trim(), password)) {
            IdentityOutcome.OK -> afterSignIn()
            IdentityOutcome.WRONG_CREDENTIALS, IdentityOutcome.EMAIL_IN_USE -> PasswordAuthState.WrongCredentials
            IdentityOutcome.OFFLINE -> PasswordAuthState.Offline
            IdentityOutcome.FAILED -> PasswordAuthState.Unavailable
        }
    }

    /** After the user says the email is verified, or after any sign-in. */
    suspend fun afterSignIn(): PasswordAuthState = guardedSuspend("auth.afterSignIn", PasswordAuthState.Unavailable) {
        when (accounts.refreshVerified()) {
            null -> return@guardedSuspend PasswordAuthState.Unavailable
            false -> return@guardedSuspend PasswordAuthState.NotVerified
            true -> Unit
        }
        return@guardedSuspend when (val profile = profiles.get()) {
            is ProfileResult.Found -> signedIn(profile.profile)
            ProfileResult.Missing -> completeFromDevice() ?: PasswordAuthState.NeedsProfile
            is ProfileResult.Rejected -> PasswordAuthState.Rejected(profile.ruleId, profile.field)
            ProfileResult.Unavailable -> PasswordAuthState.Unavailable
        }
    }

    /** NeedsProfile: the user gives names, country and local currency again. */
    suspend fun completeProfile(firstName: String, lastName: String, country: String, localCurrency: String, numberFormat: String? = null): PasswordAuthState = guardedSuspend("auth.completeProfile", PasswordAuthState.Unavailable) {
        val names = Credentials.checkNames(firstName, lastName)
        if (names is RuleResult.Rejected) return@guardedSuspend PasswordAuthState.Rejected(names.violation.ruleId, names.violation.detail)
        return@guardedSuspend created(profiles.create(firstName.trim(), lastName.trim(), country, localCurrency, numberFormat))
    }

    /**
     * The registration data this device kept, for the account now signed in; also when a Google sign-in
     * verified the account (BR-AUT-013, BR-AUT-014).
     */
    suspend fun completeFromDevice(): PasswordAuthState? = guardedSuspend("auth.completeFromDevice", null) {
        val pending = store.pending() ?: return@guardedSuspend null
        if (!pending.email.equals(accounts.signedInEmail(), ignoreCase = true)) return@guardedSuspend null
        return@guardedSuspend created(profiles.create(pending.firstName, pending.lastName, pending.country, pending.localCurrency, pending.numberFormat))
    }

    private fun created(result: ProfileResult): PasswordAuthState = when (result) {
        is ProfileResult.Found -> signedIn(result.profile)
        is ProfileResult.Rejected -> PasswordAuthState.Rejected(result.ruleId, result.field)
        ProfileResult.Missing -> PasswordAuthState.NotVerified
        ProfileResult.Unavailable -> PasswordAuthState.Unavailable
    }

    private fun signedIn(profile: Profile): PasswordAuthState {
        store.savePending(null)
        return PasswordAuthState.SignedIn(profile)
    }
}

/** `POST /v1/password-recovery` (FR-AUT-005, ADR-0026): without a session, always the same answer. */
class PasswordRecovery(
    private val client: OkHttpClient,
    private val endpoint: ApiEndpoint,
    private val isOnline: () -> Boolean,
) {
    /** True when the request reached the server; the user is told the email arrives if the account has a password. */
    suspend fun request(email: String): Boolean = guardedSuspend("auth.recovery", false) {
        val checked = Credentials.checkEmail(email)
        if (checked is RuleResult.Rejected || !isOnline() || !endpoint.usable()) return@guardedSuspend false
        val body = buildJsonObject { put("email", (checked as RuleResult.Ok).value) }.toString()
        val request = Request.Builder().url(endpoint.url() + "/v1/password-recovery").post(body.toRequestBody("application/json".toMediaType())).build()
        return@guardedSuspend withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { it.code == 204 }
            } catch (e: IOException) {
                false
            } catch (e: IllegalArgumentException) {
                false
            }
        }
    }
}

