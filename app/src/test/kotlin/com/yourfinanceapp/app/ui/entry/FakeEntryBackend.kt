package com.yourfinanceapp.app.ui.entry

import com.yourfinanceapp.app.auth.GoogleSignInResult
import com.yourfinanceapp.app.auth.PasswordAuthState
import com.yourfinanceapp.app.auth.Profile
import com.yourfinanceapp.app.auth.SignInState
import com.yourfinanceapp.rules.auth.Registration
import com.yourfinanceapp.rules.auth.ResendCheck
import java.time.Instant

val ANA = Profile("u1", "ana.perez", "Ana", "Pérez", "ana@example.com", "CO", "COP")

/** Answers chosen by each test; records what the screens asked for. */
class FakeEntryBackend : EntryBackend {
    var resumed: PasswordAuthState? = null
    var signInAnswer: PasswordAuthState = PasswordAuthState.WrongCredentials
    var registerAnswer: PasswordAuthState = PasswordAuthState.VerificationSent
    var resendAnswer: PasswordAuthState = PasswordAuthState.VerificationSent
    var verifiedAnswer: PasswordAuthState = PasswordAuthState.NotVerified
    var completeAnswer: PasswordAuthState = PasswordAuthState.SignedIn(ANA)
    var googleAnswer: SignInState = SignInState.Cancelled
    var recoverAnswer = true
    var retryAt: Instant? = null
    var email: String? = null
    val calls = mutableListOf<String>()
    var registered: Registration? = null
    var format: String? = null

    override suspend fun resume() = resumed
    override suspend fun signIn(email: String, password: String) = signInAnswer.also { calls += "signIn $email" }
    override suspend fun register(input: Registration, numberFormat: String) = registerAnswer.also { registered = input; format = numberFormat; calls += "register" }
    override fun resendCheck() = ResendCheck(retryAt == null, retryAt)
    override suspend fun resend() = resendAnswer.also { calls += "resend" }
    /** While it is there, the answer to "verified" is on its way. */
    var onItsWay: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    override suspend fun verified(): PasswordAuthState { onItsWay?.await(); return verifiedAnswer.also { calls += "verified" } }
    override suspend fun completeProfile(firstName: String, lastName: String, country: String, localCurrency: String, numberFormat: String) =
        completeAnswer.also { format = numberFormat; calls += "complete $firstName $lastName $country $localCurrency" }
    override suspend fun google(chooseAccount: suspend () -> GoogleSignInResult) = googleAnswer.also { chooseAccount(); calls += "google" }
    override suspend fun recover(email: String) = recoverAnswer.also { calls += "recover $email" }
    override suspend fun setLanguage(code: String) { calls += "language $code" }
    override fun signedInEmail() = email
    var enters = true
    override suspend fun signedIn(userId: String) = enters.also { calls += "signedIn"; entered = userId }
    var entered: String? = null

    /** While it is there, the account of who signed in is on its way to the phone. */
    var account: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    override suspend fun arrived() { account?.await() }
    override fun signOut() { calls += "signOut" }
    override fun now(): Instant = Instant.parse("2026-12-09T12:00:00Z")
}
