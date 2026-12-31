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
import com.yourfinanceapp.app.accounts.domain.AccountInput
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.core.sync.UploadWorker
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.notifications.push.SystemNotifications
import com.yourfinanceapp.app.planned.domain.PlannedPaymentInput
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineExceptionHandler
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Throwaway scaffold of the debug variant, to exercise the data layer on a device: where the backend is,
 * signing in and syncing, and trying notifications on a phone. The real screens replace it.
 */
@AndroidEntryPoint
class DebugActivity : ComponentActivity() {
    @Inject lateinit var database: AppDatabase
    @Inject lateinit var endpoint: ApiEndpoint
    @Inject lateinit var identity: FirebaseIdentity
    @Inject lateinit var signIn: GoogleSignInFlow
    @Inject lateinit var accounts: AccountUseCases
    @Inject lateinit var transactions: TransactionUseCases
    @Inject lateinit var notifications: NotificationUseCases
    @Inject lateinit var plannedPayments: PlannedPaymentUseCases

    /** A planned payment that reminds in two minutes, whatever happens to the app or the connection meanwhile (AC-NOT-009-01). */
    private suspend fun reminderTest(): String {
        val at = LocalDateTime.now().plusMinutes(2).truncatedTo(ChronoUnit.MINUTES)
        val name = "Reminder " + at.format(DateTimeFormatter.ofPattern("HH:mm"))
        val currency = database.currencies().local()?.code ?: "COP"
        val account = accounts.create(AccountInput(name = name, description = "Debug", type = AccountType.CASH, currency = currency, color = "#2E7D32"))
        val accountId = (account as? RuleResult.Ok)?.value ?: return account.toString()
        val planned = plannedPayments.create(
            PlannedPaymentInput(
                type = TransactionType.EXPENSE, name = name, categoryId = database.ledger().categoryIdByKey("housing_rent")!!,
                accountId = accountId, amountMinor = 10_000, currency = currency, paymentMethod = PaymentMethod.CASH,
                paymentDate = at.toLocalDate(), reminders = listOf("same_day"), remindAt = at.toLocalTime(),
            ),
        )
        return if (planned is RuleResult.Ok) "it comes at ${at.toLocalTime()}" else planned.toString()
    }

    /** A cash account with a minimum alert at 5,000.00, then an expense that takes it below (BR-ACC-006). */
    private suspend fun balanceAlertTest(): String {
        val account = accounts.create(
            AccountInput(
                name = "Alert " + LocalTime.now().format(DateTimeFormatter.ofPattern("HHmmss")), description = "Debug", type = AccountType.CASH,
                currency = database.currencies().local()?.code ?: "COP", color = "#2E7D32", initialBalanceMinor = 1_000_000,
                minAlertEnabled = true, minAlertThresholdMinor = 500_000,
            ),
        )
        val accountId = (account as? RuleResult.Ok)?.value ?: return account.toString()
        val expense = transactions.record(
            TransactionInput(
                type = TransactionType.EXPENSE, amountMinor = 600_000, accountId = accountId,
                categoryId = database.ledger().categoryIdByKey("food_drinks_restaurant"), paymentMethod = PaymentMethod.CASH,
            ),
        )
        UploadWorker.schedule(this)
        return if (expense is RuleResult.Ok) "alert test sent" else expense.toString()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val scope = rememberCoroutineScope()
            val pending by database.outbox().observeCount().collectAsState(initial = 0)
            val unread by notifications.unreadCount().collectAsState(initial = 0)
            val inbox by notifications.inbox().collectAsState(initial = emptyList())
            var url by remember { mutableStateOf(endpoint.url()) }
            var status by remember { mutableStateOf(identity.current()?.email ?: "signed out") }
            var country by remember { mutableStateOf("CO") }
            var currency by remember { mutableStateOf("COP") }
            var names by remember { mutableStateOf<SignInState.NeedsProfile?>(null) }
            // A failed action shows its exception class instead of closing the app.
            val failed = CoroutineExceptionHandler { _, e -> status = "failed: ${e.javaClass.simpleName}" }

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
                Button(onClick = { scope.launch(failed) { show(signIn.start { identity.signInWithGoogle(this@DebugActivity) }) } }) {
                    Text(stringResource(R.string.debug_sign_in_google))
                }
                names?.let { proposed ->
                    OutlinedTextField(value = country, onValueChange = { country = it }, singleLine = true)
                    OutlinedTextField(value = currency, onValueChange = { currency = it }, singleLine = true)
                    Button(onClick = { scope.launch(failed) { show(signIn.complete(proposed.firstName, proposed.lastName, country, currency)) } }) {
                        Text(stringResource(R.string.debug_complete_profile))
                    }
                }
                Button(onClick = { UploadWorker.schedule(this@DebugActivity) }) { Text(stringResource(R.string.debug_sync_now)) }
                Text(status)
                Text(stringResource(R.string.debug_pending_changes, pending))
                Button(onClick = { scope.launch(failed) { status = balanceAlertTest() } }) { Text(stringResource(R.string.debug_balance_alert_test)) }
                Button(onClick = { scope.launch(failed) { status = reminderTest() } }) { Text(stringResource(R.string.debug_reminder_test)) }
                // DEC-319: only here, never in the app.
                Button(onClick = { status = if (SystemNotifications(this@DebugActivity).example()) "test notification shown" else "the phone did not show it" }) {
                    Text(stringResource(R.string.debug_notification_test))
                }
                Button(onClick = {
                    scope.launch(failed) {
                        status = notifications.setReminderTime("planned_payments", LocalTime.of(9, 0)).toString()
                        UploadWorker.schedule(this@DebugActivity)
                    }
                }) { Text(stringResource(R.string.debug_reminder_default)) }
                Button(onClick = { scope.launch(failed) { notifications.markAllRead() } }) { Text(stringResource(R.string.debug_mark_all_read)) }
                Text(stringResource(R.string.debug_unread, unread))
                inbox.take(3).forEach { Text((if (it.read) "" else "● ") + it.title + " — " + it.body) }
            }
        }
    }
}
