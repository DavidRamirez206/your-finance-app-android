package com.yourfinanceapp.app.auth

import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Who the identity provider says is signed in. [isNewUser] is false when the Google account reached an
 * account that already existed; [hasPassword] tells whether that account still signs in with a password.
 */
data class SignedInIdentity(val email: String?, val displayName: String?, val isNewUser: Boolean = true, val hasPassword: Boolean = false)

/** How choosing a Google account ended. */
sealed interface GoogleSignInResult {
    data class SignedIn(val identity: SignedInIdentity) : GoogleSignInResult
    data object Cancelled : GoogleSignInResult

    /** The app has no Firebase configuration, or the Google provider is not enabled for it. */
    data object NotConfigured : GoogleSignInResult
    data class Failed(val reason: String) : GoogleSignInResult
}

/** The user's profile as the backend holds it. */
data class Profile(val id: String, val username: String, val firstName: String, val lastName: String, val email: String, val country: String, val localCurrency: String)

sealed interface ProfileResult {
    data class Found(val profile: Profile) : ProfileResult

    /** Signed in, but the account does not exist yet (BR-AUT-012). */
    data object Missing : ProfileResult
    data class Rejected(val ruleId: String, val field: String?) : ProfileResult
    data object Unavailable : ProfileResult
}

/** `GET /v1/profile` and `POST /v1/profile`; [language] is the one chosen on the device (BR-AUT-010). */
class ProfileApi(private val api: ApiClient, private val language: () -> String? = { null }) {
    suspend fun get(): ProfileResult = read(api.get("/v1/profile"))

    suspend fun create(firstName: String, lastName: String, country: String, localCurrency: String, numberFormat: String? = null): ProfileResult =
        read(
            api.post(
                "/v1/profile",
                buildJsonObject {
                    put("firstName", firstName)
                    put("lastName", lastName)
                    put("country", country)
                    put("localCurrency", localCurrency)
                    // DEC-207: chosen at registration; the server keeps its default otherwise.
                    numberFormat?.let { put("numberFormat", it) }
                    language()?.let { put("language", it) }
                }.toString(),
            ),
        )

    private fun read(answer: ApiAnswer): ProfileResult = try {
        when (answer.code) {
            200, 201 -> ProfileResult.Found(profile(Json.parseToJsonElement(answer.body).jsonObject))
            403 -> ProfileResult.Missing
            422 -> Json.parseToJsonElement(answer.body).jsonObject.let {
                ProfileResult.Rejected(it.getValue("ruleId").jsonPrimitive.content, it["field"]?.jsonPrimitive?.content)
            }
            else -> ProfileResult.Unavailable.also { android.util.Log.w("YourFinanceApp", "profile: HTTP ${answer.code}") }
        }
    } catch (e: RuntimeException) {
        ProfileResult.Unavailable
    }

    private fun profile(json: JsonObject) = Profile(
        id = json.getValue("id").jsonPrimitive.content, username = json.getValue("username").jsonPrimitive.content,
        firstName = json.getValue("firstName").jsonPrimitive.content, lastName = json.getValue("lastName").jsonPrimitive.content,
        email = json.getValue("email").jsonPrimitive.content, country = json.getValue("country").jsonPrimitive.content,
        localCurrency = json.getValue("localCurrency").jsonPrimitive.content,
    )
}

/** Where a sign-in with Google stands (FR-AUT-015). */
sealed interface SignInState {
    /**
     * [passwordReplaced]: Google took over a registration that was never verified and the identity
     * provider removed its password; the user is told so (DEC-101, [AuthNotice.PASSWORD_REPLACED]).
     */
    data class SignedIn(val profile: Profile, val passwordReplaced: Boolean = false) : SignInState

    /** First sign-in: country and local currency are needed; the names from Google are proposed (BR-AUT-012). */
    data class NeedsProfile(val firstName: String, val lastName: String, val passwordReplaced: Boolean = false) : SignInState
    data class Rejected(val ruleId: String, val field: String?) : SignInState
    data object Cancelled : SignInState
    data object NotConfigured : SignInState

    /** Google or the identity provider refused or failed; [reason] is logged, never shown. */
    data class GoogleFailed(val reason: String) : SignInState

    /** Signing in needs the server (BR-XCT-009): it did not answer. */
    data object Unavailable : SignInState
}

/**
 * Sign in with Google (FR-AUT-015). An existing account, also one created with a password for the same
 * email, is entered directly (BR-AUT-013); otherwise the account is created once the user gives country
 * and local currency (BR-AUT-012).
 */
class GoogleSignInFlow(private val profiles: ProfileApi, private val store: AuthDeviceStore? = null) {

    /** [chooseAccount] shows the Google account chooser and signs in with the chosen account. */
    suspend fun start(chooseAccount: suspend () -> GoogleSignInResult): SignInState = guardedSuspend("signIn.start", SignInState.Unavailable) {
        when (val result = chooseAccount()) {
            GoogleSignInResult.Cancelled -> SignInState.Cancelled
            GoogleSignInResult.NotConfigured -> SignInState.NotConfigured
            is GoogleSignInResult.Failed -> {
                android.util.Log.w("YourFinanceApp", "Google sign-in failed: ${result.reason}")
                SignInState.GoogleFailed(result.reason)
            }
            is GoogleSignInResult.SignedIn -> when (val profile = profiles.get()) {
                is ProfileResult.Found -> SignInState.SignedIn(profile.profile)
                ProfileResult.Missing -> {
                    // An account that existed, has no profile and lost its password: an unverified registration.
                    val replaced = !result.identity.isNewUser && !result.identity.hasPassword
                    when (val done = fromDevice(result.identity.email)) {
                        is SignInState.SignedIn -> done.copy(passwordReplaced = replaced)
                        null -> proposedNames(result.identity.displayName).let { (first, last) -> SignInState.NeedsProfile(first, last, replaced) }
                        else -> done
                    }
                }
                is ProfileResult.Rejected -> SignInState.Rejected(profile.ruleId, profile.field)
                ProfileResult.Unavailable -> SignInState.Unavailable
            }
        }
    }

    /**
     * AC-AUT-015-05: a registration with a password that was never verified; Google verified the email, so
     * the data this device kept completes it.
     */
    private suspend fun fromDevice(email: String?): SignInState? {
        val pending = store?.pending()?.takeIf { email != null && it.email.equals(email, ignoreCase = true) } ?: return null
        return complete(pending.firstName, pending.lastName, pending.country, pending.localCurrency)
    }

    suspend fun complete(firstName: String, lastName: String, country: String, localCurrency: String): SignInState = guardedSuspend("signIn.complete", SignInState.Unavailable) {
        when (val result = profiles.create(firstName, lastName, country, localCurrency)) {
            is ProfileResult.Found -> SignInState.SignedIn(result.profile).also { store?.savePending(null) }
            is ProfileResult.Rejected -> SignInState.Rejected(result.ruleId, result.field)
            ProfileResult.Missing, ProfileResult.Unavailable -> SignInState.Unavailable
        }
    }

    companion object {
        /** "Ana Pérez Gómez" → "Ana" and "Pérez Gómez"; the user can correct them. */
        fun proposedNames(displayName: String?): Pair<String, String> {
            val words = displayName.orEmpty().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            return words.firstOrNull().orEmpty() to words.drop(1).joinToString(" ")
        }
    }
}
