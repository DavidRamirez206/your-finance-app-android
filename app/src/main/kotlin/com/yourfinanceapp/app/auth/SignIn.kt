package com.yourfinanceapp.app.auth

import com.yourfinanceapp.app.core.net.ApiAnswer
import com.yourfinanceapp.app.core.net.ApiClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Who the identity provider says is signed in. */
data class SignedInIdentity(val email: String?, val displayName: String?)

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

/** `GET /v1/profile` and `POST /v1/profile`. */
class ProfileApi(private val api: ApiClient) {
    suspend fun get(): ProfileResult = read(api.get("/v1/profile"))

    suspend fun create(firstName: String, lastName: String, country: String, localCurrency: String): ProfileResult =
        read(
            api.post(
                "/v1/profile",
                buildJsonObject {
                    put("firstName", firstName)
                    put("lastName", lastName)
                    put("country", country)
                    put("localCurrency", localCurrency)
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
            else -> ProfileResult.Unavailable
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
    data class SignedIn(val profile: Profile) : SignInState

    /** First sign-in: country and local currency are needed; the names from Google are proposed (BR-AUT-012). */
    data class NeedsProfile(val firstName: String, val lastName: String) : SignInState
    data class Rejected(val ruleId: String, val field: String?) : SignInState
    data object Cancelled : SignInState
    data object NotConfigured : SignInState

    /** Signing in needs the server (BR-XCT-009). */
    data object Unavailable : SignInState
}

/**
 * Sign in with Google (FR-AUT-015). An existing account, also one created with a password for the same
 * email, is entered directly (BR-AUT-013); otherwise the account is created once the user gives country
 * and local currency (BR-AUT-012).
 */
class GoogleSignInFlow(private val profiles: ProfileApi, private val store: AuthDeviceStore? = null) {

    /** [chooseAccount] shows the Google account chooser and signs in with the chosen account. */
    suspend fun start(chooseAccount: suspend () -> GoogleSignInResult): SignInState =
        when (val result = chooseAccount()) {
            GoogleSignInResult.Cancelled -> SignInState.Cancelled
            GoogleSignInResult.NotConfigured -> SignInState.NotConfigured
            is GoogleSignInResult.Failed -> SignInState.Unavailable
            is GoogleSignInResult.SignedIn -> when (val profile = profiles.get()) {
                is ProfileResult.Found -> SignInState.SignedIn(profile.profile)
                ProfileResult.Missing -> fromDevice(result.identity.email)
                    ?: proposedNames(result.identity.displayName).let { (first, last) -> SignInState.NeedsProfile(first, last) }
                is ProfileResult.Rejected -> SignInState.Rejected(profile.ruleId, profile.field)
                ProfileResult.Unavailable -> SignInState.Unavailable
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

    suspend fun complete(firstName: String, lastName: String, country: String, localCurrency: String): SignInState =
        when (val result = profiles.create(firstName, lastName, country, localCurrency)) {
            is ProfileResult.Found -> SignInState.SignedIn(result.profile).also { store?.savePending(null) }
            is ProfileResult.Rejected -> SignInState.Rejected(result.ruleId, result.field)
            ProfileResult.Missing, ProfileResult.Unavailable -> SignInState.Unavailable
        }

    companion object {
        /** "Ana Pérez Gómez" → "Ana" and "Pérez Gómez"; the user can correct them. */
        fun proposedNames(displayName: String?): Pair<String, String> {
            val words = displayName.orEmpty().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            return words.firstOrNull().orEmpty() to words.drop(1).joinToString(" ")
        }
    }
}
