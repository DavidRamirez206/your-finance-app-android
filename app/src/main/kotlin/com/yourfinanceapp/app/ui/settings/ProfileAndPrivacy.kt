package com.yourfinanceapp.app.ui.settings

import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.background
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.border
import android.app.Activity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.auth.FirebaseIdentity
import com.yourfinanceapp.app.auth.OnlineChange
import com.yourfinanceapp.app.auth.ProfileEditor
import com.yourfinanceapp.app.auth.SignOut
import com.yourfinanceapp.app.auth.SignOutResult
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.ProfileEntity
import com.yourfinanceapp.app.settings.domain.AccountDeletion
import com.yourfinanceapp.app.settings.domain.DeletionResult
import com.yourfinanceapp.app.settings.domain.DeletionScope
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.settings.domain.SignInAgain
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.components.AppCard
import com.yourfinanceapp.app.ui.components.AppChip
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.AppTextField
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.entry.Languages
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.icon.IconCatalog
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val editor: ProfileEditor,
    private val settings: SettingsUseCases,
    private val signOut: SignOut,
    private val deletion: AccountDeletion,
    private val identity: FirebaseIdentity,
    /** To read the user's own photo (DEC-134). */
    val api: com.yourfinanceapp.app.core.net.ApiClient,
) : ViewModel() {
    val profile: StateFlow<ProfileEntity?> = editor.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val preferences = settings.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** AC-AUT-014-04. */
    fun photoChangesAvailable(): Boolean = editor.photoChangesAvailable()

    /** ADR-0025: a password account signs in again with its password; a Google-only one with Google. */
    val hasPassword: Boolean get() = identity.hasPassword()

    fun names(first: String, last: String, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val r = editor.changeNames(first, last); done(ActionMessages.of(Action.PROFILE_SAVED, r), r is RuleResult.Rejected)
    }

    /** FR-AUT-014: a photo picked or taken, read and checked; the user then places it in the circle (DEC-100). */
    fun preparePhoto(resolver: android.content.ContentResolver, uri: android.net.Uri, ready: (PreparedPhoto) -> Unit, refused: (Int) -> Unit) = viewModelScope.launch {
        val size = runCatching { resolver.openFileDescriptor(uri, "r")?.use { it.statSize } }.getOrNull() ?: -1L
        val encoder = com.yourfinanceapp.app.auth.BitmapPhotoEncoder(resolver, uri)
        val source = encoder.inspect(size)
        val checked = source?.let { editor.checkPhoto(it) }
        val preview = if (checked is RuleResult.Ok) encoder.preview() else null
        if (source == null || preview == null || checked !is RuleResult.Ok) {
            val violation = (checked as? RuleResult.Rejected)?.violation
            refused(ActionMessages.of(Action.PHOTO_SET, OnlineChange.Rejected(violation?.ruleId ?: "BR-AUT-011", violation?.detail ?: "format")))
        } else ready(PreparedPhoto(source, encoder, preview.asImageBitmap()))
    }

    /** [left] and [top], in pixels of the whole image, are where the user left the circle. */
    fun uploadPhoto(photo: PreparedPhoto, left: Int, top: Int, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val change = editor.setPhoto(photo.source, left, top, photo.encoder)
        done(ActionMessages.of(Action.PHOTO_SET, change), change !is OnlineChange.Done)
    }

    fun removePhoto(done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val change = editor.removePhoto()
        done(ActionMessages.of(Action.PHOTO_REMOVED, change), change !is OnlineChange.Done)
    }

    fun icon(key: String, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val r = editor.changeIcon(key); done(ActionMessages.of(Action.PROFILE_SAVED, r), r is RuleResult.Rejected)
    }

    fun language(code: String, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val r = settings.setLanguage(code); done(ActionMessages.of(Action.SETTINGS_SAVED, r), r is RuleResult.Rejected)
    }

    fun username(value: String, done: (OnlineChange) -> Unit) = viewModelScope.launch { done(editor.changeUsername(value)) }

    fun email(value: String, confirmed: Boolean, done: (OnlineChange) -> Unit) = viewModelScope.launch { done(editor.changeEmail(value, confirmed)) }

    fun emailOptOut(optOut: Boolean, done: (Int, Boolean) -> Unit) = viewModelScope.launch {
        val r = settings.setEmailOptOut(optOut); done(ActionMessages.of(Action.SETTINGS_SAVED, r), r is RuleResult.Rejected)
    }

    fun signOut(confirmed: Boolean, done: (SignOutResult) -> Unit) = viewModelScope.launch { done(signOut.request(confirmed)) }

    /** FR-SET-009, FR-SET-010: after confirming, the user signs in again; then the server deletes. */
    fun delete(scope: DeletionScope, password: String?, activity: Activity?, done: (DeletionResult) -> Unit) = viewModelScope.launch {
        done(deletion.delete(scope) {
            when {
                password != null -> identity.signInAgainWithPassword(password)
                activity != null -> identity.signInAgainWithGoogle(activity)
                else -> SignInAgain.CANCELLED
            }
        })
    }
}

// ---------------------------------------------------------------- profile

/** What the profile asks to do; each change is confirmed or sent by the route. */
data class ProfileActions(
    val onNames: (String, String) -> Unit = { _, _ -> },
    val onUsername: (String) -> Unit = {},
    val onEmail: (String) -> Unit = {},
    val onIcon: (String) -> Unit = {},
    val onLanguage: (String) -> Unit = {},
    /** FR-AUT-014: camera, gallery or file; the photo replaces the icon. */
    val onCamera: () -> Unit = {},
    val onGallery: () -> Unit = {},
    val onFile: () -> Unit = {},
    val onRemovePhoto: () -> Unit = {},
    /** AC-AUT-014-04: without a connection the photo is not offered, and it says so. */
    val photoAvailable: () -> Boolean = { true },
    val api: com.yourfinanceapp.app.core.net.ApiClient? = null,
)

/** What the profile asks before changing (DEC-166). */
private enum class ProfileChange(val question: Int) { NAMES(R.string.set_names_confirm), USERNAME(R.string.set_username_confirm), ICON(R.string.set_icon_confirm) }

/** UI-SET-001, "General": name, last name, username, email, profile icon and language (FR-AUT-008 to FR-AUT-011). */
@Composable
fun ProfileScreen(profile: ProfileEntity, language: String, actions: ProfileActions) {
    var first by rememberSaveable(profile.firstName) { mutableStateOf(profile.firstName) }
    var last by rememberSaveable(profile.lastName) { mutableStateOf(profile.lastName) }
    var username by rememberSaveable(profile.username) { mutableStateOf(profile.username) }
    var email by rememberSaveable(profile.email) { mutableStateOf(profile.email) }
    var choosingIcon by rememberSaveable { mutableStateOf(false) }
    var viewing by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    // DEC-166: only the language applies at once; names, username and icon ask first (the email asks in its route).
    var asking by rememberSaveable { mutableStateOf<ProfileChange?>(null) }
    var pickedIcon by rememberSaveable { mutableStateOf(profile.profileIcon) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("profile"), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 6.1: the circle opens the photo large; its pencil offers how to change it.
            androidx.compose.foundation.layout.Box(Modifier.size(72.dp).clip(CircleShape).clickable { viewing = true }.testTag("profile-avatar")) {
                com.yourfinanceapp.app.ui.components.ProfilePhoto(actions.api, profile.userId, profile.photoVersion, 72.dp, Modifier.testTag("profile-photo")) {
                    AppIcon(profile.profileIcon, null, Modifier.size(72.dp).testTag("profile-icon"), size = 72.dp)
                }
            }
            Spacer(Modifier.width(Spacing.m))
            Column {
                Text("${profile.firstName} ${profile.lastName}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("@${profile.username}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        AppCard(Modifier.fillMaxWidth()) {
            AppTextField(first, { first = it }, stringResource(R.string.set_first_name), Modifier.testTag("profile-first"), text = com.yourfinanceapp.app.ui.components.TextSpec.person(required = true))
            AppTextField(last, { last = it }, stringResource(R.string.set_last_name), Modifier.testTag("profile-last"), text = com.yourfinanceapp.app.ui.components.TextSpec.person(required = true))
            SecondaryButton(stringResource(R.string.action_save), { asking = ProfileChange.NAMES }, Modifier.fillMaxWidth().testTag("profile-save-names"), enabled = first != profile.firstName || last != profile.lastName)
        }
        AppCard(Modifier.fillMaxWidth()) {
            AppTextField(username, { username = it.trim() }, stringResource(R.string.set_username), Modifier.testTag("profile-username"), hint = stringResource(R.string.set_online_hint), text = com.yourfinanceapp.app.ui.components.TextSpec.name())
            SecondaryButton(stringResource(R.string.set_change_username), { asking = ProfileChange.USERNAME }, Modifier.fillMaxWidth().testTag("profile-save-username"), enabled = username != profile.username)
            AppTextField(email, { email = it.trim() }, stringResource(R.string.set_email), Modifier.testTag("profile-email"), keyboard = KeyboardType.Email, text = com.yourfinanceapp.app.ui.components.TextSpec.email())
            SecondaryButton(stringResource(R.string.set_change_email), { actions.onEmail(email) }, Modifier.fillMaxWidth().testTag("profile-save-email"), enabled = email != profile.email)
        }
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.set_language), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Languages.all(language).forEach { l -> AppChip(l.native, l.code == language, { if (l.code != language) actions.onLanguage(l.code) }, Modifier.testTag("profile-language-${l.code}")) }
            }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
    asking?.let { change ->
        ConfirmDialog(stringResource(change.question), stringResource(R.string.set_profile_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = {
                asking = null
                when (change) {
                    ProfileChange.NAMES -> actions.onNames(first, last)
                    ProfileChange.USERNAME -> actions.onUsername(username)
                    ProfileChange.ICON -> actions.onIcon(pickedIcon)
                }
            }, onDismiss = { asking = null })
    }
    if (viewing) PhotoViewer(profile, actions.api, onEdit = { editing = true }, onClose = { viewing = false })
    if (editing) PhotoOptionsSheet(hasPhoto = profile.photoVersion != null, available = remember { actions.photoAvailable() }, onDismiss = { editing = false }, onPick = { option ->
        editing = false; viewing = false
        when (option) {
            PhotoOption.CAMERA -> actions.onCamera()
            PhotoOption.GALLERY -> actions.onGallery()
            PhotoOption.FILE -> actions.onFile()
            PhotoOption.ICON -> choosingIcon = true
            PhotoOption.REMOVE -> actions.onRemovePhoto()
        }
    })
    if (choosingIcon) AvatarSheet(profile.profileIcon, onPick = { key -> choosingIcon = false; if (key != profile.profileIcon) { pickedIcon = key; asking = ProfileChange.ICON } }, onDismiss = { choosingIcon = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AvatarSheet(selected: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val keep = keepLanguage()
    FormSheet(onDismiss) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().testTag("avatars"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.set_choose_avatar), style = MaterialTheme.typography.titleLarge)
                // 6.1: the avatars centered, the chosen one ringed.
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.m, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    IconCatalog.otherGroups.getValue("profile").forEach { key ->
                        val chosen = key == selected
                        AppIcon(key, null, Modifier.size(56.dp).clip(CircleShape)
                            .then(if (chosen) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, CircleShape).padding(4.dp) else Modifier).clickable { onPick(key) }.testTag("avatar-$key"), size = 56.dp)
                    }
                }
                Spacer(Modifier.size(Spacing.l))
            }
        }
    }
}

// ---------------------------------------------------------------- privacy

/** UI-SET-001, "Personal data and privacy": email opt-out and the two deletions (FR-SET-008 to FR-SET-010). */
@Composable
fun PrivacyScreen(emailOptOut: Boolean, onOptOut: (Boolean) -> Unit, onDelete: (DeletionScope) -> Unit) {
    var optOut by rememberSaveable { mutableStateOf<Boolean?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.s).testTag("privacy"), verticalArrangement = Arrangement.spacedBy(Spacing.l)) {
        AppCard(Modifier.fillMaxWidth()) {
            SwitchRow(stringResource(R.string.set_emails), !emailOptOut, { optOut = !it }, Modifier.testTag("privacy-emails"), description = stringResource(R.string.set_emails_hint))
        }
        AppCard(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.set_portability), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.set_delete_data_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecondaryButton(stringResource(R.string.set_delete_data), { onDelete(DeletionScope.DATA) }, Modifier.fillMaxWidth().testTag("privacy-delete-data"), icon = "act_delete")
            Text(stringResource(R.string.set_delete_profile_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SecondaryButton(stringResource(R.string.set_delete_profile), { onDelete(DeletionScope.PROFILE) }, Modifier.fillMaxWidth().testTag("privacy-delete-profile"), icon = "act_delete")
        }
    }
    // DEC-166: not in the list of settings applied at once.
    optOut?.let { value ->
        ConfirmDialog(stringResource(if (value) R.string.set_emails_off_confirm else R.string.set_emails_on_confirm), stringResource(R.string.set_emails_hint),
            stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { optOut = null; onOptOut(value) }, onDismiss = { optOut = null })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordSheet(onConfirm: (String) -> Unit, onDismiss: () -> Unit, error: Int? = null, busy: Boolean = false, onChange: () -> Unit = {}) {
    val keep = keepLanguage()
    // A secret stays in memory: it is never part of what Android keeps of the app (NFR-SEC-005).
    var password by remember { mutableStateOf("") }
    FormSheet(onDismiss, holds = listOf(password.length)) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().imePadding().testTag("password-sheet"), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.set_sign_in_again), style = MaterialTheme.typography.titleLarge)
                AppTextField(password, { password = it; onChange() }, stringResource(R.string.set_password), Modifier.testTag("password"), error = error?.let { stringResource(it) }, password = true, keyboard = KeyboardType.Password, text = com.yourfinanceapp.app.ui.components.TextSpec.secret())
                PrimaryButton(stringResource(R.string.action_confirm), { onConfirm(password) }, Modifier.fillMaxWidth().testTag("password-confirm"), enabled = password.isNotEmpty() && !busy)
                Spacer(Modifier.size(Spacing.l))
            }
        }
    }
}

// ---------------------------------------------------------------- routes

@Composable
fun ProfileRoute(model: ProfileViewModel = viewModel()) {
    val profile by model.profile.collectAsState()
    val prefs by model.preferences.collectAsState()
    val notice = LocalNotice.current
    var emailAsked by rememberSaveable { mutableStateOf<String?>(null) }
    var photoAsked by remember { mutableStateOf<PhotoFrom?>(null) }
    var removing by rememberSaveable { mutableStateOf(false) }
    // Android may close the app while the camera or the gallery is open: what was chosen is read again when it comes back.
    var chosen by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    var placing by remember { mutableStateOf<PreparedPhoto?>(null) }
    val p = profile ?: return
    fun online(action: Action, change: OnlineChange) = notice.show(ActionMessages.of(action, change), change !is OnlineChange.Done)
    ProfileScreen(p, prefs?.language ?: "en", ProfileActions(
        onNames = { f, l -> model.names(f, l, notice::show) },
        onUsername = { u -> model.username(u) { c -> online(Action.USERNAME_CHANGED, c) } },
        onEmail = { e -> model.email(e, false) { c -> if (c is OnlineChange.ConfirmFirst) emailAsked = e else online(Action.EMAIL_CHANGE_REQUESTED, c) } },
        onIcon = { i -> model.icon(i, notice::show) },
        onLanguage = { model.language(it, notice::show) },
        onCamera = { photoAsked = PhotoFrom.CAMERA },
        onGallery = { photoAsked = PhotoFrom.GALLERY },
        onFile = { photoAsked = PhotoFrom.FILE },
        onRemovePhoto = { removing = true },
        photoAvailable = model::photoChangesAvailable,
        api = model.api,
    ))
    val context = androidx.compose.ui.platform.LocalContext.current
    val use: (android.net.Uri?) -> Unit = { uri -> if (uri != null) chosen = uri }
    androidx.compose.runtime.LaunchedEffect(chosen) {
        chosen?.let { uri -> model.preparePhoto(context.contentResolver, uri, ready = { placing = it }, refused = { chosen = null; notice.show(it, true) }) }
    }
    val camera = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.TakePicture()) { ok -> if (ok) use(cameraPicture(context)) }
    val gallery = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(), use)
    val file = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent(), use)
    androidx.compose.runtime.LaunchedEffect(photoAsked) {
        when (photoAsked) {
            PhotoFrom.CAMERA -> {
                runCatching { camera.launch(cameraPicture(context)) }.onFailure { notice.show(R.string.set_photo_no_camera, true) }
            }
            PhotoFrom.GALLERY -> runCatching {
                gallery.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
            }.onFailure { notice.show(R.string.set_photo_no_picker, true) }
            PhotoFrom.FILE -> runCatching { file.launch("image/*") }.onFailure { notice.show(R.string.set_photo_no_picker, true) }
            null -> Unit
        }
        photoAsked = null
    }
    placing?.let { photo ->
        PhotoPlacer(photo, onConfirm = { left, top -> placing = null; chosen = null; model.uploadPhoto(photo, left, top, notice::show) }, onDismiss = { placing = null; chosen = null })
    }
    if (removing) {
        ConfirmDialog(stringResource(R.string.set_photo_remove_confirm), stringResource(R.string.set_photo_remove_body), stringResource(R.string.set_photo_remove), stringResource(R.string.action_cancel),
            onConfirm = { removing = false; model.removePhoto(notice::show) }, onDismiss = { removing = false }, destructive = true)
    }
    emailAsked?.let { e ->
        ConfirmDialog(stringResource(R.string.set_change_email_confirm), stringResource(R.string.auth_email_change_signs_out), stringResource(R.string.set_change_email), stringResource(R.string.action_cancel),
            onConfirm = { emailAsked = null; model.email(e, true) { c -> online(Action.EMAIL_CHANGE_REQUESTED, c) } }, onDismiss = { emailAsked = null })
    }
}

@Composable
fun PrivacyRoute(model: ProfileViewModel = viewModel(), hasPassword: Boolean = model.hasPassword) {
    val prefs by model.preferences.collectAsState()
    val notice = LocalNotice.current
    val activity = androidx.activity.compose.LocalActivity.current
    var confirming by rememberSaveable { mutableStateOf<DeletionScope?>(null) }
    var asking by rememberSaveable { mutableStateOf<DeletionScope?>(null) }
    // A refused password keeps the sheet, which says why, instead of asking everything again.
    var refused by rememberSaveable { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun finish(scope: DeletionScope, r: DeletionResult) =
        notice.show(ActionMessages.of(if (scope == DeletionScope.DATA) Action.DATA_DELETED else Action.PROFILE_DELETED, r), r != DeletionResult.Done)
    PrivacyScreen(prefs?.emailOptOut ?: false, onOptOut = { model.emailOptOut(it, notice::show) }, onDelete = { confirming = it })
    confirming?.let { scope ->
        val data = scope == DeletionScope.DATA
        ConfirmDialog(stringResource(if (data) R.string.set_delete_data_confirm else R.string.set_delete_profile_confirm),
            stringResource(if (data) R.string.set_delete_data_hint else R.string.set_delete_profile_hint),
            stringResource(if (data) R.string.set_delete_data else R.string.set_delete_profile), stringResource(R.string.action_cancel),
            onConfirm = {
                confirming = null
                if (hasPassword) { refused = null; asking = scope } else model.delete(scope, null, activity) { finish(scope, it) }
            }, onDismiss = { confirming = null }, destructive = true)
    }
    asking?.let { scope ->
        PasswordSheet(
            onConfirm = { pw ->
                busy = true
                refused = null
                model.delete(scope, pw, null) { r ->
                    busy = false
                    if (r == DeletionResult.Done || asking == null) { asking = null; finish(scope, r) } else refused = ActionMessages.of(Action.DATA_DELETED, r)
                }
            },
            onDismiss = { asking = null }, error = refused, busy = busy, onChange = { refused = null },
        )
    }
}

// ---------------------------------------------------------------- sign out

/** Sign-out with its confirmations; BR-XCT-005: with changes still to upload, the user can look at them first. */
@Composable
fun SignOutAction(model: ProfileViewModel = viewModel()) {
    val notice = LocalNotice.current
    val navigator = com.yourfinanceapp.app.ui.common.LocalNavigator.current
    var asking by rememberSaveable { mutableStateOf(false) }
    PrimaryButton(stringResource(R.string.set_sign_out), { asking = true }, Modifier.fillMaxWidth().testTag("profile-sign-out"), icon = "act_logout")
    if (asking) SignOutDialogs(
        signOut = { confirmed, done -> model.signOut(confirmed, done) },
        onDone = { asking = false; notice.show(ActionMessages.of(it), false) },
        onDismiss = { asking = false },
        onSeeChanges = { asking = false; navigator.open(com.yourfinanceapp.app.ui.shell.Route.PendingChanges) },
    )
}

/**
 * The questions of signing out, in the settings and on the lock screen: it is confirmed, and again when
 * changes still to upload would be lost. [onSeeChanges] shows them, where the app is open.
 */
@Composable
fun SignOutDialogs(signOut: (Boolean, (SignOutResult) -> Unit) -> Unit, onDone: (SignOutResult) -> Unit, onDismiss: () -> Unit, onSeeChanges: (() -> Unit)? = null) {
    var losing by rememberSaveable { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    fun leave(confirmed: Boolean) {
        leaving = true
        signOut(confirmed) { r -> leaving = false; if (r is SignOutResult.ConfirmLoss) losing = true else onDone(r) }
    }
    when {
        leaving -> SigningOutDialog()
        losing -> ConfirmDialog(stringResource(R.string.set_sign_out_confirm), stringResource(R.string.msg_aut_sign_out_loses), stringResource(R.string.set_sign_out),
            stringResource(if (onSeeChanges != null) R.string.pending_title else R.string.action_cancel),
            onConfirm = { leave(true) }, onDismiss = onSeeChanges ?: onDismiss, destructive = true, onClose = onDismiss)
        else -> ConfirmDialog(stringResource(R.string.set_sign_out_confirm), stringResource(R.string.set_sign_out_body), stringResource(R.string.set_sign_out), stringResource(R.string.action_cancel),
            onConfirm = { leave(false) }, onDismiss = onDismiss)
    }
}

/** Shown while the sign-out runs; it cannot be dismissed, so nothing else is touched meanwhile. */
@Composable
private fun SigningOutDialog() {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = {},
        properties = androidx.compose.ui.window.DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        androidx.compose.material3.Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp, modifier = Modifier.testTag("signing-out")) {
            Row(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                Spacer(Modifier.width(Spacing.m))
                Text(stringResource(R.string.set_signing_out), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

/** Where the camera leaves its picture: the app's shared cache folder, lent to it for this one picture. */
private fun cameraPicture(context: android.content.Context): android.net.Uri {
    val dir = java.io.File(context.cacheDir, com.yourfinanceapp.app.auth.DeviceAccountTraces.SHARED).apply { mkdirs() }
    return androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", java.io.File(dir, "camera.jpg"))
}

private enum class PhotoFrom { CAMERA, GALLERY, FILE }

/** A photo read and checked, waiting for the user to place it (DEC-100). */
class PreparedPhoto(
    val source: com.yourfinanceapp.app.auth.PhotoSource,
    val encoder: com.yourfinanceapp.app.auth.BitmapPhotoEncoder,
    val preview: androidx.compose.ui.graphics.ImageBitmap,
)

/**
 * DEC-100: the photo under a circle with a guide grid; dragging moves it so the user decides what shows. The
 * circle covers the shorter side of the image, so the photo moves along the longer one.
 */
@Composable
private fun PhotoPlacer(photo: PreparedPhoto, onConfirm: (Int, Int) -> Unit, onDismiss: () -> Unit) {
    val image = photo.preview
    val w = image.width.toFloat(); val h = image.height.toFloat()
    val side = minOf(w, h)
    // Where the square starts, in preview pixels; it begins in the middle.
    var left by remember { mutableStateOf((w - side) / 2f) }
    var top by remember { mutableStateOf((h - side) / 2f) }
    val keep = com.yourfinanceapp.app.ui.shell.keepLanguage()
    androidx.compose.ui.window.Dialog(onDismiss, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        keep {
            Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).padding(Spacing.l).testTag("photo-placer"), verticalArrangement = Arrangement.spacedBy(Spacing.l), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.set_photo_place), style = MaterialTheme.typography.titleMedium, color = androidx.compose.ui.graphics.Color.White)
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    val box = minOf(maxWidth, maxHeight)
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val boxPx = with(density) { box.toPx() }
                    // The square of the image fills the box; one preview pixel is this many screen pixels.
                    val scale = boxPx / side
                    androidx.compose.foundation.Canvas(
                        Modifier.size(box).clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).pointerInput(Unit) {
                            detectDragGestures { change, amount ->
                                change.consume()
                                left = (left - amount.x / scale).coerceIn(0f, w - side)
                                top = (top - amount.y / scale).coerceIn(0f, h - side)
                            }
                        }.testTag("photo-drag"),
                    ) {
                        drawImage(image, dstOffset = androidx.compose.ui.unit.IntOffset((-left * scale).toInt(), (-top * scale).toInt()),
                            dstSize = androidx.compose.ui.unit.IntSize((w * scale).toInt(), (h * scale).toInt()))
                        // Outside the circle is dimmed; inside, a grid of thirds guides the framing.
                        val circle = androidx.compose.ui.graphics.Path().apply { addOval(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height)) }
                        clipPath(circle, androidx.compose.ui.graphics.ClipOp.Difference) {
                            drawRect(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f))
                        }
                        val line = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.6f)
                        for (i in 1..2) {
                            drawLine(line, androidx.compose.ui.geometry.Offset(size.width * i / 3, 0f), androidx.compose.ui.geometry.Offset(size.width * i / 3, size.height), 1.5f)
                            drawLine(line, androidx.compose.ui.geometry.Offset(0f, size.height * i / 3), androidx.compose.ui.geometry.Offset(size.width, size.height * i / 3), 1.5f)
                        }
                        drawCircle(androidx.compose.ui.graphics.Color.White, radius = size.minDimension / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
                    }
                }
                Text(stringResource(R.string.set_photo_place_hint), style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.8f))
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    SecondaryButton(stringResource(R.string.action_cancel), onDismiss, Modifier.weight(1f).testTag("photo-place-cancel"))
                    PrimaryButton(stringResource(R.string.action_save), {
                        // Back to pixels of the whole image, as shown after its orientation.
                        val factor = photo.source.width.toFloat() / w
                        onConfirm((left * factor).toInt(), (top * factor).toInt())
                    }, Modifier.weight(1f).testTag("photo-place-save"), icon = "act_save")
                }
            }
        }
    }
}

private enum class PhotoOption { CAMERA, GALLERY, FILE, ICON, REMOVE }

/** 6.1: the photo (or the icon) large on a dark background, with back and a pencil to change it. */
@Composable
private fun PhotoViewer(profile: ProfileEntity, api: com.yourfinanceapp.app.core.net.ApiClient?, onEdit: () -> Unit, onClose: () -> Unit) {
    val keep = com.yourfinanceapp.app.ui.shell.keepLanguage()
    androidx.compose.ui.window.Dialog(onClose, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        keep {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).testTag("photo-viewer")) {
                Row(Modifier.fillMaxWidth().padding(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.IconButton(onClose, Modifier.testTag("photo-viewer-back")) { AppIcon("act_back", stringResource(R.string.action_back), tint = androidx.compose.ui.graphics.Color.White, accent = androidx.compose.ui.graphics.Color.White) }
                    Text(stringResource(R.string.set_photo), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = androidx.compose.ui.graphics.Color.White)
                    androidx.compose.material3.IconButton(onEdit, Modifier.testTag("photo-viewer-edit")) { AppIcon("act_edit", stringResource(R.string.set_photo_edit), tint = androidx.compose.ui.graphics.Color.White, accent = androidx.compose.ui.graphics.Color.White) }
                }
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().padding(Spacing.l), contentAlignment = Alignment.Center) {
                    val side = minOf(maxWidth, maxHeight)
                    com.yourfinanceapp.app.ui.components.ProfilePhoto(api, profile.userId, profile.photoVersion, side) {
                        AppIcon(profile.profileIcon, null, Modifier.size(side * 0.7f), size = side * 0.7f)
                    }
                }
            }
        }
    }
}

/** 6.1: how to change the photo; removing it is offered only when there is one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhotoOptionsSheet(hasPhoto: Boolean, available: Boolean, onDismiss: () -> Unit, onPick: (PhotoOption) -> Unit) {
    val keep = keepLanguage()
    FormSheet(onDismiss) {
        keep {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).navigationBarsPadding().padding(bottom = Spacing.l).testTag("photo-options"), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(stringResource(R.string.set_photo_edit), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = Spacing.s))
                if (!available) Text(stringResource(R.string.set_photo_offline), Modifier.padding(Spacing.m).testTag("photo-offline"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOfNotNull(
                    Triple(PhotoOption.CAMERA, R.string.set_photo_camera, "act_camera").takeIf { available },
                    Triple(PhotoOption.GALLERY, R.string.set_photo_gallery, "act_gallery").takeIf { available },
                    Triple(PhotoOption.FILE, R.string.set_photo_file, "act_note").takeIf { available },
                    Triple(PhotoOption.ICON, R.string.set_choose_avatar, "act_icon_choice"),
                    Triple(PhotoOption.REMOVE, R.string.set_photo_remove, "act_delete").takeIf { hasPhoto && available },
                ).forEach { (option, label, icon) ->
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { onPick(option) }.padding(Spacing.m).testTag("photo-option-${option.name.lowercase()}"), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(icon, null, size = 24.dp)
                        Spacer(Modifier.width(Spacing.m))
                        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, color = if (option == PhotoOption.REMOVE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

