package com.yourfinanceapp.app

import android.os.Bundle
import com.yourfinanceapp.app.core.sync.UploadWorker
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.CompositionLocalProvider
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.currencies.LocalRates
import com.yourfinanceapp.app.ui.currencies.RateSource
import com.yourfinanceapp.app.ui.shell.AppScreen
import com.yourfinanceapp.rules.money.NumberFormat
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.yourfinanceapp.app.auth.FirebaseIdentity
import com.yourfinanceapp.app.ui.entry.EntryScreen
import com.yourfinanceapp.app.ui.entry.EntryViewModel
import com.yourfinanceapp.app.ui.feedback.Feedback
import com.yourfinanceapp.app.ui.feedback.SoundEvent
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.navigation3.runtime.rememberNavBackStack
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.inAppLanguage
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.auth.SignOut
import com.yourfinanceapp.app.settings.domain.AccountDeletion
import com.yourfinanceapp.app.settings.domain.DeletionScope
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.LockRecovery
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.ui.shell.AppShell
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.shell.LockExits
import com.yourfinanceapp.app.ui.shell.LockScreen
import com.yourfinanceapp.app.ui.shell.LockState
import com.yourfinanceapp.app.ui.shell.NavigationBarScrim
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shell.ShellActions
import com.yourfinanceapp.app.ui.shell.ShellState
import com.yourfinanceapp.app.ui.shell.drawBehindSystemBars
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.theme.systemReducesMotion
import com.yourfinanceapp.rules.currency.RateTable
import com.yourfinanceapp.rules.settings.AppearanceMode
import com.yourfinanceapp.rules.auth.ProfileIcons
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The app's only activity: theme and language from the preferences, the app lock, and the shell (phase 6). */
@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject lateinit var db: AppDatabase
    @Inject lateinit var settings: SettingsUseCases
    @Inject lateinit var lock: DeviceLock
    @Inject lateinit var identity: FirebaseIdentity
    @Inject lateinit var recovery: LockRecovery
    @Inject lateinit var signOut: SignOut
    @Inject lateinit var deletion: AccountDeletion
    @Inject lateinit var endedSession: com.yourfinanceapp.app.auth.EndedSession
    @Inject lateinit var streakReporter: com.yourfinanceapp.app.streaks.domain.StreakReporter
    @Inject lateinit var online: com.yourfinanceapp.app.core.sync.OnlineCommands
    @Inject lateinit var goals: com.yourfinanceapp.app.goals.domain.GoalUseCases
    @Inject lateinit var api: com.yourfinanceapp.app.core.net.ApiClient
    @Inject lateinit var rateRefresher: com.yourfinanceapp.app.currencies.domain.CurrencyRefresher
    @Inject lateinit var notifications: com.yourfinanceapp.app.notifications.domain.NotificationUseCases

    /** What the app was opened for from a notification or a widget, until it is followed. */
    private val openings = com.yourfinanceapp.app.ui.shell.Openings()

    private val entry: EntryViewModel by viewModels()

    /** BR-CUR-005: the rates every form converts with. */
    private val storedRates by lazy { RateSource(DeviceRates(db)::observe) }

    /** Sounds follow the user's setting (ADR-0034); read when each one plays. */
    @Volatile private var soundsOn = true
    private val feedback by lazy { Feedback(applicationContext) { soundsOn } }

    /** Recomputed when the app comes back and after each unlock: the lock is not observable by itself. */
    private val locked = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        drawBehindSystemBars()
        feedback.preload()
        openings.start(intent, savedInstanceState)
        setContent { App() }
        // A change saved on this phone goes up at once when there is a connection: each new command in the
        // queue starts the upload (the counting is after the commit, so the upload always finds it).
        lifecycleScope.launch {
            com.yourfinanceapp.app.core.sync.UploadOnChange.watch(db.outbox().observeToSend()) {
                com.yourfinanceapp.app.core.guarded("upload on change", Unit) { UploadWorker.schedule(this@MainActivity) }
            }
        }
        // A debt closed or a goal reached sounds as a celebration (ADR-0034).
        lifecycleScope.launch { com.yourfinanceapp.app.ui.feedback.Milestones(db, goals).watch().collect { feedback.play(it) } }
        // DEC-179: each opening brings the latest rates the server stored, so a new currency has its rate at once.
        lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onStart(owner: androidx.lifecycle.LifecycleOwner) {
                lifecycleScope.launch { rateRefresher.refresh() }
            }
        })
        // BR-CAT-007: default category names in the stored language from the first screen on.
        lifecycleScope.launch { settings.followLanguage() }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        openings.take(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        openings.save(outState)
    }

    override fun onStart() {
        super.onStart()
        lock.onForeground()
        locked.value = lock.locked
    }

    override fun onStop() {
        lock.onBackground()
        super.onStop()
    }

    @Composable
    private fun App() {
        val stored by remember(db) {
            combine(db.preferences().observe(), db.profile().observe(), db.notifications().observeUnreadCount(), db.currencies().observeOwned()) { p, profile, unread, currencies ->
                Stored(p ?: PreferencesEntity(), profile, unread, currencies.firstOrNull { it.isLocal }?.code ?: RateTable.BASE)
            }
        }.collectAsState(null)
        // Until the database answers it is not known whether anyone is signed in: nothing is decided and only the
        // window's background shows, so a restored app neither flashes the entry nor forgets its screens.
        val (prefs, profile, unread, localCurrency) = stored ?: return
        // FR-AUT-016: the data of an ended session stays on the phone, behind the sign-in, until its user is back.
        val ended = endedSession.userId.collectAsState().value != null
        val signedIn = profile != null && !ended
        val waiting by remember(db) { db.outbox().observeCount() }.collectAsState(0)
        // The email of the account that has to come back is already written.
        LaunchedEffect(ended) {
            if (ended && entry.model.email.isBlank()) entry.model.email = profile?.email.orEmpty()
            // The same user still has the PIN to give; for another one the lock of the previous user is gone.
            if (!ended) locked.value = lock.locked
        }
        // A sign-out shows the entry from its first step, never the step it was left on (such as "Preparing").
        var hadProfile by remember { mutableStateOf(false) }
        // FR-NOT-004: since Android 13 nothing is shown without this permission, pushes included; asked once signed in.
        val askNotify = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
        LaunchedEffect(signedIn) {
            if (signedIn) {
                hadProfile = true
                if (com.yourfinanceapp.app.notifications.push.NotifyPermission.needed(this@MainActivity)) {
                    com.yourfinanceapp.app.core.guarded("notify permission", Unit) { askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
                }
                // DEC-158: signing in in the foreground is an opening of the day.
                com.yourfinanceapp.app.core.guardedSuspend("streak sign-in", Unit) { streakReporter.signedIn() }
            }
            else if (hadProfile) {
                hadProfile = false
                // An ended session waits for its own user, whose email is already written.
                if (ended) entry.model.go(com.yourfinanceapp.app.ui.entry.EntryStep.SignIn) else entry.model.forget()
                // DEC-222: a deletion ends the session, so the sign-in is where it is told.
                deletion.takeDeleted()?.let { entry.model.tell(if (it == DeletionScope.DATA) R.string.msg_done_set_data_deleted else R.string.msg_done_set_profile_deleted) }
            }
        }
        val display = Display(
            format = runCatching { NumberFormat.fromCode(prefs.numberFormat) }.getOrDefault(NumberFormat.COMMA_DOT),
            hideAmounts = prefs.hideAmounts,
            localCurrency = localCurrency,
            language = prefs.language,
        )
        soundsOn = prefs.soundsEnabled
        val choice = ThemeChoice.from(prefs.theme, prefs.appearanceMode, prefs.whiteText, prefs.darkIconColors, isSystemInDarkTheme(), systemReducesMotion())
        val scope = rememberCoroutineScope()
        // 5.2: the screens the user was on survive the lock (it only covers them); signing out starts again at home.
        val backStack = rememberNavBackStack(Route.Home)
        // BR-SET-001: and so does what was being typed on them.
        val shown = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        // FR-NOT-004: a touched notification opens what it is about, once the app is unlocked and signed in.
        val pendingOpen = openings.notification
        androidx.compose.runtime.LaunchedEffect(pendingOpen, signedIn, locked.value) {
            if (pendingOpen == null || !signedIn || locked.value) return@LaunchedEffect
            val id = openings.takeNotification() ?: return@LaunchedEffect
            val pushed = openings.takeTarget()
            // Taking it changes the key of this effect, which would stop it halfway: the rest runs on its own.
            scope.launch {
                com.yourfinanceapp.app.notifications.push.SystemNotifications(this@MainActivity).answered(id)
                val route = com.yourfinanceapp.app.ui.notifications.NotificationTargets.follow(db, notifications.open(id), pushed) ?: return@launch
                if (backStack.lastOrNull() != route) backStack.add(route)
            }
        }
        // FR-HOM-015: and a button of a widget, a new transaction of its type; what was open stays under it.
        val pendingRecord = openings.record
        androidx.compose.runtime.LaunchedEffect(pendingRecord, signedIn, locked.value) {
            if (pendingRecord == null || !signedIn || locked.value) return@LaunchedEffect
            val route = Route.NewTransaction(type = openings.takeRecord()?.code)
            if (backStack.lastOrNull() != route) backStack.add(route)
        }
        val pendingScreen = openings.screen
        androidx.compose.runtime.LaunchedEffect(pendingScreen, signedIn, locked.value) {
            if (pendingScreen == null || !signedIn || locked.value) return@LaunchedEffect
            val name = openings.takeScreen() ?: return@LaunchedEffect
            scope.launch {
                val route = com.yourfinanceapp.app.widget.WidgetScreens.route(db, name) ?: return@launch
                if (backStack.lastOrNull() != route) backStack.add(route)
            }
        }
        androidx.compose.runtime.LaunchedEffect(signedIn) {
            if (!signedIn) shown.removeState(SHELL)
            if (!signedIn && (backStack.size != 1 || backStack.firstOrNull() != Route.Home)) { backStack.clear(); backStack.add(Route.Home) }
        }
        // The language layer replaces the context: the screens find the activity's result registry (camera,
        // gallery, files) here, not through that context.
        CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides this@MainActivity) {
        Localized(prefs.language) {
            AppTheme(choice) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when {
                        ended -> EntryScreen(
                            entry.model, prefs.language,
                            chooseGoogleAccount = { identity.signInWithGoogle(this@MainActivity) },
                            waitingChanges = waiting.takeIf { profile != null },
                            onError = { feedback.play(SoundEvent.ERROR) },
                        )
                        locked.value -> LockScreen(
                            LockState(fingerprint = lock.fingerprintAllowed, needsSignIn = lock.needsSignIn, pinLength = lock.pinLength),
                            onPin = { pin -> lock.unlock(pin).also { if (it) locked.value = false } },
                            onFingerprint = ::askFingerprint,
                            waitLeft = lock::waitLeft,
                            exits = remember { lockExits() },
                        )
                        profile == null -> EntryScreen(
                            entry.model, prefs.language,
                            chooseGoogleAccount = { identity.signInWithGoogle(this@MainActivity) },
                            onError = { feedback.play(SoundEvent.ERROR) },
                        )
                        // Around the whole shell: what opens over a screen, such as a transaction's detail, shows figures too (BR-SET-002, BR-SET-003).
                        else -> CompositionLocalProvider(LocalDisplay provides display, LocalRates provides storedRates) { shown.SaveableStateProvider(SHELL) { AppShell(
                            ShellState(
                                name = listOf(profile.firstName, profile.lastName).filter { it.isNotBlank() }.joinToString(" ").ifBlank { profile.username },
                                profileIcon = profile.profileIcon.ifBlank { ProfileIcons.DEFAULT },
                                unreadNotifications = unread,
                                dark = choice.dark,
                                hideAmounts = prefs.hideAmounts,
                                userId = profile.userId,
                                photoVersion = profile.photoVersion,
                                api = api,
                            ),
                            ShellActions(
                                // The menu's switch picks light or dark; "automatic" is offered again in Settings.
                                onDark = { on -> scope.launch { settings.setAppearanceMode(if (on) AppearanceMode.DARK else AppearanceMode.LIGHT) } },
                                onHideAmounts = { on -> scope.launch { settings.setHideAmounts(on) } },
                            ),
                            backStack,
                            screen = { route -> AppScreen(route) },
                            onError = { feedback.play(SoundEvent.ERROR) },
                            onSound = feedback::play,
                            streakRises = streakReporter.rises,
                            onlineState = online.state.collectAsState().value,
                            onRetryOnline = online::retry,
                            onGiveUpOnline = online::giveUp,
                            screenHost = { content -> com.yourfinanceapp.app.ui.transactions.TransactionDetailHost(content) },
                        ) } }
                    }
                    NavigationBarScrim()
                }
            }
        }
        }
    }

    /** BR-SET-005, BR-SET-011: getting in without the PIN, by signing in again or signing out. */
    private fun lockExits() = LockExits(
        hasPassword = identity.hasPassword(),
        offersFingerprint = lock.offersFingerprint,
        signInAgain = { password -> recovery.open { if (password != null) identity.signInAgainWithPassword(password) else identity.signInAgainWithGoogle(this) } },
        newPin = lock::turnOn,
        signOut = { confirmed, done -> lifecycleScope.launch { done(signOut.request(confirmed)) } },
        onOpen = { locked.value = lock.locked },
    )

    /** BR-SET-005: the system's fingerprint prompt; cancelling it leaves the PIN. */
    private fun askFingerprint() {
        if (!lock.fingerprintAllowed) return
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                lock.unlockedWithFingerprint()
                locked.value = lock.locked
            }
        })
        val texts = inAppLanguage()
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(texts.getString(R.string.lock_fingerprint_title))
            .setNegativeButtonText(texts.getString(R.string.lock_use_pin))
            .build()
        runCatching { prompt.authenticate(info) }
    }

    /** What the whole app is drawn from; nothing shows until the device answers. */
    private data class Stored(val preferences: PreferencesEntity, val profile: com.yourfinanceapp.app.core.db.ProfileEntity?, val unread: Int, val localCurrency: String)

    private companion object {
        const val SHELL = "shell"
    }
}
