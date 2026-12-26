package com.yourfinanceapp.app.auth

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.yourfinanceapp.app.settings.domain.SignInAgain
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.yourfinanceapp.app.core.sync.TokenSource
import kotlinx.coroutines.tasks.await

/**
 * The session, kept by Firebase Authentication (ADR-0010). Signing in with Google picks the account
 * with the system's credential chooser and exchanges its Google ID token for a Firebase session; a
 * Google account whose email already has a password account is linked to it by Firebase (BR-AUT-013).
 */
class FirebaseIdentity(private val context: Context) : TokenSource, PasswordAccounts {
    private fun auth(): FirebaseAuth? = if (FirebaseApp.getApps(context).isEmpty()) null else FirebaseAuth.getInstance()

    override suspend fun idToken(): String? = try {
        auth()?.currentUser?.getIdToken(false)?.await()?.token
    } catch (e: FirebaseException) {
        null
    }

    fun current(): SignedInIdentity? = auth()?.currentUser?.let { SignedInIdentity(it.email, it.displayName) }

    /**
     * BR-SET-008, ADR-0025: signs in again with the password before a deletion; the next token carries
     * the new sign-in time. A Google user signs in again with [signInWithGoogle].
     */
    suspend fun signInAgainWithPassword(password: String): SignInAgain {
        val email = auth()?.currentUser?.email ?: return SignInAgain.FAILED
        val outcome = attempt { auth ->
            auth.currentUser?.run {
                reauthenticate(EmailAuthProvider.getCredential(email, password)).await()
                getIdToken(true).await()
            }
        }
        return when (outcome) {
            IdentityOutcome.OK -> SignInAgain.OK
            IdentityOutcome.WRONG_CREDENTIALS -> SignInAgain.WRONG_PASSWORD
            IdentityOutcome.OFFLINE -> SignInAgain.OFFLINE
            else -> SignInAgain.FAILED
        }
    }

    /** True when the session uses a password; a Google user has none (DEC-094). */
    fun hasPassword(): Boolean = auth()?.currentUser?.providerData?.any { it.providerId == EmailAuthProvider.PROVIDER_ID } == true

    override fun signOut() {
        auth()?.signOut()
    }

    override fun signedInEmail(): String? = auth()?.currentUser?.email

    private suspend fun attempt(block: suspend (FirebaseAuth) -> Unit): IdentityOutcome {
        val auth = auth() ?: return IdentityOutcome.FAILED
        return try {
            block(auth)
            IdentityOutcome.OK
        } catch (e: FirebaseAuthUserCollisionException) {
            IdentityOutcome.EMAIL_IN_USE
        } catch (e: FirebaseAuthInvalidCredentialsException) {
            IdentityOutcome.WRONG_CREDENTIALS
        } catch (e: FirebaseAuthInvalidUserException) {
            IdentityOutcome.WRONG_CREDENTIALS
        } catch (e: FirebaseNetworkException) {
            IdentityOutcome.OFFLINE
        } catch (e: FirebaseException) {
            IdentityOutcome.FAILED
        }
    }

    override suspend fun create(email: String, password: String): IdentityOutcome =
        attempt { it.createUserWithEmailAndPassword(email, password).await() }

    override suspend fun sendVerification(): IdentityOutcome =
        attempt { auth -> auth.currentUser?.sendEmailVerification()?.await() ?: throw FirebaseAuthInvalidUserException("ERROR_USER_NOT_FOUND", "signed out") }

    override suspend fun signIn(email: String, password: String): IdentityOutcome =
        attempt { it.signInWithEmailAndPassword(email, password).await() }

    override suspend fun refreshVerified(): Boolean? {
        val user = auth()?.currentUser ?: return null
        return try {
            user.reload().await()
            // A new token carries email_verified, which the backend checks (BR-AUT-006).
            if (user.isEmailVerified) user.getIdToken(true).await()
            user.isEmailVerified
        } catch (e: FirebaseException) {
            null
        }
    }

    override suspend fun changeEmail(newEmail: String): IdentityOutcome =
        attempt { auth -> auth.currentUser?.verifyBeforeUpdateEmail(newEmail)?.await() ?: throw FirebaseAuthInvalidUserException("ERROR_USER_NOT_FOUND", "signed out") }

    /**
     * BR-AUT-016, DEC-094: a Google user signs in again with the same Google account before a deletion;
     * another account or cancelling deletes nothing.
     */
    suspend fun signInAgainWithGoogle(activity: Activity): SignInAgain {
        val user = auth()?.currentUser ?: return SignInAgain.CANCELLED
        val idToken = when (val choice = chooseGoogleAccount(activity)) {
            is GoogleChoice.Chosen -> choice.idToken
            GoogleChoice.Cancelled -> return SignInAgain.CANCELLED
            GoogleChoice.Unavailable -> return SignInAgain.FAILED
        }
        return try {
            user.reauthenticate(GoogleAuthProvider.getCredential(idToken, null)).await()
            user.getIdToken(true).await()
            SignInAgain.OK
        } catch (e: FirebaseAuthInvalidUserException) {
            // ERROR_USER_MISMATCH: the chosen Google account is another user.
            SignInAgain.OTHER_ACCOUNT
        } catch (e: FirebaseNetworkException) {
            SignInAgain.OFFLINE
        } catch (e: FirebaseException) {
            SignInAgain.FAILED
        }
    }

    private sealed interface GoogleChoice {
        data class Chosen(val idToken: String, val displayName: String?) : GoogleChoice
        data object Cancelled : GoogleChoice
        data object Unavailable : GoogleChoice
    }

    private suspend fun chooseGoogleAccount(activity: Activity): GoogleChoice {
        val clientIdResource = activity.resources.getIdentifier("default_web_client_id", "string", activity.packageName)
        if (clientIdResource == 0) return GoogleChoice.Unavailable
        val option = GetGoogleIdOption.Builder().setServerClientId(activity.getString(clientIdResource)).setFilterByAuthorizedAccounts(false).build()
        return try {
            val credential = CredentialManager.create(activity)
                .getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build()).credential
            if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) return GoogleChoice.Unavailable
            val google = GoogleIdTokenCredential.createFrom(credential.data)
            GoogleChoice.Chosen(google.idToken, google.displayName)
        } catch (e: GetCredentialCancellationException) {
            GoogleChoice.Cancelled
        } catch (e: GetCredentialException) {
            GoogleChoice.Unavailable
        }
    }

    suspend fun signInWithGoogle(activity: Activity): GoogleSignInResult {
        val auth = auth() ?: return GoogleSignInResult.NotConfigured
        // Written by the Firebase configuration when the Google provider is enabled for the app.
        val clientIdResource = activity.resources.getIdentifier("default_web_client_id", "string", activity.packageName)
        if (clientIdResource == 0) return GoogleSignInResult.NotConfigured
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(activity.getString(clientIdResource))
            .setFilterByAuthorizedAccounts(false)
            .build()
        return try {
            val credential = CredentialManager.create(activity)
                .getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build()).credential
            if (credential !is CustomCredential || credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                return GoogleSignInResult.Failed("unexpected_credential")
            }
            val google = GoogleIdTokenCredential.createFrom(credential.data)
            val result = auth.signInWithCredential(GoogleAuthProvider.getCredential(google.idToken, null)).await()
            val user = result.user
            GoogleSignInResult.SignedIn(
                SignedInIdentity(
                    user?.email, user?.displayName ?: google.displayName,
                    isNewUser = result.additionalUserInfo?.isNewUser ?: true,
                    hasPassword = user?.providerData?.any { it.providerId == EmailAuthProvider.PROVIDER_ID } == true,
                ),
            )
        } catch (e: GetCredentialCancellationException) {
            GoogleSignInResult.Cancelled
        } catch (e: GetCredentialException) {
            GoogleSignInResult.Failed(e.type)
        } catch (e: FirebaseException) {
            GoogleSignInResult.Failed("firebase ${(e as? com.google.firebase.auth.FirebaseAuthException)?.errorCode ?: e.javaClass.simpleName}")
        }
    }
}
