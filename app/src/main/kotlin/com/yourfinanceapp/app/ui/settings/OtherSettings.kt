package com.yourfinanceapp.app.ui.settings

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.BuildConfig
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.settings.AppLock
import com.yourfinanceapp.rules.settings.LockAfter
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.border

@HiltViewModel
class OtherSettingsViewModel @Inject constructor(private val settings: SettingsUseCases, private val lock: DeviceLock) : ViewModel() {
    val preferences: StateFlow<PreferencesEntity?> = settings.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    private val _locked = MutableStateFlow(lock.enabled)

    /** FR-SET-006: whether the app lock is on; the lock is not observable, so it is read again after each change. */
    val lockOn: StateFlow<Boolean> = _locked.asStateFlow()
    val offersFingerprint: Boolean get() = lock.offersFingerprint
    private val _after = MutableStateFlow(lock.lockAfter)

    /** DEC-170: how long the app may stay in the background before the lock asks again. */
    val lockAfter: StateFlow<LockAfter> = _after.asStateFlow()

    fun setLockAfter(value: LockAfter) { lock.lockAfter = value; _after.value = lock.lockAfter }

    fun numberFormat(format: NumberFormat, done: (RuleResult<String>) -> Unit) = viewModelScope.launch { done(settings.setNumberFormat(format)) }
    fun monthStartDay(day: Int, done: (RuleResult<String>) -> Unit) = viewModelScope.launch { done(settings.setMonthStartDay(day)) }
    fun emailOptOut(optOut: Boolean, done: (RuleResult<String>) -> Unit) = viewModelScope.launch { done(settings.setEmailOptOut(optOut)) }
    fun appearanceMode(mode: com.yourfinanceapp.rules.settings.AppearanceMode, done: (RuleResult<String>) -> Unit) = viewModelScope.launch { done(settings.setAppearanceMode(mode)) }
    fun theme(theme: com.yourfinanceapp.rules.settings.Theme, done: (RuleResult<String>) -> Unit) = viewModelScope.launch { done(settings.setTheme(theme)) }
    fun darkVariant(variant: com.yourfinanceapp.rules.settings.DarkIconColors, done: (RuleResult<String>) -> Unit) = viewModelScope.launch { done(settings.setDarkIconColors(variant)) }
    fun whiteText(on: Boolean, done: (RuleResult<String>) -> Unit) = viewModelScope.launch { done(settings.setWhiteText(on)) }
    fun sounds(on: Boolean, done: (RuleResult<String>) -> Unit) = viewModelScope.launch { done(settings.setSounds(on)) }

    fun turnLockOn(pin: String, confirmation: String, fingerprint: Boolean): RuleResult<Unit> = lock.turnOn(pin, confirmation, fingerprint).also { _locked.value = lock.enabled }
    fun turnLockOff() { lock.turnOff(); _locked.value = lock.enabled; _after.value = lock.lockAfter }
}

// ---------------------------------------------------------------- advanced

/** UI-SET-002, FR-SET-004, FR-SET-005: number format and the month start day in a carousel of 1 to 31. */
@Composable
fun AdvancedSettingsScreen(format: NumberFormat, monthStartDay: Int, onFormat: (NumberFormat) -> Unit, onDay: (Int) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("advanced-settings"), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.set_number_format), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.set_number_format_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                NumberFormat.entries.forEach { f -> AppChip(f.format(123_456_78), f == format, { if (f != format) onFormat(f) }, Modifier.testTag("set-format-${f.code}")) }
            }
        }
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.set_month_start), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.set_month_start_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.set_month_start_example), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // 6.2: all 31 days at once, seven per row like a calendar.
            Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s).testTag("set-days"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                (1..31).chunked(7).forEach { week ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        week.forEach { day ->
                            val selected = day == monthStartDay
                            Box(
                                Modifier.weight(1f).aspectRatio(1f).clip(CircleShape)
                                    .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { if (!selected) onDay(day) }.testTag("set-day-$day"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("$day", style = MaterialTheme.typography.titleSmall, color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- security

/**
 * FR-SET-006: the app lock, with a PIN typed twice and the fingerprint where the device offers it. Turning
 * it on and off asks to confirm (DEC-166); [onTurnOn] gets a PIN that BR-SET-005 accepts.
 */
@Composable
fun SecuritySettingsScreen(
    lockOn: Boolean, offersFingerprint: Boolean, onTurnOn: (String, String, Boolean) -> Unit, onTurnOff: () -> Unit, onInvalidPin: (Int) -> Unit,
    lockAfter: LockAfter = LockAfter.DEFAULT, onLockAfter: (LockAfter) -> Unit = {},
) {
    var choosingAfter by remember { mutableStateOf<LockAfter?>(null) }
    var setting by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Triple<String, String, Boolean>?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("security-settings"), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        AppCard(Modifier.fillMaxWidth()) {
            SwitchRow(stringResource(R.string.set_lock), lockOn, { if (it) setting = true else removing = true }, Modifier.testTag("set-lock"), description = stringResource(R.string.set_lock_hint), icon = "act_lock")
        }
        // DEC-170: when it asks again after leaving the app; changed after confirming (DEC-166).
        if (lockOn) AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.set_lock_after), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.set_lock_after_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                LockAfter.entries.forEach { option ->
                    AppChip(stringResource(lockAfterLabel(option)), option == lockAfter, { if (option != lockAfter) choosingAfter = option }, Modifier.testTag("lock-after-${option.code}"))
                }
            }
        }
    }
    choosingAfter?.let { option ->
        ConfirmDialog(stringResource(R.string.set_lock_after_confirm, stringResource(lockAfterLabel(option))), stringResource(R.string.set_lock_after_hint),
            stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { choosingAfter = null; onLockAfter(option) }, onDismiss = { choosingAfter = null })
    }
    if (setting) PinSheet(offersFingerprint, onSave = { pin, again, finger ->
        // BR-SET-005 first, so the confirmation is only asked for a PIN that can be saved.
        when (val r = AppLock.checkPin(pin, again)) {
            is RuleResult.Rejected -> onInvalidPin(UserMessages.refusal(r.violation.ruleId, r.violation.detail))
            is RuleResult.Ok -> { setting = false; pending = Triple(pin, again, finger) }
        }
    }, onDismiss = { setting = false })
    pending?.let { (pin, again, finger) ->
        ConfirmDialog(stringResource(R.string.set_lock_on_confirm), stringResource(R.string.set_lock_hint), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { pending = null; onTurnOn(pin, again, finger) }, onDismiss = { pending = null })
    }
    if (removing) ConfirmDialog(stringResource(R.string.set_lock_off_confirm), stringResource(R.string.set_lock_off_body), stringResource(R.string.set_lock_off), stringResource(R.string.action_cancel),
        onConfirm = { removing = false; onTurnOff() }, onDismiss = { removing = false }, destructive = true)
}

fun lockAfterLabel(option: LockAfter): Int = when (option) {
    LockAfter.IMMEDIATELY -> R.string.lock_after_immediately
    LockAfter.ONE_MINUTE -> R.string.lock_after_one_minute
    LockAfter.FIVE_MINUTES -> R.string.lock_after_five_minutes
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PinSheet(offersFingerprint: Boolean, onSave: (String, String, Boolean) -> Unit, onDismiss: () -> Unit, error: Int? = null) {
    val keep = keepLanguage()
    var pin by rememberSaveable { mutableStateOf("") }
    var again by rememberSaveable { mutableStateOf("") }
    var fingerprint by rememberSaveable { mutableStateOf(offersFingerprint) }
    com.yourfinanceapp.app.ui.components.FormSheet(onDismiss, dirty = pin.isNotEmpty() || again.isNotEmpty()) {
        keep {
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("pin-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.set_pin_title), style = MaterialTheme.typography.titleLarge)
                AppTextField(pin, { if (it.length <= AppLock.PIN_LENGTH && it.all(Char::isDigit)) pin = it }, stringResource(R.string.set_pin), Modifier.testTag("pin"), password = true, keyboard = KeyboardType.NumberPassword)
                AppTextField(again, { if (it.length <= AppLock.PIN_LENGTH && it.all(Char::isDigit)) again = it }, stringResource(R.string.set_pin_again), Modifier.testTag("pin-again"), error = error?.let { stringResource(it) }, password = true, keyboard = KeyboardType.NumberPassword)
                if (offersFingerprint) SwitchRow(stringResource(R.string.set_fingerprint), fingerprint, { fingerprint = it }, Modifier.testTag("pin-fingerprint"), icon = "act_fingerprint")
                PrimaryButton(stringResource(R.string.action_save), { onSave(pin, again, fingerprint) }, Modifier.fillMaxWidth().testTag("pin-save"), icon = "act_lock")
                Spacer(Modifier.size(Spacing.l))
            }
        }
    }
}

// ---------------------------------------------------------------- about

/** The public repositories and the license of the code. */
val ABOUT_LINKS = listOf(
    R.string.about_repo_app to "https://github.com/DavidRamirez206/your-finance-app-android",
    R.string.about_repo_server to "https://github.com/DavidRamirez206/your-finance-app",
    R.string.about_license to "https://polyformproject.org/licenses/noncommercial/1.0.0",
)

/** FR-SET-011: what the app is, its version, and the credits of what it bundles. */
@Composable
fun AboutScreen(version: String, credits: String, onLegal: (String) -> Unit = {}, onContact: (String) -> Unit = {}) {
    var showing by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("about"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.set_version, version), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("about-version"))
            Text(stringResource(R.string.set_about_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.about_author), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("about-author"))
        }
        // The app is free and its code is public (PolyForm Noncommercial 1.0.0): anyone can review it.
        AppCard(Modifier.fillMaxWidth().testTag("about-code")) {
            val links = androidx.compose.ui.platform.LocalUriHandler.current
            Text(stringResource(R.string.about_code_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.about_code_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ABOUT_LINKS.forEachIndexed { i, (label, url) ->
                com.yourfinanceapp.app.ui.components.ListRow(stringResource(label), Modifier.testTag("about-link-$i"), subtitle = url.removePrefix("https://"),
                    onClick = { runCatching { links.openUri(url) } })
            }
        }
        // FR-SET-007, FR-SET-011: the legal documents and the contact.
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.legal_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            com.yourfinanceapp.app.ui.components.ListRow(stringResource(R.string.legal_terms), Modifier.testTag("about-terms"), onClick = { onLegal("terms") })
            com.yourfinanceapp.app.ui.components.ListRow(stringResource(R.string.legal_privacy), Modifier.testTag("about-privacy"), onClick = { onLegal("privacy") })
            val contact = stringResource(R.string.legal_contact_pending)
            com.yourfinanceapp.app.ui.components.ListRow(stringResource(R.string.legal_contact), Modifier.testTag("about-contact"), subtitle = contact, onClick = { onContact(contact) })
        }
        QuietButton(stringResource(R.string.set_credits), { showing = !showing }, Modifier.testTag("about-credits"))
        if (showing) Text(credits, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("about-credits-text"))
    }
}

/** The credits file as plain text: table rows become lines, Markdown marks are dropped (UI-XCT plain text). */
fun plainCredits(markdown: String): String = markdown.lines()
    .filterNot { it.startsWith("|---") || it.startsWith("| Asset") }
    .joinToString("\n") { line -> line.trim().trim('|').split('|').joinToString(" · ") { it.trim() }.replace("#", "").replace("`", "").replace("**", "").trim() }
    .replace(Regex("\n{3,}"), "\n\n").trim()

// ---------------------------------------------------------------- routes

@Composable
private fun report(): (RuleResult<*>) -> Unit {
    val notice = LocalNotice.current
    return { r -> notice.show(ActionMessages.of(Action.SETTINGS_SAVED, r), r is RuleResult.Rejected) }
}

@Composable
fun AdvancedSettingsRoute(model: OtherSettingsViewModel = viewModel()) {
    val prefs by model.preferences.collectAsState()
    val show = report()
    var day by remember { mutableIntStateOf(0) }
    val p = prefs ?: return
    AdvancedSettingsScreen(NumberFormat.fromCode(p.numberFormat), p.monthStartDay, onFormat = { model.numberFormat(it, show) }, onDay = { day = it })
    if (day != 0) ConfirmDialog(stringResource(R.string.set_month_start_confirm, day), stringResource(R.string.set_month_start_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
        onConfirm = { val d = day; day = 0; model.monthStartDay(d, show) }, onDismiss = { day = 0 })
}

@Composable
fun SecuritySettingsRoute(model: OtherSettingsViewModel = viewModel()) {
    val on by model.lockOn.collectAsState()
    val after by model.lockAfter.collectAsState()
    val notice = LocalNotice.current
    SecuritySettingsScreen(on, model.offersFingerprint, lockAfter = after, onLockAfter = { model.setLockAfter(it); notice.show(R.string.msg_done_set_saved, false) }, onTurnOn = { pin, again, finger ->
        when (val r = model.turnLockOn(pin, again, finger)) {
            is RuleResult.Rejected -> notice.show(UserMessages.refusal(r.violation.ruleId, r.violation.detail), true)
            is RuleResult.Ok -> notice.show(R.string.msg_done_set_lock_on, false)
        }
    }, onTurnOff = { model.turnLockOff(); notice.show(R.string.msg_done_set_lock_off, false) }, onInvalidPin = { notice.show(it, true) })
}

@Composable
fun AboutRoute() {
    val context = LocalContext.current
    val credits = remember { runCatching { context.assets.open("credits.md").bufferedReader().use { plainCredits(it.readText()) } }.getOrDefault("") }
    val navigator = com.yourfinanceapp.app.ui.common.LocalNavigator.current
    val notice = LocalNotice.current
    // The contact is copied, to paste in any email app.
    AboutScreen(BuildConfig.VERSION_NAME, credits, onLegal = { navigator.open(com.yourfinanceapp.app.ui.shell.Route.Legal(it)) }, onContact = { mail ->
        val copied = runCatching {
            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("email", mail))
        }.isSuccess
        notice.show(if (copied) R.string.legal_contact_copied else R.string.legal_copy_failed, !copied)
    })
}

/** FR-SET-007: the document in the app's language, read from the files bundled with the app. */
@Composable
fun LegalRoute(document: String) {
    val context = LocalContext.current
    val language = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language.takeIf { it == "es" } ?: "en"
    val name = if (document == "privacy") "privacy" else "terms"
    val text = remember(name, language) { runCatching { context.assets.open("legal/$name.$language.md").bufferedReader().use { it.readText() } }.getOrDefault("") }
    LegalScreen(text)
}

/** A legal document as plain text: headings stand out, tables read as lines, Markdown marks are dropped. */
@Composable
fun LegalScreen(markdown: String) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("legal"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        legalBlocks(markdown).forEach { (heading, line) ->
            if (heading) Text(line, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = Spacing.s))
            else Text(line, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * The blocks of a document, each marked as a heading or not. Lines wrapped in the file are joined into their
 * paragraph or list item; a blank line ends a paragraph; each list item and each table row is its own block.
 * Table separators and Markdown marks are dropped.
 */
fun legalBlocks(markdown: String): List<Pair<Boolean, String>> {
    val blocks = mutableListOf<Pair<Boolean, String>>()
    var open: StringBuilder? = null
    fun close() { open?.let { blocks += false to it.toString() }; open = null }
    val item = Regex("""^(- |\d+\. )""")
    for (raw in markdown.lines()) {
        val line = raw.trim()
        when {
            line.isEmpty() -> close()
            line.startsWith("|---") -> Unit
            line.startsWith("#") -> { close(); blocks += true to line.trimStart('#', ' ') }
            line.startsWith("|") -> { close(); blocks += false to line.trim('|').split('|').joinToString(" · ") { it.trim() } }
            item.containsMatchIn(line) -> { close(); open = StringBuilder(if (line.startsWith("- ")) "• " + line.removePrefix("- ") else line) }
            open != null -> open!!.append(' ').append(line)
            else -> open = StringBuilder(line)
        }
    }
    close()
    return blocks.map { (heading, text) -> heading to text.replace("**", "").replace("`", "").trim() }
}

// ---------------------------------------------------------------- appearance

/**
 * FR-SET-001, FR-SET-002, DEC-160, DEC-181: light, dark or following the phone; the neutral or the feminine theme;
 * in the feminine dark theme its three variants and white or black texts; and the app's sounds.
 */
@Composable
fun AppearanceSettingsScreen(
    mode: com.yourfinanceapp.rules.settings.AppearanceMode, feminine: Boolean, dark: Boolean,
    variant: com.yourfinanceapp.rules.settings.DarkIconColors, whiteText: Boolean, sounds: Boolean,
    onMode: (com.yourfinanceapp.rules.settings.AppearanceMode) -> Unit, onFeminine: (Boolean) -> Unit,
    onVariant: (com.yourfinanceapp.rules.settings.DarkIconColors) -> Unit, onWhiteText: (Boolean) -> Unit, onSounds: (Boolean) -> Unit,
) {
    androidx.compose.foundation.layout.Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("appearance"),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.m),
    ) {
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.set_mode), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.set_mode_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.s)) {
                listOf(com.yourfinanceapp.rules.settings.AppearanceMode.LIGHT to R.string.set_mode_light, com.yourfinanceapp.rules.settings.AppearanceMode.DARK to R.string.set_mode_dark,
                    com.yourfinanceapp.rules.settings.AppearanceMode.AUTOMATIC to R.string.set_mode_automatic).forEach { (m, label) ->
                    AppChip(stringResource(label), mode == m, { onMode(m) }, Modifier.testTag("mode-${m.code}"))
                }
            }
        }
        AppCard(Modifier.fillMaxWidth()) {
            SwitchRow(stringResource(R.string.menu_feminine_theme), feminine, onFeminine, Modifier.testTag("appearance-feminine"), description = stringResource(R.string.set_feminine_hint))
            // DEC-181: the variant colors the whole feminine theme, light or dark.
            if (feminine) {
                Text(stringResource(R.string.set_variant), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = Spacing.s))
                // One full-width option per variant, with its two colors, so the long names never wrap unevenly.
                androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.s)) {
                    listOf(com.yourfinanceapp.rules.settings.DarkIconColors.ROSE_HONEY to R.string.set_variant_rose_honey, com.yourfinanceapp.rules.settings.DarkIconColors.LILAC_HEAVEN to R.string.set_variant_lilac_heaven,
                        com.yourfinanceapp.rules.settings.DarkIconColors.ORCHID_LAVENDER to R.string.set_variant_orchid_lavender).forEach { (v, label) ->
                        VariantOption(stringResource(label), com.yourfinanceapp.app.ui.theme.darkFeminineIconColors(v), variant == v, { onVariant(v) }, Modifier.testTag("variant-${v.code}"))
                    }
                }
                // The text color is a choice of the dark mode (DEC-181).
                if (dark) SwitchRow(stringResource(R.string.set_white_text), whiteText, onWhiteText, Modifier.testTag("appearance-white-text"), description = stringResource(R.string.set_white_text_hint))
            }
        }
        AppCard(Modifier.fillMaxWidth()) {
            SwitchRow(stringResource(R.string.set_sounds), sounds, onSounds, Modifier.testTag("appearance-sounds"), description = stringResource(R.string.set_sounds_hint))
        }
    }
}

/** A variant of the feminine theme: its two colors, its name and a check when chosen (DEC-181). */
@Composable
private fun VariantOption(name: String, colors: Pair<String, String>, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
    androidx.compose.foundation.layout.Row(
        modifier.fillMaxWidth().clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
            .border(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, shape)
            .clickable(onClick = onClick).padding(horizontal = Spacing.m, vertical = 12.dp)
            .semantics { this.selected = selected },
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Spacing.m),
    ) {
        androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy((-6).dp)) {
            listOf(colors.first, colors.second).forEach {
                androidx.compose.foundation.layout.Box(Modifier.size(22.dp).clip(androidx.compose.foundation.shape.CircleShape).background(com.yourfinanceapp.app.ui.theme.hex(it))
                    .border(2.dp, MaterialTheme.colorScheme.surface, androidx.compose.foundation.shape.CircleShape))
            }
        }
        Text(name, style = MaterialTheme.typography.bodyLarge, color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f))
        if (selected) com.yourfinanceapp.app.ui.components.AppIcon("act_check", null, size = 22.dp, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun AppearanceSettingsRoute(model: OtherSettingsViewModel = viewModel()) {
    val prefs by model.preferences.collectAsState()
    val show = report()
    val p = prefs ?: return
    AppearanceSettingsScreen(
        mode = com.yourfinanceapp.rules.settings.AppearanceMode.entries.firstOrNull { it.code == p.appearanceMode } ?: com.yourfinanceapp.rules.settings.Appearance.DEFAULT_MODE,
        feminine = p.theme == com.yourfinanceapp.rules.settings.Theme.FEMININE.code, dark = com.yourfinanceapp.app.ui.theme.LocalThemeChoice.current.dark,
        variant = com.yourfinanceapp.rules.settings.DarkIconColors.fromCode(p.darkIconColors), whiteText = p.whiteText, sounds = p.soundsEnabled,
        onMode = { model.appearanceMode(it, show) },
        onFeminine = { model.theme(if (it) com.yourfinanceapp.rules.settings.Theme.FEMININE else com.yourfinanceapp.rules.settings.Theme.NEUTRAL, show) },
        onVariant = { model.darkVariant(it, show) }, onWhiteText = { model.whiteText(it, show) }, onSounds = { model.sounds(it, show) },
    )
}

