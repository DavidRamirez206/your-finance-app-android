package com.yourfinanceapp.app.ui.statistics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.common.Money
import com.yourfinanceapp.app.ui.components.AmountField
import com.yourfinanceapp.app.ui.components.AmountKeys
import com.yourfinanceapp.app.ui.components.BarRow
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.HorizontalBars
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.statistics.SmallExpenses
import java.math.BigDecimal
import java.math.RoundingMode

/** How many categories have a bar of their own; the others go together. */
private const val SHOWN = 5

/**
 * FR-STA-026: what the small expenses of the period add up to, how many they are, their part of everything spent, a
 * year of them and where they go. The user changes up to how much an expense is small with [onLimit], null for the
 * suggested limit; without it the limit is only told.
 */
@Composable
fun SmallExpensesBody(content: StatContent.Small, colors: List<Color>, onLimit: ((Long?) -> Unit)?) {
    val display = LocalDisplay.current
    val local = display.localCurrency
    Column(Modifier.fillMaxWidth().testTag("sta-small"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        val small = content.spending
        if (small == null) {
            Quiet(stringResource(R.string.sta_small_none_yet), "sta-small-none")
            return@Column
        }
        if (small.count == 0) Quiet(stringResource(R.string.sta_small_empty, display.shown(small.limitMinor, local)), "sta-small-empty")
        else {
            Money(small.totalMinor, local, Modifier.testTag("sta-small-total"), style = MaterialTheme.typography.headlineSmall)
            Fact(R.string.sta_small_count, small.count.toString(), "sta-small-count")
            small.percent?.let { Fact(R.string.sta_small_share, "${display.decimal(it)} %", "sta-small-share") }
            if (small.wantMinor > 0) Fact(R.string.sta_small_want, display.shown(small.wantMinor, local), "sta-small-want")
            small.yearlyMinor?.let { Fact(R.string.sta_small_year, display.shown(it, local), "sta-small-year") }
            val none = stringResource(R.string.trx_uncategorized)
            val rest = content.rows.drop(SHOWN)
            val rows = content.rows.take(SHOWN).map { Triple(it.category.name ?: none, it.category.amountMinor, it.count) } +
                if (rest.isEmpty()) emptyList() else listOf(Triple(stringResource(R.string.sta_other), rest.sumOf { it.category.amountMinor }, rest.sumOf { it.count }))
            HorizontalBars(
                colors = colors, rows = rows.map { (name, amount, count) -> BarRow("$name × $count", amount, display.shown(amount, local)) },
                tip = { i -> "${rows[i].first}: ${display.shown(rows[i].second, local)} (${display.decimal(percent(rows[i].second, small.totalMinor))} %)" },
            )
        }
        val limit = stringResource(R.string.sta_small_limit, display.shown(small.limitMinor, local))
        if (onLimit == null) Quiet(limit, "sta-small-limit") else {
            var choosing by rememberSaveable { mutableStateOf(false) }
            QuietButton(limit, { choosing = true }, Modifier.testTag("sta-small-limit"))
            if (choosing) SmallLimitSheet(small.limitMinor, content.suggestedMinor, content.chosen, onSave = { choosing = false; onLimit(it) }, onDismiss = { choosing = false })
        }
    }
}

private fun percent(part: Long, whole: Long): BigDecimal = BigDecimal(part).multiply(BigDecimal(100)).divide(BigDecimal(whole.coerceAtLeast(1)), 1, RoundingMode.HALF_UP)

@Composable
private fun Quiet(text: String, tag: String) = Text(text, Modifier.testTag(tag), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Fact(label: Int, value: String, tag: String) = Row(Modifier.fillMaxWidth().testTag(tag), verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
}

/** BR-STA-017: up to how much an expense is small; [suggestedMinor] comes from the user's own expenses. */
@Composable
private fun SmallLimitSheet(limitMinor: Long, suggestedMinor: Long?, chosen: Boolean, onSave: (Long?) -> Unit, onDismiss: () -> Unit) {
    val display = LocalDisplay.current
    val start = rememberSaveable { AmountKeys.plain(limitMinor, display.format) }
    var text by rememberSaveable { mutableStateOf(start) }
    var problem by rememberSaveable { mutableStateOf<Int?>(null) }
    // BR-XCT-010: a setting is asked before it changes; the sheet stays under the question. No limit is the suggested one.
    var asking by rememberSaveable { mutableStateOf(false) }
    var limit by rememberSaveable { mutableStateOf<Long?>(null) }
    fun ask(chosenMinor: Long?) { limit = chosenMinor; asking = true }
    val keep = keepLanguage()
    FormSheet(onDismiss, dirty = text != start) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().testTag("small-limit"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.sta_small_limit_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                AmountField(text, { text = it; problem = null }, stringResource(R.string.sta_small_limit_label), Modifier.testTag("small-limit-amount"),
                    hint = stringResource(R.string.sta_small_limit_hint), error = problem?.let { stringResource(it) }, currency = display.localCurrency)
                if (!chosen) Quiet(stringResource(R.string.sta_small_limit_why), "small-limit-why")
                else if (suggestedMinor != null) QuietButton(stringResource(R.string.sta_small_limit_suggested, display.shown(suggestedMinor, display.localCurrency)), { ask(null) }, Modifier.testTag("small-limit-suggested"))
                PrimaryButton(stringResource(R.string.action_save), {
                    // An empty amount is as good as 0: what is missing is an amount the limit can have.
                    val typed = AmountKeys.evaluate(text.ifEmpty { "0" }, display.format)
                    when (val checked = if (typed is RuleResult.Ok) SmallExpenses.checkLimit(typed.value) else typed) {
                        is RuleResult.Ok -> ask(checked.value)
                        is RuleResult.Rejected -> problem = UserMessages.refusal(checked.violation.ruleId, checked.violation.detail)
                    }
                }, Modifier.fillMaxWidth().testTag("small-limit-save"), icon = "act_save")
            }
        }
    }
    if (asking) (limit ?: suggestedMinor)?.let { minor ->
        ConfirmDialog(stringResource(R.string.sta_small_limit_confirm, display.shown(minor, display.localCurrency)), stringResource(R.string.sta_small_limit_confirm_body),
            stringResource(R.string.action_save), stringResource(R.string.action_cancel), onConfirm = { asking = false; onSave(limit) }, onDismiss = { asking = false })
    }
}
