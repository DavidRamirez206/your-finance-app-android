package com.yourfinanceapp.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.domain.CardFollow
import com.yourfinanceapp.app.ui.components.ChoiceCard
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.home.longDate
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.ExtraInterest
import com.yourfinanceapp.app.ui.transactions.PaymentChanges

/**
 * FR-ACC-041, UI-ACC-012: what another rate or other days of a credit card do to what it has in installments. Its button
 * is the confirmation, with whether the new rate is also for what is owed.
 */
@Composable
fun CardFollowSheet(follow: CardFollow, onConfirm: (pendingToo: Boolean) -> Unit, onDismiss: () -> Unit) {
    var pendingToo by rememberSaveable { mutableStateOf(false) }
    val keep = keepLanguage()

    @Composable
    fun quiet(text: Int, tag: String) = Text(stringResource(text), Modifier.testTag(tag), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

    FormSheet(onDismiss) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().testTag("follow"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.fol_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                follow.movesFrom?.let { from ->
                    Text(stringResource(R.string.fol_days, follow.paymentDay!!, longDate(from.toString())), Modifier.testTag("follow-days"), style = MaterialTheme.typography.bodyLarge)
                    if (follow.someCharged) quiet(R.string.fol_charged, "follow-charged")
                }
                if (follow.asksRate) {
                    Text(stringResource(R.string.fol_rate), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    ChoiceCard(stringResource(R.string.fol_rate_new), stringResource(R.string.fol_rate_new_hint), !pendingToo, "follow-new") { pendingToo = false }
                    ChoiceCard(stringResource(R.string.fol_rate_too), stringResource(R.string.fol_rate_too_hint), pendingToo, "follow-too") { pendingToo = true }
                    if (pendingToo) {
                        ExtraInterest(follow.extraInterest, follow.currency, "follow-interest")
                        PaymentChanges(follow.changes, follow.currency)
                        if (follow.someKeepRate) quiet(R.string.fol_rate_others, "follow-others")
                    }
                }
                PrimaryButton(stringResource(R.string.action_save), { onConfirm(pendingToo) }, Modifier.fillMaxWidth().testTag("follow-save"), icon = "act_save")
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
}
