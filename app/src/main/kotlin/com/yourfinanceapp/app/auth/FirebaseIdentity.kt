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
class FirebaseIdentity(private val context: Context) : TokenSource {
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
    suspend fun signInAgainWithPassword(password: String): Boolean {
        val user = auth()?.currentUser ?: return false
        val email = user.email ?: return false
        return try {
            user.reauthenticate(EmailAuthProvider.getCredential(email, password)).await()
            user.getIdToken(true).await()
            true
        } catch (e: FirebaseException) {
            false
        }
    }

    /** True when the session uses a password; a Google user has none (DEC-094). */
    fun hasPassword(): Boolean = auth()?.currentUser?.providerData?.any { it.providerId == EmailAuthProvider.PROVIDER_ID } == true

    fun signOut() {
        auth()?.signOut()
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
            val user = auth.signInWithCredential(GoogleAuthProvider.getCredential(google.idToken, null)).await().user
            GoogleSignInResult.SignedIn(SignedInIdentity(user?.email, user?.displayName ?: google.displayName))
        } catch (e: GetCredentialCancellationException) {
            GoogleSignInResult.Cancelled
        } catch (e: GetCredentialException) {
            GoogleSignInResult.Failed(e.type)
        } catch (e: FirebaseException) {
            GoogleSignInResult.Failed("firebase")
        }
    }
}
