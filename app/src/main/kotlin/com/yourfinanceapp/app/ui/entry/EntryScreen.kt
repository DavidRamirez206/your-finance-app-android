package com.yourfinanceapp.app.ui.entry

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.auth.GoogleSignInResult
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.QuietButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.currency.OfferedCurrencies
import com.yourfinanceapp.rules.text.Search
import kotlinx.coroutines.delay

/**
 * The entry screens (UI-AUT-001, UI-AUT-002, DEC-163). [language] is the app's language; [chooseGoogleAccount]
 * opens Google's account chooser; [onError] plays the error sound.
 */
@Composable
fun EntryScreen(
    model: EntryModel,
    language: String,
    chooseGoogleAccount: suspend () -> GoogleSignInResult,
    /** FR-AUT-016: the session ended by itself with this many changes waiting; null when nobody was signed in. */
    waitingChanges: Int? = null,
    onError: () -> Unit = {},
) {
    BackHandler(enabled = model.step != EntryStep.SignIn && model.step != EntryStep.Preparing) { model.back() }
    LaunchedEffect(model.message) { if (model.message?.error == true) onError() }
    val reduce = LocalThemeChoice.current.reduceMotion
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing).imePadding().testTag("entry"),
    ) {
        TopRow(model, language)
        AnimatedContent(
            model.step,
            Modifier.fillMaxSize(),
            transitionSpec = { stepTransition(initialState, targetState, reduce) },
            contentKey = { it.javaClass.simpleName + ((it as? EntryStep.Register)?.page ?: "") },
            label = "entry",
        ) { step ->
            // Centered on the screen when it fits, scrolling when it does not; the registration steps stay at
            // the top so the content does not jump between pages of different heights.
            BoxWithConstraints(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                    .padding(horizontal = Spacing.xl, vertical = Spacing.l),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = if (step is EntryStep.Register) Arrangement.Top else Arrangement.Center,
            ) {
                Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
                    when (step) {
                        EntryStep.SignIn -> SignIn(model, waitingChanges, chooseGoogleAccount)
                        is EntryStep.Register -> Register(model, step.page, language)
                        EntryStep.Verify -> Verify(model)
                        EntryStep.Recover -> Recover(model)
                        EntryStep.Complete -> Complete(model, language)
                        EntryStep.Preparing -> Preparing()
                    }
                }
            }
            }
        }
    }
}

private fun order(step: EntryStep): Int = when (step) {
    EntryStep.SignIn -> 0
    is EntryStep.Register -> 1 + step.page
    EntryStep.Recover -> 1
    EntryStep.Verify, EntryStep.Complete -> 4
    EntryStep.Preparing -> 5
}

private fun stepTransition(from: EntryStep, to: EntryStep, reduce: Boolean): ContentTransform {
    if (reduce) return fadeIn() togetherWith fadeOut()
    val forward = order(to) >= order(from)
    return (slideInHorizontally { if (forward) it / 3 else -it / 3 } + fadeIn()) togetherWith
        (slideOutHorizontally { if (forward) -it / 3 else it / 3 } + fadeOut())
}

/** Back (except on the first screen) and the languages, each by its own name: anyone finds theirs at sight, before signing in (FR-AUT-011, DEC-228). */
@Composable
private fun TopRow(model: EntryModel, language: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.s, vertical = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        if (model.step != EntryStep.SignIn && model.step != EntryStep.Preparing) {
            IconButton({ model.back() }, Modifier.testTag("entry-back")) { AppIcon("act_back", stringResource(R.string.action_back)) }
        }
        if (model.step != EntryStep.Preparing) {
            val focus = LocalFocusManager.current
            FlowRow(
                Modifier.weight(1f).testTag("languages"), horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs), itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon("act_language", stringResource(R.string.language_title), size = 24.dp, tint = MaterialTheme.colorScheme.primary)
                Languages.all(language).forEach { l ->
                    AppChip(l.native, l.code == language, { focus.clearFocus(); if (l.code != language) model.setLanguage(l.code) }, Modifier.testTag("language-${l.code}"))
                }
            }
        }
    }
}

@Composable
private fun Header(title: String, body: String? = null, icon: String? = null) {
    Column(Modifier.fillMaxWidth().padding(top = Spacing.l, bottom = Spacing.s), horizontalAlignment = Alignment.CenterHorizontally) {
        icon?.let {
            AppIcon(it, null, size = 56.dp, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.size(Spacing.l))
        }
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        body?.let {
            Spacer(Modifier.size(Spacing.s))
            Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

/** A message in words (BR-XCT-017): red for errors, green for what went well. */
@Composable
private fun Message(model: EntryModel) {
    AnimatedVisibility(model.message != null) {
        val message = model.message ?: return@AnimatedVisibility
        val color = if (message.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(color.copy(alpha = 0.12f))
                .padding(Spacing.m).testTag(if (message.error) "entry-error" else "entry-info"),
            horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(if (message.error) "act_info" else "act_check", null, size = 22.dp, tint = color)
            Text(stringResource(message.text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** The message's text when it points at [field], so the field shows it too. */
@Composable
private fun errorOf(model: EntryModel, field: EntryField): String? =
    model.message?.takeIf { it.error && it.field == field }?.let { stringResource(it.text) }

@Composable
private fun Busy(model: EntryModel, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (model.busy) CircularProgressIndicator(Modifier.size(40.dp).testTag("entry-busy")) else content()
    }
}

@Composable
private fun SignIn(model: EntryModel, waitingChanges: Int?, chooseGoogleAccount: suspend () -> GoogleSignInResult) {
    var google by remember { mutableStateOf(false) }
    LaunchedEffect(google) {
        if (google) {
            model.google(chooseGoogleAccount)
            google = false
        }
    }
    Header(stringResource(R.string.app_name), stringResource(R.string.entry_sign_in_subtitle))
    waitingChanges?.let { waiting ->
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant).padding(Spacing.m).testTag("session-ended"),
            horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon("act_info", null, size = 22.dp, tint = MaterialTheme.colorScheme.primary)
            Text(
                if (waiting == 0) stringResource(R.string.entry_session_ended) else pluralStringResource(R.plurals.entry_session_ended_waiting, waiting, waiting),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    Message(model)
    AppTextField(model.email, { model.email = it; model.clear(EntryField.EMAIL) }, stringResource(R.string.entry_email), Modifier.testTag("email"), error = errorOf(model, EntryField.EMAIL), keyboard = KeyboardType.Email, text = com.yourfinanceapp.app.ui.components.TextSpec.email())
    AppTextField(model.password, { model.password = it; model.clear(EntryField.PASSWORD) }, stringResource(R.string.entry_password), Modifier.testTag("password"), error = errorOf(model, EntryField.PASSWORD), password = true, text = com.yourfinanceapp.app.ui.components.TextSpec.secret())
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        QuietButton(stringResource(R.string.entry_forgot_password), { model.go(EntryStep.Recover) }, Modifier.testTag("forgot"))
    }
    Busy(model) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            PrimaryButton(stringResource(R.string.entry_sign_in), model::signIn, Modifier.fillMaxWidth().testTag("sign-in"))
            Row(verticalAlignment = Alignment.CenterVertically) {
                HorizontalDivider(Modifier.weight(1f))
                Text(stringResource(R.string.entry_or), Modifier.padding(horizontal = Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider(Modifier.weight(1f))
            }
            SecondaryButton(stringResource(R.string.entry_google), { google = true }, Modifier.fillMaxWidth().testTag("google"))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = Spacing.l), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.entry_new_here), color = MaterialTheme.colorScheme.onSurfaceVariant)
        QuietButton(stringResource(R.string.entry_create_account), { model.go(EntryStep.Register(0)) }, Modifier.testTag("create-account"))
    }
}

@Composable
private fun Register(model: EntryModel, page: Int, language: String) {
    val progress by animateFloatAsState((page + 1) / 3f, label = "progress")
    LinearProgressIndicator(
        progress = { progress },
        Modifier.fillMaxWidth().height(8.dp).clip(MaterialTheme.shapes.small).testTag("register-progress"),
        trackColor = MaterialTheme.colorScheme.surfaceVariant,
    )
    Text(stringResource(R.string.entry_step_of, page + 1, 3), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    when (page) {
        0 -> {
            Header(stringResource(R.string.entry_register_names_title), stringResource(R.string.entry_register_names_body))
            Message(model)
            Names(model)
        }
        1 -> {
            Header(stringResource(R.string.entry_register_access_title), stringResource(R.string.entry_register_access_body))
            Message(model)
            AppTextField(model.email, { model.email = it; model.clear(EntryField.EMAIL) }, stringResource(R.string.entry_email), Modifier.testTag("email"), error = errorOf(model, EntryField.EMAIL), keyboard = KeyboardType.Email, text = com.yourfinanceapp.app.ui.components.TextSpec.email())
            AppTextField(
                model.password, { model.password = it; model.clear(EntryField.PASSWORD) }, stringResource(R.string.entry_password), Modifier.testTag("password"),
                error = errorOf(model, EntryField.PASSWORD), password = true, hint = stringResource(R.string.entry_password_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.secret(),
            )
            AppTextField(model.confirmation, { model.confirmation = it; model.clear(EntryField.CONFIRMATION) }, stringResource(R.string.entry_confirmation), Modifier.testTag("confirmation"), error = errorOf(model, EntryField.CONFIRMATION), password = true, text = com.yourfinanceapp.app.ui.components.TextSpec.secret())
        }
        else -> {
            Header(stringResource(R.string.entry_register_place_title), stringResource(R.string.entry_register_place_body))
            Message(model)
            Place(model, language)
        }
    }
    Busy(model) {
        PrimaryButton(
            stringResource(if (page == 2) R.string.entry_create_account else R.string.entry_next), model::next,
            Modifier.fillMaxWidth().padding(top = Spacing.s).testTag("next"),
        )
    }
}

@Composable
private fun Names(model: EntryModel) {
    AppTextField(model.firstName, { model.firstName = it; model.clear(EntryField.FIRST_NAME) }, stringResource(R.string.entry_first_name), Modifier.testTag("first-name"), error = errorOf(model, EntryField.FIRST_NAME), text = com.yourfinanceapp.app.ui.components.TextSpec.person())
    AppTextField(model.lastName, { model.lastName = it; model.clear(EntryField.LAST_NAME) }, stringResource(R.string.entry_last_name), Modifier.testTag("last-name"), error = errorOf(model, EntryField.LAST_NAME), text = com.yourfinanceapp.app.ui.components.TextSpec.person())
}

/** Country and local currency (DEC-163). */
@Composable
private fun Place(model: EntryModel, language: String) {
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    val countries = remember(language) { Countries.all(language) }
    PickerField(
        stringResource(R.string.entry_country), Countries.name(model.country, language), "pick-country",
        errorOf(model, EntryField.COUNTRY),
    ) { picking = "country" }
    PickerField(
        stringResource(R.string.entry_local_currency),
        OfferedCurrencies.of(model.currency)?.let { "${it.code} · ${it.name(language)}" }.orEmpty(), "pick-currency",
        errorOf(model, EntryField.CURRENCY),
    ) { picking = "currency" }
    // DEC-207: the number format, asked with the country and the currency.
    Text(stringResource(R.string.set_number_format), style = MaterialTheme.typography.labelLarge)
    Text(stringResource(R.string.entry_number_format_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        com.yourfinanceapp.rules.money.NumberFormat.entries.forEach { f ->
            com.yourfinanceapp.app.ui.components.AppChip(f.format(123_456_78), f == model.numberFormat, { model.numberFormat = f }, Modifier.testTag("entry-format-${f.code}"))
        }
    }
    when (picking) {
        "country" -> Picker(
            stringResource(R.string.entry_country), countries.map { Triple(it.code, it.name, it.code) },
            onPick = { model.chooseCountry(it); picking = null }, onDismiss = { picking = null },
        )
        "currency" -> Picker(
            stringResource(R.string.entry_local_currency), OfferedCurrencies.all.map { Triple(it.code, it.name(language), "${it.code} ${it.symbol}") },
            onPick = { model.currency = it; model.clear(EntryField.CURRENCY); picking = null }, onDismiss = { picking = null },
        )
    }
}

/** Looks like a text field; opens a searchable list. */
@Composable
private fun PickerField(label: String, value: String, tag: String, error: String?, onClick: () -> Unit) {
    val color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline
    Column {
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).border(1.dp, color, MaterialTheme.shapes.small)
                .clickable(role = Role.Button, onClick = onClick).padding(horizontal = Spacing.l, vertical = Spacing.m).testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value.ifEmpty { stringResource(R.string.entry_choose) }, style = MaterialTheme.typography.bodyLarge,
                    color = if (value.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            }
            AppIcon("act_expand", null, size = 20.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        error?.let { Text(it, Modifier.padding(start = Spacing.l, top = Spacing.xs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

/** A searchable list in a sheet: rows of (code, name, detail); the search follows FR-XCT search (DEC-092). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Picker(title: String, rows: List<Triple<String, String, String>>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(rows, query) { Search.filter(rows, query) { listOf(it.first, it.second, it.third) } }
    val keep = keepLanguage()
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { keep {
        Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            AppTextField(query, { query = it }, stringResource(R.string.entry_search), Modifier.testTag("picker-search"), icon = "act_search", text = com.yourfinanceapp.app.ui.components.TextSpec.query())
            if (shown.isEmpty()) {
                Text(stringResource(R.string.search_none), Modifier.padding(vertical = Spacing.m), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(Modifier.fillMaxWidth().testTag("picker-list")) {
                items(shown, key = { it.first }) { (code, name, detail) ->
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { onPick(code) }
                            .padding(horizontal = Spacing.s, vertical = Spacing.m).testTag("pick-$code"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    } }
}

/** UI-AUT-002: verify the email, check spam, resend. */
@Composable
private fun Verify(model: EntryModel) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val retryAt = model.resendAt?.toEpochMilli()
    LaunchedEffect(retryAt) {
        while (retryAt != null && now < retryAt) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    val wait = retryAt?.let { ((it - now + 999) / 1000).coerceAtLeast(0) } ?: 0
    Header(stringResource(R.string.entry_verify_title), stringResource(R.string.entry_verify_body, model.verifyingEmail), icon = "nav_notifications")
    Message(model)
    Busy(model) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            PrimaryButton(stringResource(R.string.entry_verified), model::verified, Modifier.fillMaxWidth().testTag("verified"))
            SecondaryButton(
                if (wait > 0) stringResource(R.string.entry_resend_in, wait / 60, wait % 60) else stringResource(R.string.entry_resend),
                model::resend, Modifier.fillMaxWidth().testTag("resend"), enabled = wait == 0L,
            )
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                QuietButton(stringResource(R.string.entry_use_another_account), model::useAnotherAccount, Modifier.testTag("another-account"))
            }
        }
    }
}

@Composable
private fun Recover(model: EntryModel) {
    Header(stringResource(R.string.entry_recover_title), stringResource(R.string.entry_recover_body), icon = "act_unlock")
    Message(model)
    AppTextField(model.email, { model.email = it; model.clear(EntryField.EMAIL) }, stringResource(R.string.entry_email), Modifier.testTag("email"), error = errorOf(model, EntryField.EMAIL), keyboard = KeyboardType.Email, text = com.yourfinanceapp.app.ui.components.TextSpec.email())
    Busy(model) { PrimaryButton(stringResource(R.string.entry_recover_send), model::recover, Modifier.fillMaxWidth().testTag("recover")) }
}

/** BR-AUT-012: the first Google sign-in, or an account verified on another device. */
@Composable
private fun Complete(model: EntryModel, language: String) {
    Header(stringResource(R.string.entry_complete_title), stringResource(R.string.entry_complete_body))
    Message(model)
    Names(model)
    Place(model, language)
    Busy(model) { PrimaryButton(stringResource(R.string.entry_complete_continue), model::complete, Modifier.fillMaxWidth().testTag("complete")) }
}

@Composable
private fun Preparing() {
    Column(Modifier.fillMaxWidth().padding(top = 120.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        CircularProgressIndicator(Modifier.size(56.dp).testTag("preparing"))
        Text(stringResource(R.string.entry_preparing), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}
