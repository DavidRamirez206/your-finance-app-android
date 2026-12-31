package com.yourfinanceapp.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Toast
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.yourfinanceapp.app.auth.FirebaseIdentity
import com.yourfinanceapp.app.core.Opening
import com.yourfinanceapp.app.ui.components.LocalInSight
import com.yourfinanceapp.app.ui.entry.EntryScreen
import com.yourfinanceapp.app.ui.entry.EntryViewModel
import com.yourfinanceapp.app.ui.home.HomeRoute
import com.yourfinanceapp.app.ui.home.HomeViewModel
import com.yourfinanceapp.app.ui.entry.firstDownload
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.navigation3.runtime.rememberNavBackStack
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.guarded
import com.yourfinanceapp.app.core.inAppLanguage
import com.yourfinanceapp.app.notifications.push.NoticeChannel
import com.yourfinanceapp.app.notifications.push.NotifyAccess
import com.yourfinanceapp.app.notifications.push.PhoneSettings
import com.yourfinanceapp.app.notifications.push.SystemNotifications
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.db.telling
import com.yourfinanceapp.app.auth.SignOut
import com.yourfinanceapp.app.settings.domain.AccountDeletion
import com.yourfinanceapp.app.settings.domain.DeletionScope
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.LockRecovery
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.ui.notifications.LocalNotify
import com.yourfinanceapp.app.ui.notifications.NotifyAsk
import com.yourfinanceapp.app.ui.notifications.NotifyAskDialog
import com.yourfinanceapp.app.ui.notifications.NotifyOptions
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
import kotlinx.coroutines.flow.distinctUntilChanged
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
    @Inject lateinit var notifications: com.yourfinanceapp.app.notifications.domain.NotificationUseCases
    @Inject lateinit var notifyAccess: NotifyAccess

    /** DEC-314: the question of each entry while the phone does not let the app notify. */
    private val notifyAsk: NotifyAsk by viewModels()
    private val homeModel: HomeViewModel by viewModels()
    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifyAccess.refresh()
        if (notifyAsk.onlySettings(granted, refusesNotify())) openPhone { PhoneSettings.notifications(it) } else showActivated()
    }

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

    /** DEC-322: there is something whole to show, it was drawn, and the phone no longer covers it with the icon it opens the app with. */
    private var ready = false
    private val drawn = mutableStateOf(false)
    private val inSight = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        Opening.app.begin()
        super.onCreate(savedInstanceState)
        drawBehindSystemBars()
        openings.start(intent, savedInstanceState)
        setContent { App() }
        keepIcon()
        // A change saved on this phone goes up at once when there is a connection: each new command in the
        // queue starts the upload (the counting is after the commit, so the upload always finds it).
        lifecycleScope.launch {
            com.yourfinanceapp.app.core.sync.UploadOnChange.watch(db.outbox().observeToSend()) {
                com.yourfinanceapp.app.core.guarded("upload on change", Unit) { UploadWorker.schedule(this@MainActivity) }
            }
        }
        lifecycleScope.launch {
            Opening.app.over()
            feedback.preload()
            // A debt closed or a goal reached sounds as a celebration (ADR-0034).
            com.yourfinanceapp.app.ui.feedback.Milestones(db, goals).watch().collect { feedback.play(it) }
        }
        // BR-CAT-007: default category names in the stored language from the first screen on.
        lifecycleScope.launch { settings.followLanguage() }
    }

    /**
     * DEC-322: the icon the phone opens the app with stays until there is something whole to show, so no empty screen is seen in
     * between. Never longer than [ICON_LIMIT_MS]: then the app shows what it has. The figures wait for it to leave: they would
     * rise behind it.
     */
    private fun keepIcon() {
        val content = findViewById<View>(android.R.id.content)
        val limit = SystemClock.uptimeMillis() + ICON_LIMIT_MS
        // Before Android 12 the icon is gone once the app draws, and there is none when the phone makes the activity again, for another text size.
        val gone = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lastNonConfigurationInstance == null) ICON_GONE_MS else 0L
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) splashScreen.setOnExitAnimationListener { icon ->
            icon.animate().alpha(0f).setDuration(ICON_LEAVES_MS).withEndAction { icon.remove() }
            // By then what is behind it can be seen.
            content.postDelayed({ inSight.value = true }, ICON_LEAVES_MS / 2)
        }
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!ready && SystemClock.uptimeMillis() < limit) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                content.post { drawn.value = true }
                content.postDelayed({ inSight.value = true }, gone)
                return true
            }
        })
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
        notifyAccess.refresh()
        notifyAsk.started()
    }

    override fun onResume() {
        super.onResume()
        notifyAsk.resumed()
        showActivated()
    }

    override fun onStop() {
        lock.onBackground()
        notifyAsk.stopped(isChangingConfigurations)
        super.onStop()
    }

    /** What the app itself opens for an answer, such as the camera: coming back from it is not entering the app again. */
    @Deprecated("Called by the system's own way of opening a screen for a result")
    @Suppress("DEPRECATION")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        notifyAsk.opening()
        super.startActivityForResult(intent, requestCode, options)
    }

    /** FR-NOT-008: asks for the permission to notify or, when the app has it and is silenced, or only one [channel] is, opens the phone's settings. */
    private fun activateNotifications(channel: NoticeChannel? = null) {
        notifyAsk.activating(refusesNotify(), channel)
        if (NotifyAccess.granted(this)) return openPhone { PhoneSettings.notifications(it, channel) }
        guarded("notify permission", Unit) { askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }

    /** Whether the user refused the permission once: the phone still shows its question. */
    private fun refusesNotify(): Boolean = ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.POST_NOTIFICATIONS)

    private fun openPhone(settings: (Context) -> Boolean) {
        if (!settings(this)) Toast.makeText(this, inAppLanguage().getString(R.string.not_blocked_unopened), Toast.LENGTH_LONG).show()
    }

    /** DEC-314: turned on from the app, one notification shows how they arrive. */
    private fun showActivated() {
        if (notifyAsk.takeActivated(notifyAccess.state.value)) SystemNotifications(this).example(notifyAsk.channel)
    }

    @Composable
    private fun App() {
        val stored by remember(db) {
            combine(
                db.preferences().observe(), db.profile().observe(), db.notifications().observeUnreadCount(), db.currencies().observeOwned(), db.sync().observe(),
            ) { p, profile, unread, currencies, sync ->
                Stored(p ?: PreferencesEntity(), profile, unread, currencies.firstOrNull { it.isLocal }?.code ?: RateTable.BASE, if (profile == null) null else sync.telling())
            }.distinctUntilChanged()
        }.collectAsState(null)
        // Until the database answers it is not known whether anyone is signed in: nothing is decided and only the
        // window's background shows, so a restored app neither flashes the entry nor forgets its screens.
        val (prefs, profile, unread, localCurrency, arriving) = stored ?: return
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
        LaunchedEffect(signedIn) {
            if (signedIn) {
                hadProfile = true
                // DEC-158: signing in in the foreground is an opening of the day.
                guarded("streak sign-in", Unit) { streakReporter.signedIn() }
            }
            else if (hadProfile) {
                hadProfile = false
                homeModel.left()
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
                SystemNotifications(this@MainActivity).withdraw(id)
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
        // FR-NOT-008: what the phone lets the app notify, for every screen with an option about notifications.
        val notifyState by notifyAccess.state.collectAsState()
        val asked = notifyAsk.asking && !notifyState.allowed
        var homeLoaded by remember(profile?.userId) { mutableStateOf(false) }
        val download = if (signedIn) firstDownload(arriving, remember { UploadWorker.observeIdle(this) }, prepare = { homeModel.ready() }) else null
        // NFR-PERF-001: asked for here, the home reads its data while the frame around it is drawn, and not after it. There is none during the first download.
        val home = if (signedIn && download == null) homeModel else null
        var homeStill by remember(profile?.userId) { mutableStateOf(false) }
        // Everything but the home is whole as soon as it is drawn; the home, when it has its data, and still when its figures are in their places.
        val atHome = signedIn && download == null && !locked.value && backStack.lastOrNull() == Route.Home
        val still = if (atHome) homeStill else inSight.value
        if (homeLoaded || !atHome) SideEffect { ready = true }
        LaunchedEffect(homeLoaded, drawn.value) { if (homeLoaded && drawn.value) reportFullyDrawn() }
        LaunchedEffect(still) { if (still) Opening.app.end() }
        val notify = remember(notifyState) {
            NotifyOptions(notifyState, activate = ::activateNotifications, allowExact = { openPhone(PhoneSettings::exactAlarms) }, allowBackground = { openPhone(PhoneSettings::page) })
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
                        profile == null || home == null -> EntryScreen(
                            entry.model, prefs.language,
                            chooseGoogleAccount = { identity.signInWithGoogle(this@MainActivity) },
                            onError = { feedback.play(SoundEvent.ERROR) },
                            download = download,
                        )
                        // Around the whole shell: what opens over a screen, such as a transaction's detail, shows figures too (BR-SET-002, BR-SET-003).
                        else -> CompositionLocalProvider(LocalDisplay provides display, LocalRates provides storedRates, LocalNotify provides notify, LocalInSight provides inSight.value) { shown.SaveableStateProvider(SHELL) { AppShell(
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
                            screen = { route -> AppScreen(route) { HomeRoute(onLoaded = { homeLoaded = true }, onStill = { homeStill = true }, model = home) } },
                            onError = { feedback.play(SoundEvent.ERROR) },
                            onSound = feedback::play,
                            streak = com.yourfinanceapp.app.ui.components.HomeStreak(streakReporter.standing.collectAsState().value, streakReporter.celebration.collectAsState().value, ready = homeLoaded && still && !asked, onCelebrated = streakReporter::celebrated),
                            onlineState = online.state.collectAsState().value,
                            onRetryOnline = online::retry,
                            onGiveUpOnline = online::giveUp,
                            screenHost = { content -> com.yourfinanceapp.app.ui.transactions.TransactionDetailHost(content) },
                            settled = still,
                        )
                            // DEC-314: at each entry without the permission; closing it leaves the rest of the app to use.
                            if (asked && still) NotifyAskDialog(onActivate = { activateNotifications() }, onClose = notifyAsk::close)
                        } }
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
    private data class Stored(
        val preferences: PreferencesEntity, val profile: com.yourfinanceapp.app.core.db.ProfileEntity?, val unread: Int, val localCurrency: String,
        /** How much of the account's first download is here; null when it is not under way (DEC-322). */
        val arriving: Float?,
    )

    private companion object {
        const val SHELL = "shell"

        /** Longer than any home takes to be ready on a phone of today, and short enough not to look stopped. */
        const val ICON_LIMIT_MS = 1_500L

        /** What the icon takes to fade out, and when it is taken for gone if the phone says nothing of it. */
        const val ICON_LEAVES_MS = 140L
        const val ICON_GONE_MS = 600L
    }
}
