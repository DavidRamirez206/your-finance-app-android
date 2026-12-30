package com.yourfinanceapp.app.ui.debts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.debts.domain.NetSettlement
import com.yourfinanceapp.app.debts.domain.NetWithPerson
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.nowText
import kotlin.math.abs

private val NetWithPerson.key: String get() = "${net.person}-${net.currency}"

/** Who pays the difference: "Luis owes you" or "You owe Luis". */
@Composable
private fun NetWithPerson.who(): String = when {
    net.netMinor > 0 -> stringResource(R.string.net_they_owe, name)
    net.netMinor < 0 -> stringResource(R.string.net_you_owe, name)
    else -> stringResource(R.string.net_even)
}

/** UI-DBT-002: a person with debts on both sides: each side, the net and settling it. */
@Composable
fun NetCard(entry: NetWithPerson, onSettle: () -> Unit) = AppCard(Modifier.fillMaxWidth().testTag("net-${entry.key}")) {
    val net = entry.net
    Text(stringResource(R.string.net_title, entry.name), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Side(R.string.dbt_owes_you, net.lentMinor, net.currency)
    Side(R.string.dbt_you_owe, net.borrowedMinor, net.currency)
    Text(entry.who(), style = MaterialTheme.typography.labelLarge)
    Money(abs(net.netMinor), net.currency, Modifier.testTag("net-amount-${entry.key}"), style = MaterialTheme.typography.headlineSmall)
    SecondaryButton(stringResource(R.string.net_settle), onSettle, Modifier.fillMaxWidth().testTag("net-settle-${entry.key}"), icon = "act_check")
}

@Composable
private fun Side(label: Int, minor: Long, currency: String) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Money(minor, currency, style = MaterialTheme.typography.bodyMedium)
}

/** FR-DBT-016: how it is settled, in which account, asked before it is recorded. */
@Composable
private fun NetSheet(entry: NetWithPerson, accounts: List<AccountOption>, model: DebtsViewModel, onClose: () -> Unit) {
    val display = LocalDisplay.current
    val notice = LocalNotice.current
    val keep = keepLanguage()
    val net = entry.net
    var paid by rememberSaveable { mutableStateOf(true) }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<NetSettlement?>(null) }
    val account = accounts.singleOrNull() ?: accounts.firstOrNull { it.id == picked }
    val difference = display.shown(abs(net.netMinor), net.currency)
    val what = when {
        net.netMinor == 0L -> stringResource(R.string.net_what_even)
        !paid -> stringResource(R.string.net_what_cross, display.shown(net.commonMinor, net.currency), entry.who(), difference)
        net.netMinor > 0 -> stringResource(R.string.net_what_receive, entry.name, difference)
        else -> stringResource(R.string.net_what_pay, entry.name, difference)
    }
    FormSheet(onClose, holds = listOf(paid, picked)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().testTag("net-sheet"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.net_title, entry.name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (net.netMinor != 0L) FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    AppChip(stringResource(R.string.net_all), paid, { paid = true }, Modifier.testTag("net-all"))
                    AppChip(stringResource(R.string.net_cross), !paid, { paid = false }, Modifier.testTag("net-cross"))
                }
                Text(what, Modifier.testTag("net-what"), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.net_records), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (accounts.isEmpty()) Text(stringResource(R.string.net_no_account, net.currency), Modifier.testTag("net-no-account"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                else {
                    Text(stringResource(R.string.trx_account), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        accounts.forEach { a -> AppChip(a.name, a.id == account?.id, { picked = a.id }, Modifier.testTag("net-account-${a.id}")) }
                    }
                    if (account != null) Text(account.nowText(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    PrimaryButton(stringResource(R.string.net_settle), {
                        if (account == null) notice.show(R.string.msg_c_account_missing, true)
                        else NetSettlement(net.person, net.currency, account.id, paid).let { s -> model.checkNet(s) { refused -> if (refused != null) notice.show(refused.text, true) else asking = s } }
                    }, Modifier.fillMaxWidth().testTag("net-save"), icon = "act_check")
                }
                Spacer(Modifier.height(Spacing.l))
            }
        }
    }
    asking?.let { settlement ->
        ConfirmDialog(stringResource(R.string.net_confirm), what, stringResource(R.string.net_settle), stringResource(R.string.action_cancel),
            onConfirm = { asking = null; model.settleNet(settlement) { r -> notice.show(r.text, r.error); if (r.done) onClose() } }, onDismiss = { asking = null })
    }
}

/** The nets of the user at work, above the active debts. */
@Composable
fun NetDebts(accounts: List<AccountOption>, model: DebtsViewModel) {
    val nets by model.nets.collectAsState()
    var settling by rememberSaveable { mutableStateOf<String?>(null) }
    nets.forEach { NetCard(it) { settling = it.key } }
    nets.firstOrNull { it.key == settling }?.let { entry -> NetSheet(entry, accounts.filter { it.currency == entry.net.currency && !it.type.isDebt }, model) { settling = null } }
}
