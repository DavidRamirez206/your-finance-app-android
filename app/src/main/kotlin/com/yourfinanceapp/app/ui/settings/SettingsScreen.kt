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
import com.yourfinanceapp.app.ui.notifications.LocalNotify
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.theme.Spacing

/** One option of the settings: icon, title, a short description, and where it leads. */
data class SettingsOption(val icon: String, val title: Int, val description: Int, val route: Route, val tag: String)

/** UI-SET-001, section "General": the catalogs the user manages. */
val GENERAL = listOf(
    SettingsOption("nav_profile", R.string.set_profile, R.string.set_profile_hint, Route.Profile, "settings-profile"),
    SettingsOption("nav_accounts", R.string.menu_accounts, R.string.set_accounts_hint, Route.Accounts, "settings-accounts"),
    SettingsOption("cat_other_box", R.string.set_categories, R.string.set_categories_hint, Route.Categories, "settings-categories"),
    SettingsOption("act_tag", R.string.set_tags, R.string.set_tags_hint, Route.Tags, "settings-tags"),
    SettingsOption("act_invite", R.string.set_people, R.string.set_people_hint, Route.People, "settings-people"),
)

/** UI-SET-001, section "Other settings". */
val OTHER = listOf(
    SettingsOption("nav_appearance", R.string.set_appearance, R.string.set_appearance_hint, Route.AppearanceSettings, "settings-appearance"),
    SettingsOption("act_currency", R.string.rates_title, R.string.rates_settings_hint, Route.Rates, "settings-rates"),
    SettingsOption("nav_notifications", R.string.not_settings_title, R.string.set_notifications_hint, Route.NotificationSettings, "settings-notifications"),
    SettingsOption("act_lock", R.string.set_security, R.string.set_security_hint, Route.SecuritySettings, "settings-security"),
    SettingsOption("nav_settings", R.string.set_advanced, R.string.set_advanced_hint, Route.AdvancedSettings, "settings-advanced"),
    SettingsOption("act_hide", R.string.set_privacy, R.string.set_privacy_hint, Route.Privacy, "settings-privacy"),
    SettingsOption("act_sync", R.string.pending_title, R.string.pending_hint, Route.PendingChanges, "settings-pending"),
    SettingsOption("act_info", R.string.set_about, R.string.set_about_hint, Route.About, "settings-about"),
)

/** The settings list; [footer] goes after it (the route puts the log-out button there). */
@Composable
fun SettingsScreen(onOpen: (Route) -> Unit, footer: @Composable () -> Unit = {}) {
    // FR-NOT-008: with the notifications off on the phone, their settings say so before opening them.
    val notifyOff = !LocalNotify.current.state.allowed
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("settings"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        listOf(R.string.set_general to GENERAL, R.string.set_other to OTHER).forEach { (title, options) ->
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = Spacing.s))
            options.forEach { o ->
                AppCard(Modifier.fillMaxWidth().testTag(o.tag), onClick = { onOpen(o.route) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(o.icon, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(Spacing.m))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(o.title), style = MaterialTheme.typography.bodyLarge)
                            val off = notifyOff && o.route == Route.NotificationSettings
                            Text(stringResource(if (off) R.string.notify_off_row else o.description), style = MaterialTheme.typography.bodySmall,
                                color = if (off) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.padding(top = Spacing.s))
        footer()
    }
}

@Composable
fun SettingsRoute() {
    val navigator = LocalNavigator.current
    SettingsScreen(onOpen = navigator::open) {
        WidgetSectionRoute()
        Spacer(Modifier.padding(top = Spacing.s))
        SignOutAction()
    }
}
