package com.yourfinanceapp.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.text.Search

/** A row of a [SearchSheet]: what is searched is its title and detail. */
data class SheetRow(
    val key: String,
    val title: String,
    val detail: String = "",
    val icon: String? = null,
    val color: Color? = null,
    val onColor: Color? = null,
    val selected: Boolean = false,
)

/**
 * A list to choose from in a sheet, with the app's search (DEC-092): fragments at spaces, any order, any field,
 * without case or accents, updated while typing. [footer] is shown under the list (a "create" action), and [empty]
 * instead of the search while there is nothing to choose from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchSheet(
    title: String,
    rows: List<SheetRow>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    tag: String = "sheet",
    footer: (@Composable () -> Unit)? = null,
    empty: String? = null,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(rows, query) { Search.filter(rows, query) { listOf(it.title, it.detail) } }
    val keep = keepLanguage()
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        keep {
            Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                if (rows.isEmpty() && empty != null) Text(empty, Modifier.testTag("$tag-empty"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else AppTextField(query, { query = it }, stringResource(R.string.entry_search), Modifier.fillMaxWidth().testTag("$tag-search"), icon = "act_search", text = com.yourfinanceapp.app.ui.components.TextSpec.query())
                if (shown.isEmpty() && (rows.isNotEmpty() || empty == null)) {
                    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.l).testTag("$tag-none"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        AppIcon("act_search", null, size = 40.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.search_none), style = MaterialTheme.typography.titleMedium)
                        if (query.isNotBlank()) Text(stringResource(R.string.search_none_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                LazyColumn(Modifier.fillMaxWidth().testTag("$tag-list"), contentPadding = PaddingValues(bottom = if (footer == null) Spacing.xl else 0.dp)) {
                    items(shown, key = { it.key }) { row ->
                        Row(
                            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { onPick(row.key) }
                                .padding(horizontal = Spacing.s, vertical = Spacing.s).testTag("$tag-${row.key}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (row.icon != null) {
                                IconBadge(row.icon, row.color ?: MaterialTheme.colorScheme.secondaryContainer, row.onColor ?: MaterialTheme.colorScheme.onSecondaryContainer, Modifier.size(40.dp))
                                Spacer(Modifier.width(Spacing.m))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (row.detail.isNotBlank()) {
                                    Text(row.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (row.selected) AppIcon("act_check", stringResource(R.string.language_current), size = 22.dp, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if (footer != null) Column(Modifier.padding(bottom = Spacing.xl)) { footer() }
            }
        }
    }
}
