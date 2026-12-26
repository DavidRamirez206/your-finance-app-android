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
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.interest.RateType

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

/** What a yearly rate is each month, to check it against the bank; null while there is nothing to convert. */
@Composable
fun monthlyRateHint(rate: String, type: RateType?): String? {
    val display = LocalDisplay.current
    val monthly = RateInput.monthly(rate, type, display.format).takeIf { type != RateType.MV } ?: return null
    return stringResource(R.string.rate_monthly, display.decimal(monthly, 2))
}
