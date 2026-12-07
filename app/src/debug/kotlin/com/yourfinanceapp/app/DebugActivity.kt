package com.yourfinanceapp.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.yourfinanceapp.app.auth.FirebaseIdentity
import com.yourfinanceapp.app.auth.GoogleSignInFlow
import com.yourfinanceapp.app.auth.SignInState
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.UploadWorker
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Throwaway scaffold of the debug variant, to exercise the data layer on a device: where the backend is,
 * signing in and syncing. The real screens replace it.
 */
@AndroidEntryPoint
class DebugActivity : ComponentActivity() {
    @Inject lateinit var database: AppDatabase
    @Inject lateinit var endpoint: ApiEndpoint
    @Inject lateinit var identity: FirebaseIdentity
    @Inject lateinit var signIn: GoogleSignInFlow

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val scope = rememberCoroutineScope()
            val pending by database.outbox().observeCount().collectAsState(initial = 0)
            var url by remember { mutableStateOf(endpoint.url()) }
            var status by remember { mutableStateOf(identity.current()?.email ?: "signed out") }
            var country by remember { mutableStateOf("CO") }
            var currency by remember { mutableStateOf("COP") }
            var names by remember { mutableStateOf<SignInState.NeedsProfile?>(null) }

            fun show(state: SignInState) {
                names = state as? SignInState.NeedsProfile
                status = state.toString()
                if (state is SignInState.SignedIn) UploadWorker.schedule(this@DebugActivity)
            }

            Column {
                Text(stringResource(R.string.debug_backend_url))
                OutlinedTextField(value = url, onValueChange = { url = it }, singleLine = true)
                Button(onClick = { if (endpoint.override(url)) url = endpoint.url() else status = "not an address" }) {
                    Text(stringResource(R.string.debug_save))
                }
                Button(onClick = { scope.launch { show(signIn.start { identity.signInWithGoogle(this@DebugActivity) }) } }) {
                    Text(stringResource(R.string.debug_sign_in_google))
                }
                names?.let { proposed ->
                    OutlinedTextField(value = country, onValueChange = { country = it }, singleLine = true)
                    OutlinedTextField(value = currency, onValueChange = { currency = it }, singleLine = true)
                    Button(onClick = { scope.launch { show(signIn.complete(proposed.firstName, proposed.lastName, country, currency)) } }) {
                        Text(stringResource(R.string.debug_complete_profile))
                    }
                }
                Button(onClick = { UploadWorker.schedule(this@DebugActivity) }) { Text(stringResource(R.string.debug_sync_now)) }
                Text(status)
                Text(stringResource(R.string.debug_pending_changes, pending))
            }
        }
    }
}
