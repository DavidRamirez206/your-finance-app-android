package com.yourfinanceapp.app.ui.currencies

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.currencies.domain.DatedRate
import com.yourfinanceapp.app.currencies.domain.Exchange
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.currency.RateQuote
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Where the screens take the stored rates from (BR-CUR-005): of a day, or of today without one. */
fun interface RateSource {
    fun observe(from: String, to: String, on: LocalDate?): Flow<DatedRate?>
}

val LocalRates = staticCompositionLocalOf { RateSource { _, _, _ -> flowOf(null) } }

/** The exchange between two currencies, again whenever a rate arrives; null when there is nothing to convert. */
@Composable
fun rememberExchange(from: String?, to: String?, on: LocalDate? = null): Exchange? {
    val rates = LocalRates.current
    if (from == null || to == null || from == to) return null
    var exchange by remember(rates, from, to, on) { mutableStateOf(Exchange(from, to, null, loading = true)) }
    LaunchedEffect(rates, from, to, on) { rates.observe(from, to, on).collect { exchange = Exchange(from, to, it) } }
    return exchange
}

/** BR-CUR-007: "1 USD = 4,100 COP". */
@Composable
fun quoteText(quote: RateQuote): String = "1 ${quote.unit} = ${LocalDisplay.current.format.rate(quote.value, quote.other)} ${quote.other}"

/** [quoteText] and the day the rate is from, "1 USD = 4,100 COP · Dec 12, 2026"; null without a rate. */
@Composable
fun rateText(exchange: Exchange): String? {
    val quote = exchange.quote ?: return null
    val locale = LocalConfiguration.current.locales[0]
    val date = exchange.rate?.rateDate?.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    return quoteText(quote) + date?.let { " · $it" }.orEmpty()
}

/**
 * DEC-227: under an amount typed in another currency, what is recorded ([label] with the amount) and the rate used,
 * or why it cannot be recorded. Nothing while there is nothing to convert.
 */
@Composable
fun ExchangeNote(exchange: Exchange?, typedMinor: Long?, label: Int, modifier: Modifier = Modifier, tag: String = "exchange") {
    if (exchange == null || exchange.loading) return
    RecordedNote(exchange, typedMinor?.takeIf { it > 0 }?.let(exchange::record), label, modifier, tag)
}

/** [ExchangeNote] for what is already converted, such as the two parts of an installment; null while there is no amount. */
@Composable
fun RecordedNote(exchange: Exchange, recorded: RuleResult<Long>?, label: Int, modifier: Modifier = Modifier, tag: String = "exchange") {
    val refused = exchange.missing ?: recorded as? RuleResult.Rejected
    Column(modifier.fillMaxWidth().testTag(tag)) {
        if (refused != null) Text(
            stringResource(UserMessages.refusal(refused.violation.ruleId, refused.violation.detail)), Modifier.fillMaxWidth().testTag("$tag-problem"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.End,
        ) else if (recorded is RuleResult.Ok) Text(
            stringResource(label, LocalDisplay.current.shown(recorded.value, exchange.to)), Modifier.fillMaxWidth().testTag("$tag-amount"),
            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End,
        )
        rateText(exchange)?.let {
            Text(it, Modifier.fillMaxWidth().testTag("$tag-rate"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
        }
    }
}

/** FR-CUR-006: what an amount of another currency is worth in the local one, small beside it; nothing for the local one or without a rate. */
@Composable
fun LocalWorth(
    minor: Long, currency: String, modifier: Modifier = Modifier, on: LocalDate? = null,
    style: TextStyle = MaterialTheme.typography.bodySmall, textAlign: TextAlign? = null, color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    val display = LocalDisplay.current
    // A mask under a mask says nothing (BR-SET-002).
    if (display.hideAmounts) return
    val exchange = rememberExchange(currency, display.localCurrency, on)
    val local = exchange?.convert(minor) ?: return
    Text(stringResource(R.string.cur_local_worth, display.shown(local, exchange.to)), modifier.testTag("local-worth"), style = style, color = color, textAlign = textAlign)
}

/** BR-CUR-008: which currencies a figure leaves out for lack of a rate; nothing while none is missing. */
@Composable
fun MissingRates(currencies: List<String>, modifier: Modifier = Modifier) {
    if (currencies.isEmpty()) return
    Text(stringResource(R.string.acc_total_missing, currencies.joinToString(", ")), modifier.testTag("missing-rates"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}
