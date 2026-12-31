package com.yourfinanceapp.app.ui.shell

import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.pointerInput
import com.yourfinanceapp.app.ui.feedback.tapSounds
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.platform.LocalContext
import com.yourfinanceapp.app.ui.common.LocalNavigator
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.LocalNoticeHost
import com.yourfinanceapp.app.ui.common.NoticeHost
import com.yourfinanceapp.app.ui.common.NoticeVisuals
import com.yourfinanceapp.app.ui.common.Navigator
import com.yourfinanceapp.app.ui.common.Notice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.EmptyState
import com.yourfinanceapp.app.ui.components.HomeStreak
import com.yourfinanceapp.app.ui.components.StreakInBar
import com.yourfinanceapp.app.ui.components.StreakOverlay
import com.yourfinanceapp.app.ui.components.StreakPlay
import com.yourfinanceapp.app.ui.components.StreakStage
import com.yourfinanceapp.app.ui.components.SwitchRow
import com.yourfinanceapp.app.ui.theme.LocalThemeChoice
import com.yourfinanceapp.app.ui.theme.Spacing
import kotlinx.coroutines.launch

/** What the shell shows of the signed-in user and the switches of the side menu. */
data class ShellState(
    val name: String,
    val profileIcon: String,
    val unreadNotifications: Int,
    val dark: Boolean,
    val hideAmounts: Boolean,
    /** 6.1: the user's photo shows instead of the icon when there is one (DEC-134). */
    val userId: String = "",
    val photoVersion: Int? = null,
    val api: com.yourfinanceapp.app.core.net.ApiClient? = null,
)

/** The switches of the side menu (SRC L262-L264): each one changes a preference, without restarting anything. */
class ShellActions(
    val onDark: (Boolean) -> Unit,
    val onHideAmounts: (Boolean) -> Unit,
)

/**
 * The frame of every signed-in screen: the side menu (UI-XCT-003), the fixed toolbar with the menu or back
 * button and the notifications bell (UI-XCT-002), and the screens with their transitions (ADR-0033, ADR-0036).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(
    state: ShellState,
    actions: ShellActions,
    backStack: NavBackStack<NavKey>,
    screen: @Composable (Route) -> Unit = { PlannedScreen(it) },
    onError: () -> Unit = {},
    /** ADR-0034: the sound of each message: saved, deleted, notice. Errors keep [onError]. */
    onSound: (com.yourfinanceapp.app.ui.feedback.SoundEvent) -> Unit = {},
    /** UI-STK-001: the personal streak, at the top of the home. */
    streak: HomeStreak = HomeStreak(),
    /** DEC-140: how the last change of a shared thing went, and sending it again or giving it up. */
    onlineState: com.yourfinanceapp.app.core.sync.OnlineState = com.yourfinanceapp.app.core.sync.OnlineState.Idle,
    onRetryOnline: (suspend () -> com.yourfinanceapp.app.social.data.SocialAnswer<Unit>)? = null,
    onGiveUpOnline: () -> Unit = {},
    /** Wraps each screen; the app passes the transaction detail host (FR-TRX-024). */
    screenHost: @Composable (@Composable () -> Unit) -> Unit = { it() },
    /** NFR-PERF-001: the first screen is whole and still, so the closed side menu can be made; asked for before, it is made then. */
    settled: Boolean = true,
) {
    val stage = remember { StreakStage() }
    val reading = androidx.compose.ui.platform.LocalAccessibilityManager.current
    val view = androidx.compose.ui.platform.LocalView.current
    // A text that leaves by itself stays longer for who asked the phone for it.
    val play = StreakPlay(!LocalThemeChoice.current.reduceMotion, { ms -> reading?.calculateRecommendedTimeoutMillis(ms, containsText = true, containsControls = true) ?: ms }) { sound ->
        if (sound == com.yourfinanceapp.app.ui.feedback.SoundEvent.STREAK_UP) view.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
        onSound(sound)
    }
    val opening = rememberCoroutineScope()
    fun openStreak() {
        val standing = streak.standing ?: return
        val rise = streak.rise
        opening.launch { stage.open(standing, rise, play) { rise?.let { streak.onCelebrated(it.day) } } }
    }
    androidx.compose.runtime.CompositionLocalProvider(com.yourfinanceapp.app.ui.feedback.LocalSound provides onSound) {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    // ADR-0034: every touch taken as a click on the screen sounds.
    val guard = remember { BackGuard() }
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().tapSounds().pointerInput(guard) {
        // The first touch on a form fixes what it held before the user typed (BR-XCT-010).
        awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial); guard.touched() }
    }) {
        CompositionLocalProvider(LocalBackGuard provides guard) {
            ShellContent(state, actions, backStack, screen, onError, onSound, screenHost, streak, stage, play, ::openStreak, settled) { notice ->
                val retry = rememberCoroutineScope()
                OnlineBanner(onlineState, onRetry = {
                    retry.launch {
                        onRetryOnline?.invoke()?.let { answer -> notice.show(com.yourfinanceapp.app.ui.social.answerText(R.string.online_saved, answer), answer !is com.yourfinanceapp.app.social.data.SocialAnswer.Done) }
                    }
                }, onGiveUp = onGiveUpOnline)
            }
        }
    }
    StreakOverlay(stage, ::openStreak)
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShellContent(
    state: ShellState,
    actions: ShellActions,
    backStack: NavBackStack<NavKey>,
    screen: @Composable (Route) -> Unit,
    onError: () -> Unit,
    onSound: (com.yourfinanceapp.app.ui.feedback.SoundEvent) -> Unit,
    screenHost: @Composable (@Composable () -> Unit) -> Unit,
    streak: HomeStreak,
    stage: StreakStage,
    play: StreakPlay,
    onOpenStreak: () -> Unit,
    settled: Boolean,
    banner: @Composable (Notice) -> Unit,
) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    var menuMade by remember { mutableStateOf(settled) }
    androidx.compose.runtime.LaunchedEffect(settled) { if (settled) menuMade = true }
    val scope = rememberCoroutineScope()
    val current = backStack.lastOrNull() as? Route ?: Route.Home
    // DEC-317: the day that counted is celebrated when the home is seen; left before its number turns, the next time. With a
    // sheet, a dialog or something of the phone over it, the window has no focus.
    val home = streak.seen(home = current == Route.Home && drawer.isClosed && androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused)
    val latest by androidx.compose.runtime.rememberUpdatedState(streak)
    val plays by androidx.compose.runtime.rememberUpdatedState(play)
    androidx.compose.runtime.LaunchedEffect(home) {
        if (home) androidx.compose.runtime.snapshotFlow { latest.rise }.collect { rise ->
            val standing = latest.standing
            if (rise != null && standing != null) stage.celebrate(rise, standing, plays) { latest.onCelebrated(rise.day) }
        }
    }
    fun replace(stack: List<Route>) {
        backStack.clear()
        backStack.addAll(stack)
    }
    val snackbar = remember { SnackbarHostState() }
    // BR-XCT-010: going back from a form with something typed asks first; saving and leaving does not.
    val guard = LocalBackGuard.current
    var leaving by remember { androidx.compose.runtime.mutableStateOf(false) }
    fun goBack() = replace(Navigation.back(backStack.filterIsInstance<Route>()))
    fun leave() { if (guard.dirty()) leaving = true else goBack() }
    if (leaving) {
        com.yourfinanceapp.app.ui.components.ConfirmDialog(stringResource(R.string.form_discard_title), stringResource(R.string.form_discard_body),
            stringResource(R.string.form_discard_confirm), stringResource(R.string.form_discard_keep),
            onConfirm = { leaving = false; goBack() }, onDismiss = { leaving = false })
    }
    val context = LocalContext.current
    val navigator = remember(backStack) {
        object : Navigator {
            override fun open(route: Route) = replace(Navigation.push(backStack.filterIsInstance<Route>(), route))
            override fun back() = replace(Navigation.back(backStack.filterIsInstance<Route>()))
            override fun finish() = replace(Navigation.finish(backStack.filterIsInstance<Route>()))
        }
    }
    val notice = remember(context) {
        object : Notice {
            private fun sound(text: Int, error: Boolean) =
                if (error) onError() else onSound(com.yourfinanceapp.app.ui.feedback.soundOf(runCatching { context.resources.getResourceEntryName(text) }.getOrDefault("")))

            override fun show(text: Int, error: Boolean, values: List<String>) {
                sound(text, error)
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(NoticeVisuals(context.resources, text, values))
                }
            }

            override fun undoable(text: Int, undo: suspend () -> Pair<Int, Boolean>) {
                sound(text, false)
                scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val answer = snackbar.showSnackbar(NoticeVisuals(context.resources, text, action = R.string.action_undo, duration = SnackbarDuration.Long))
                    if (answer == androidx.compose.material3.SnackbarResult.ActionPerformed) undo().let { (told, error) -> show(told, error) }
                }
            }
        }
    }
    ModalNavigationDrawer(
        drawerState = drawer,
        // Only the menu button opens it: a horizontal swipe on a screen never pulls it out; once open, a swipe closes it.
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            SideMenu(state, actions, current, drawer, menuMade) { route ->
                replace(Navigation.fromMenu(route))
                scope.launch { drawer.close() }
            }
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(titleOf(current)), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        if (current == Route.Home) {
                            IconButton({ menuMade = true; scope.launch { drawer.open() } }, Modifier.testTag("open-menu")) {
                                AppIcon("act_menu", stringResource(R.string.menu_open), size = 26.dp)
                            }
                        } else {
                            IconButton({ leave() }, Modifier.testTag("back")) {
                                AppIcon("act_back", stringResource(R.string.action_back), size = 26.dp)
                            }
                        }
                    },
                    actions = {
                        val days = stage.number ?: streak.number
                        if (current == Route.Home && days != null) StreakInBar(stage, days, onOpenStreak)
                        IconButton({ replace(Navigation.push(backStack.filterIsInstance<Route>(), Route.Notifications)) }, Modifier.testTag("bell")) {
                            Box {
                                AppIcon("nav_notifications", stringResource(R.string.menu_notifications), size = 26.dp)
                                if (state.unreadNotifications > 0) {
                                    Box(Modifier.align(Alignment.TopEnd).size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error).testTag("unread-dot"))
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
            },
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { NoticeHost(snackbar, Modifier.testTag("notice")) },
        ) { padding ->
            val reduce = LocalThemeChoice.current.reduceMotion
            Column(Modifier.padding(padding)) {
            banner(notice)
            NavDisplay(
                backStack = backStack,
                modifier = Modifier.weight(1f),
                onBack = { leave() },
                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator(), rememberHiltViewModelNavEntryDecorator()),
                transitionSpec = { forward(reduce) },
                popTransitionSpec = { backward(reduce) },
                predictivePopTransitionSpec = { backward(reduce) },
                entryProvider = { key ->
                    NavEntry(key) {
                        CompositionLocalProvider(LocalNavigator provides navigator, LocalNotice provides notice, LocalNoticeHost provides snackbar) {
                            screenHost { screen(key as Route) }
                        }
                    }
                },
            )
            }
        }
    }
}

/** ADR-0033: the new screen slides in from the right and the old one drifts left and fades. */
private fun forward(reduce: Boolean): ContentTransform =
    if (reduce) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
    else (slideInHorizontally(tween(320)) { it } + fadeIn(tween(220))) togetherWith (slideOutHorizontally(tween(320)) { -it / 4 } + fadeOut(tween(220)))

/** Going back: the top screen leaves to the right, shrinking a little. */
private fun backward(reduce: Boolean): ContentTransform =
    if (reduce) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
    else (slideInHorizontally(tween(320)) { -it / 4 } + fadeIn(tween(220))) togetherWith
        (slideOutHorizontally(tween(320)) { it } + scaleOut(tween(320), targetScale = 0.94f) + fadeOut(tween(220)))

/** UI-XCT-003: profile on top, then every option with its icon, the two switches, and Settings. */
@Composable
private fun SideMenu(state: ShellState, actions: ShellActions, current: Route, drawer: DrawerState, made: Boolean, onOpen: (Route) -> Unit) {
    var statisticsOpen by rememberSaveable { mutableStateOf(current is Route.Statistics) }
    // Given its state, the open menu is what the phone's back closes, not the app.
    ModalDrawerSheet(drawer, drawerContainerColor = MaterialTheme.colorScheme.surface) {
        // As wide as it will be, so it does not move when it is made.
        if (!made) { Spacer(Modifier.fillMaxWidth()); return@ModalDrawerSheet }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.m, vertical = Spacing.l)) {
            Row(Modifier.padding(Spacing.s), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Box(Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                    com.yourfinanceapp.app.ui.components.ProfilePhoto(state.api, state.userId, state.photoVersion, 64.dp, Modifier.testTag("menu-photo")) {
                        AppIcon(state.profileIcon, null, size = 40.dp)
                    }
                }
                Text(state.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            HorizontalDivider(Modifier.padding(vertical = Spacing.m))
            menu().forEach { entry ->
                if (entry.children.isEmpty()) {
                    MenuRow(entry, selected = entry.route == current) { onOpen(entry.route) }
                } else {
                    MenuRow(entry, selected = current is Route.Statistics, expanded = statisticsOpen) { statisticsOpen = !statisticsOpen }
                    AnimatedVisibility(statisticsOpen, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                        Column(Modifier.padding(start = Spacing.xl)) {
                            entry.children.forEach { child -> MenuRow(child, selected = child.route == current) { onOpen(child.route) } }
                        }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = Spacing.m))
            SwitchRow(stringResource(R.string.menu_dark_mode), state.dark, actions.onDark, Modifier.padding(horizontal = Spacing.s).testTag("switch-dark"), icon = "nav_appearance")
            SwitchRow(stringResource(R.string.menu_hide_amounts), state.hideAmounts, actions.onHideAmounts, Modifier.padding(horizontal = Spacing.s).testTag("switch-hide"), icon = "nav_hide_amounts")
            HorizontalDivider(Modifier.padding(vertical = Spacing.m))
            MenuRow(MENU_SETTINGS, selected = current == Route.Settings) { onOpen(Route.Settings) }
        }
    }
}

@Composable
private fun MenuRow(entry: MenuEntry, selected: Boolean, expanded: Boolean? = null, onClick: () -> Unit) {
    val container = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(MaterialTheme.shapes.large).background(container)
            .clickable(onClick = onClick).padding(horizontal = Spacing.m).testTag("menu-${entry.icon}"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        AppIcon(entry.icon, null, size = 24.dp)
        Text(stringResource(entry.label), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        expanded?.let { AppIcon("act_expand", null, Modifier.rotate(if (it) 180f else 0f), size = 20.dp) }
    }
}

/** Until each screen is built (phase 6), its place shows what will be there. */
@Composable
fun PlannedScreen(route: Route) {
    Column(Modifier.fillMaxSize().padding(Spacing.l), verticalArrangement = Arrangement.Center) {
        EmptyState(iconOf(route), stringResource(titleOf(route)), stringResource(R.string.screen_planned))
        Spacer(Modifier.size(Spacing.xxl))
    }
}
