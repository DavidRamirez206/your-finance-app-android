package com.yourfinanceapp.app.ui.entry

import android.content.Context
import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.auth.FirebaseIdentity
import com.yourfinanceapp.app.auth.GoogleSignInFlow
import com.yourfinanceapp.app.auth.GoogleSignInResult
import com.yourfinanceapp.app.auth.PasswordAuth
import com.yourfinanceapp.app.auth.PasswordAuthState
import com.yourfinanceapp.app.auth.PasswordRecovery
import com.yourfinanceapp.app.auth.SessionKeeper
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.sync.LiveSocket
import com.yourfinanceapp.app.core.sync.UploadWorker
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.rules.auth.Registration
import com.yourfinanceapp.rules.auth.ResendCheck
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.first

/** The entry flow with the real authentication layer; it lives as long as the activity, across configuration changes. */
@HiltViewModel
class EntryViewModel @Inject constructor(
    @ApplicationContext context: Context,
    identity: FirebaseIdentity,
    auth: PasswordAuth,
    google: GoogleSignInFlow,
    recovery: PasswordRecovery,
    settings: SettingsUseCases,
    session: SessionKeeper,
    socket: LiveSocket,
    db: AppDatabase,
    saved: SavedStateHandle,
) : ViewModel() {
    val model = EntryModel(
        object : EntryBackend {
            override suspend fun resume(): PasswordAuthState? = if (identity.current() == null) null else auth.afterSignIn()
            override suspend fun signIn(email: String, password: String) = auth.signIn(email, password)
            override suspend fun register(input: Registration, numberFormat: String) = auth.register(input, numberFormat)
            override fun resendCheck(): ResendCheck = auth.resendCheck()
            override suspend fun resend() = auth.resendVerification()
            override suspend fun verified() = auth.afterSignIn()
            override suspend fun completeProfile(firstName: String, lastName: String, country: String, localCurrency: String, numberFormat: String) =
                auth.completeProfile(firstName, lastName, country, localCurrency, numberFormat)
            override suspend fun google(chooseAccount: suspend () -> GoogleSignInResult) = google.start(chooseAccount)
            override suspend fun recover(email: String) = recovery.request(email)
            override suspend fun setLanguage(code: String) {
                settings.setLanguageBeforeSignIn(code)
            }
            override fun signedInEmail(): String? = identity.current()?.email
            override suspend fun signedIn(userId: String): Boolean {
                if (!session.entered(userId)) return false
                UploadWorker.schedule(context)
                // Forgetting a previous account closed it; it opens again only when the app comes back to the foreground.
                if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) socket.start()
                return true
            }
            override suspend fun arrived() { db.profile().observe().first { it != null } }
            override fun signOut() = identity.signOut()
            override fun now(): Instant = Instant.now()
        },
        viewModelScope,
        context.resources.configuration.locales[0].country,
        saved.get<Bundle>(KEPT)?.getStringArrayList(KEPT),
    )

    init {
        saved.setSavedStateProvider(KEPT) { Bundle().apply { putStringArrayList(KEPT, ArrayList(model.keep())) } }
    }

    private companion object {
        const val KEPT = "entry"
    }
}
