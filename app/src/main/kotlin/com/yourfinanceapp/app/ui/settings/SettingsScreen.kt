package com.yourfinanceapp.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.theme.Spacing

/** One option of the settings: icon, title, a short description, and where it leads. */
data class SettingsOption(val icon: String, val title: Int, val description: Int, val route: Route, val tag: String)

/** UI-SET-001, section "General": the catalogs the user manages. The rest of the settings follow in their step. */
val GENERAL = listOf(
    SettingsOption("nav_accounts", R.string.menu_accounts, R.string.set_accounts_hint, Route.Accounts, "settings-accounts"),
    SettingsOption("cat_other_box", R.string.set_categories, R.string.set_categories_hint, Route.Categories, "settings-categories"),
    SettingsOption("act_tag", R.string.set_tags, R.string.set_tags_hint, Route.Tags, "settings-tags"),
    SettingsOption("nav_profile", R.string.set_people, R.string.set_people_hint, Route.People, "settings-people"),
)

@Composable
fun SettingsScreen(onOpen: (Route) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("settings"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(stringResource(R.string.set_general), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        GENERAL.forEach { o ->
            AppCard(Modifier.fillMaxWidth().testTag(o.tag), onClick = { onOpen(o.route) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(o.icon, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(Spacing.m))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(o.title), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(o.description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsRoute() {
    val navigator = LocalNavigator.current
    SettingsScreen(onOpen = navigator::open)
}
