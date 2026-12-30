package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.interest.RateType
import java.math.BigDecimal

/** FR-ACC-011: how the bank gives a rate, in words and with the letters it is written with on a statement. */
@Composable
fun RateTypes(selected: RateType?, onPick: (RateType) -> Unit, tag: String) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.rate_type), style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.rate_type_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            RateType.entries.forEach { t -> AppChip(stringResource(label(t)), t == selected, { onPick(t) }, Modifier.testTag("$tag-${t.code}")) }
        }
    }
}

private fun label(type: RateType): Int = when (type) {
    RateType.EA -> R.string.rate_ea
    RateType.MV -> R.string.rate_mv
    RateType.NAMV -> R.string.rate_namv
}

/** The typed rate in the other way banks give it, to check it with the statement; null while there is nothing to convert. */
@Composable
private fun equivalentHint(rate: String, type: RateType?): String? =
    RateInput.equivalent(rate, type, LocalDisplay.current.format)?.let { stringResource(if (type == RateType.MV) R.string.rate_yearly else R.string.rate_monthly, it) }

/** The field of a rate given as [type]. */
@Composable
fun RateField(value: String, onChange: (String) -> Unit, type: RateType?, label: String, hint: String, tag: String, min: BigDecimal = BigDecimal.ZERO) {
    val format = LocalDisplay.current.format
    AppTextField(
        value, { onChange(RateInput.clean(it, format)) }, label, Modifier.fillMaxWidth().testTag(tag), keyboard = KeyboardType.Decimal, suffix = "%",
        hint = equivalentHint(value, type) ?: hint, error = RateInput.problem(value, format, min)?.let { stringResource(it) },
    )
}

/** DEC-275: first how the bank gives the rate, and then the rate. */
@Composable
fun RateFields(type: RateType?, onType: (RateType) -> Unit, rate: String, onRate: (String) -> Unit, label: String, hint: String, tag: String, typeTag: String = tag) {
    RateTypes(type, onType, typeTag)
    if (type != null) RateField(rate, onRate, type, label, hint, tag)
}
