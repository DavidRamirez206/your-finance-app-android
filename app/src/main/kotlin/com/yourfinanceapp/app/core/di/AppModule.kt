package com.yourfinanceapp.app.core.di

import com.yourfinanceapp.app.auth.AccountTraces
import com.yourfinanceapp.app.auth.DeviceAccountTraces
import com.yourfinanceapp.app.auth.EndedSession
import com.yourfinanceapp.app.auth.SessionKeeper
import com.yourfinanceapp.app.auth.SessionTokens
import com.yourfinanceapp.app.streaks.domain.StreakReporter
import com.yourfinanceapp.app.streaks.data.HttpStreakApi
import com.yourfinanceapp.app.core.sync.LiveSocket
import com.yourfinanceapp.app.core.net.TunnelHeader
import com.yourfinanceapp.app.home.domain.HomeUseCases
import com.yourfinanceapp.app.counterparties.data.HttpCounterpartyApi
import com.yourfinanceapp.app.accounts.data.HttpJointAccountApi
import com.yourfinanceapp.app.accounts.domain.JointAccountUseCases
import com.yourfinanceapp.app.core.sync.OnlineCommands
import com.yourfinanceapp.app.groups.domain.GroupUseCases
import com.yourfinanceapp.app.shopping.domain.ShoppingUseCases
import com.yourfinanceapp.app.budgets.domain.BudgetUseCases
import com.yourfinanceapp.app.debts.domain.LinkedDebtUseCases
import com.yourfinanceapp.app.planned.domain.SharedPlanUseCases
import com.yourfinanceapp.app.goals.domain.GoalUseCases
import com.yourfinanceapp.app.warranties.domain.WarrantyUseCases
import com.yourfinanceapp.app.statistics.domain.AdviceUseCases
import com.yourfinanceapp.app.statistics.domain.HiddenAdvice
import com.yourfinanceapp.app.statistics.domain.StatisticsSource
import com.yourfinanceapp.app.statistics.domain.StatisticsUseCases
import com.yourfinanceapp.app.sharing.data.HttpSharingApi
import com.yourfinanceapp.app.sharing.domain.SharingUseCases
import com.yourfinanceapp.app.social.data.HttpSocialApi
import com.yourfinanceapp.app.social.domain.SocialUseCases
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.debts.domain.DebtUseCases
import com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases
import android.content.Context
import com.yourfinanceapp.app.BuildConfig
import com.yourfinanceapp.app.accounts.domain.AccountUseCases
import com.yourfinanceapp.app.accounts.domain.CardDebtUseCases
import com.yourfinanceapp.app.auth.FirebaseIdentity
import com.yourfinanceapp.app.auth.GoogleSignInFlow
import com.yourfinanceapp.app.auth.ProfileApi
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.categories.domain.ResourceCategoryNames
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.Migrations
import com.yourfinanceapp.app.core.db.SchemaReset
import com.yourfinanceapp.app.core.net.ApiClient
import com.yourfinanceapp.app.core.net.ApiEndpoint
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.currencies.data.HttpCurrencyApi
import com.yourfinanceapp.app.notifications.data.HttpNotificationApi
import com.yourfinanceapp.app.notifications.domain.MoneyAlerts
import com.yourfinanceapp.app.notifications.domain.NoticeBoard
import com.yourfinanceapp.app.notifications.domain.NoticeWatch
import com.yourfinanceapp.app.notifications.domain.NotificationSync
import com.yourfinanceapp.app.notifications.domain.NotificationUseCases
import com.yourfinanceapp.app.notifications.domain.ReminderFigures
import com.yourfinanceapp.app.notifications.domain.Reminders
import com.yourfinanceapp.app.notifications.domain.UnsyncedNotifier
import com.yourfinanceapp.app.notifications.push.NotifyAccess
import com.yourfinanceapp.app.notifications.push.SystemNotifications
import com.yourfinanceapp.app.notifications.push.SystemReminderAlarm
import com.yourfinanceapp.app.notifications.push.FirebasePushIdentity
import com.yourfinanceapp.app.notifications.push.ResourceUnsyncedTexts
import com.yourfinanceapp.app.notifications.push.PreferencesDeviceMemo
import com.yourfinanceapp.app.currencies.domain.CurrencyRefresher
import com.yourfinanceapp.app.currencies.domain.CurrencyUseCases
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.core.sync.HttpChangeFeedApi
import com.yourfinanceapp.app.core.db.DataRestart
import com.yourfinanceapp.app.core.db.LocalDatabase
import com.yourfinanceapp.app.core.sync.CommandApi
import com.yourfinanceapp.app.core.sync.HttpCommandApi
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.OutboxUploader
import com.yourfinanceapp.app.core.sync.SyncNotifier
import com.yourfinanceapp.app.core.sync.TokenSource
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.transactions.domain.TransactionUseCases
import com.yourfinanceapp.app.transactions.domain.HistoryFilterState
import com.yourfinanceapp.app.transactions.domain.TransactionHistory
import com.yourfinanceapp.app.categories.domain.CategoryLabels
import com.yourfinanceapp.app.settings.domain.AppLanguage
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.app.settings.domain.DeviceLock
import com.yourfinanceapp.app.settings.domain.LockRecovery
import com.yourfinanceapp.app.settings.data.KeystoreSecretStore
import com.yourfinanceapp.app.settings.data.PlatformBiometricSupport
import com.yourfinanceapp.app.settings.domain.AccountDeletion
import com.yourfinanceapp.app.settings.domain.HttpDeletionApi
import com.yourfinanceapp.app.core.net.NetworkState
import com.yourfinanceapp.app.auth.AuthDeviceStore
import com.yourfinanceapp.app.auth.PasswordAuth
import com.yourfinanceapp.app.auth.PasswordRecovery
import com.yourfinanceapp.app.auth.ProfileEditor
import com.yourfinanceapp.app.auth.SharedPreferencesAuthStore
import com.yourfinanceapp.app.auth.SignOut
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.inAppLanguage
import com.yourfinanceapp.app.core.guardedSuspend
import com.yourfinanceapp.app.core.sync.UploadWorker
import com.yourfinanceapp.rules.notification.UsageReminder
import com.yourfinanceapp.rules.notification.WeeklySummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    /** The start-up is over by then, on any phone. */
    private const val AFTER_START_MS = 10_000L

    /** The encrypted local database (ADR-0011). */
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase {
        val local = LocalDatabase(context, configure = { builder, password ->
            // Only a debug build, and only from a schema older than the beta, may start again from an empty
            // database; from the beta on every version migrates (Migrations), in every build (see README).
            if (BuildConfig.DEBUG) {
                SchemaReset.warnIfChangesWillBeLost(context, password)
                // Only the tables of the schema: dropping every table trips on the table named `transaction`.
                builder.fallbackToDestructiveMigrationFrom(false, *Migrations.BEFORE_BETA)
            }
        })
        val opened = local.open()
        val later = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        // ADR-0046: once, when the start-up of an older install is over.
        later.launch { guardedSuspend("database key", Unit) { delay(AFTER_START_MS); local.prepareNextStart() } }
        if (opened.startedAgain) {
            // BR-XCT-021: the user is told, and everything is downloaded again.
            val texts = context.inAppLanguage()
            val restart = DataRestart(
                opened.database, SystemNotifications(context),
                texts.getString(R.string.notification_data_restart_title), texts.getString(R.string.notification_data_restart_body),
                sync = { UploadWorker.schedule(context) },
            )
            later.launch { guardedSuspend("data restart", Unit) { restart.announce() } }
        }
        return opened.database
    }

    @Provides
    @Singleton
    fun httpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        // The local test server behind an ngrok tunnel (README); never in a release build.
        .apply { if (BuildConfig.LOCAL_BACKEND) addInterceptor(TunnelHeader()) }
        .build()

    @Provides
    @Singleton
    fun serverClock(db: AppDatabase): ServerClock = ServerClock(db.sync())

    @Provides
    @Singleton
    fun identity(@ApplicationContext context: Context): FirebaseIdentity = FirebaseIdentity(context)

    @Provides
    @Singleton
    fun endedSession(@ApplicationContext context: Context): EndedSession =
        EndedSession(context.getSharedPreferences(EndedSession.FILE, Context.MODE_PRIVATE))

    @Provides
    @Singleton
    fun tokenSource(identity: FirebaseIdentity, ended: EndedSession): TokenSource = SessionTokens(identity, ended)

    /** The entry asks who just signed in, also while the session of another user waits (BR-AUT-017). */
    @Provides
    @Singleton
    fun profileApi(client: OkHttpClient, endpoint: ApiEndpoint, identity: FirebaseIdentity, clock: ServerClock, language: AppLanguage): ProfileApi =
        ProfileApi(ApiClient(client, endpoint, identity, clock)) { language.current }

    /** Only a debug or preview build can point the app at another backend at run time. */
    @Provides
    @Singleton
    fun endpoint(@ApplicationContext context: Context): ApiEndpoint = ApiEndpoint(
        BuildConfig.API_URL,
        if (BuildConfig.LOCAL_BACKEND) context.getSharedPreferences(ApiEndpoint.PREFERENCES, Context.MODE_PRIVATE) else null,
        httpsOnly = !BuildConfig.LOCAL_BACKEND,
    )

    @Provides
    @Singleton
    fun apiClient(client: OkHttpClient, endpoint: ApiEndpoint, tokens: TokenSource, clock: ServerClock): ApiClient =
        ApiClient(client, endpoint, tokens, clock)

    @Provides
    @Singleton
    fun authStore(@ApplicationContext context: Context): AuthDeviceStore =
        SharedPreferencesAuthStore(context.getSharedPreferences(SharedPreferencesAuthStore.FILE, Context.MODE_PRIVATE))

    @Provides
    @Singleton
    fun signIn(profiles: ProfileApi, store: AuthDeviceStore): GoogleSignInFlow = GoogleSignInFlow(profiles, store)

    @Provides
    @Singleton
    fun passwordAuth(@ApplicationContext context: Context, identity: FirebaseIdentity, profiles: ProfileApi, store: AuthDeviceStore): PasswordAuth =
        PasswordAuth(identity, profiles, store, java.time.Clock.systemUTC()) { NetworkState.online(context) }

    @Provides
    @Singleton
    fun passwordRecovery(@ApplicationContext context: Context, client: OkHttpClient, endpoint: ApiEndpoint): PasswordRecovery =
        PasswordRecovery(client, endpoint) { NetworkState.online(context) }

    @Provides
    @Singleton
    fun profileEditor(@ApplicationContext context: Context, db: AppDatabase, outbox: Outbox, clock: ServerClock, api: ApiClient, identity: FirebaseIdentity): ProfileEditor =
        ProfileEditor(db, outbox, clock, api, identity, { NetworkState.online(context) }, android.os.Build.VERSION.SDK_INT)

    @Provides
    @Singleton
    fun accountTraces(
        @ApplicationContext context: Context,
        api: ApiClient,
        lock: DeviceLock,
        store: AuthDeviceStore,
        filters: HistoryFilterState,
        socket: LiveSocket,
        streaks: StreakReporter,
    ): AccountTraces =
        // DEC-159: nothing of the account stays on the device for the next one.
        DeviceAccountTraces(
            api, PreferencesDeviceMemo(context), FirebasePushIdentity(context), lock, store, SystemNotifications(context),
            listOf(filters::reset, socket::stop, { streaks.forget() }, com.yourfinanceapp.app.ui.components.ProfilePhotos::forget), context,
        )

    @Provides
    @Singleton
    fun signOut(db: AppDatabase, identity: FirebaseIdentity, traces: AccountTraces): SignOut = SignOut(db, traces) { identity.signOut() }

    @Provides
    @Singleton
    fun sessionKeeper(db: AppDatabase, identity: FirebaseIdentity, ended: EndedSession, traces: AccountTraces, signOut: SignOut): SessionKeeper =
        SessionKeeper(db, ended, { identity.current() != null }, traces::silence) { signOut.clearDevice() }

    @Provides
    @Singleton
    fun downloader(db: AppDatabase, api: ApiClient): ChangeDownloader = ChangeDownloader(db, HttpChangeFeedApi(api))

    @Provides
    @Singleton
    fun currencyRefresher(db: AppDatabase, api: ApiClient): CurrencyRefresher = CurrencyRefresher(db, HttpCurrencyApi(api))

    @Provides
    @Singleton
    fun deviceRates(db: AppDatabase): DeviceRates = DeviceRates(db)

    @Provides
    @Singleton
    fun notifications(db: AppDatabase, outbox: Outbox, clock: ServerClock): NotificationUseCases = NotificationUseCases(db, outbox, clock)

    @Provides
    @Singleton
    fun notificationSync(@ApplicationContext context: Context, db: AppDatabase, api: ApiClient): NotificationSync =
        NotificationSync(db, HttpNotificationApi(api), FirebasePushIdentity(context), PreferencesDeviceMemo(context))

    @Provides
    @Singleton
    fun currencies(@ApplicationContext context: Context, db: AppDatabase, api: CommandApi, refresher: CurrencyRefresher, clock: ServerClock): CurrencyUseCases =
        CurrencyUseCases(db, api, refresher, clock) { UploadWorker.schedule(context) }

    @Provides
    @Singleton
    fun syncNotifier(@ApplicationContext context: Context, board: NoticeBoard): SyncNotifier = UnsyncedNotifier(board, ResourceUnsyncedTexts(context))

    /** BR-NOT-010: every notification of this phone, once. */
    @Provides
    @Singleton
    fun noticeBoard(@ApplicationContext context: Context, db: AppDatabase): NoticeBoard = NoticeBoard(db, SystemNotifications(context))

    /** FR-NOT-008: what the phone lets the app notify. */
    @Provides
    @Singleton
    fun notifyAccess(@ApplicationContext context: Context): NotifyAccess = NotifyAccess(context)

    /** ADR-0044: the notifications that the phone raises by itself, with or without a connection. */
    @Provides
    @Singleton
    fun noticeWatch(
        @ApplicationContext context: Context, db: AppDatabase, board: NoticeBoard, access: NotifyAccess, ended: EndedSession,
        plans: SharedPlanUseCases, budgets: BudgetUseCases, goals: GoalUseCases, statistics: StatisticsSource, names: DefaultCategoryNames,
    ): NoticeWatch {
        val active = { ended.userId.value == null }
        val streak = com.yourfinanceapp.app.streaks.data.SharedStreakMemory(context)
        val figures = ReminderFigures(
            shareOf = { plan -> db.profile().myId().let { me -> plans.shares(plan).firstOrNull { it.userId == me }?.amountMinor } },
            streakAtRisk = { day -> streak.read()?.let { UsageReminder.streakAtRisk(it.count, it.day, day) } },
            week = { monday -> WeeklySummary.of(statistics.transactions(), monday) },
            categoryName = { id -> db.ledger().category(id)?.let(names::nameOf) },
        )
        return NoticeWatch(
            db, board,
            Reminders(db, board, SystemReminderAlarm(context), figures, active),
            MoneyAlerts(db, board, budgets::alerted, goals::progress, active), access.state,
        )
    }

    @Provides
    @Singleton
    fun commandApi(api: ApiClient): CommandApi = HttpCommandApi(api)

    @Provides
    @Singleton
    fun counterparties(db: AppDatabase, outbox: Outbox, clock: ServerClock, api: ApiClient): CounterpartyUseCases =
        CounterpartyUseCases(db, outbox, clock, HttpCounterpartyApi(api))

    @Provides
    @Singleton
    fun social(@ApplicationContext context: Context, db: AppDatabase, api: ApiClient, downloader: ChangeDownloader): SocialUseCases =
        // The answer comes once the server confirms; the download of its outcome goes on behind.
        SocialUseCases(db, HttpSocialApi(api), { NetworkState.online(context) }) { background.launch { guardedSuspend("refresh after social action", Unit) { downloader.download() } } }

    /** ADR-0039: hears that something changed while the app is open; the next sync brings it. */
    @Provides
    @Singleton
    fun liveSocket(@ApplicationContext context: Context, client: OkHttpClient, endpoint: ApiEndpoint, tokens: TokenSource): LiveSocket =
        LiveSocket(client, endpoint, tokens, CoroutineScope(SupervisorJob() + Dispatchers.IO)) { UploadWorker.schedule(context) }

    @Provides
    @Singleton
    fun sharing(@ApplicationContext context: Context, db: AppDatabase, api: ApiClient, downloader: ChangeDownloader): SharingUseCases =
        SharingUseCases(db, HttpSharingApi(api), { NetworkState.online(context) }) { background.launch { guardedSuspend("refresh after social action", Unit) { downloader.download() } } }

    @Provides
    @Singleton
    fun debts(db: AppDatabase, outbox: Outbox, clock: ServerClock): DebtUseCases = DebtUseCases(db, outbox, clock)

    @Provides
    @Singleton
    fun linkedDebts(db: AppDatabase, online: OnlineCommands, debts: DebtUseCases): LinkedDebtUseCases = LinkedDebtUseCases(db, online, debts)

    @Provides
    @Singleton
    fun netDebts(db: AppDatabase, debts: DebtUseCases, linked: LinkedDebtUseCases): com.yourfinanceapp.app.debts.domain.NetDebtUseCases =
        com.yourfinanceapp.app.debts.domain.NetDebtUseCases(db, debts, linked)

    @Provides
    @Singleton
    fun statisticsSource(db: AppDatabase, rates: DeviceRates, clock: ServerClock): StatisticsSource = StatisticsSource(db, rates, clock)

    @Provides
    @Singleton
    fun statistics(source: StatisticsSource): StatisticsUseCases = StatisticsUseCases(source)

    @Provides
    @Singleton
    fun home(db: AppDatabase, outbox: Outbox, clock: ServerClock, source: StatisticsSource, statistics: StatisticsUseCases): HomeUseCases =
        HomeUseCases(db, outbox, clock, source, statistics)

    @Provides
    @Singleton
    fun goals(db: AppDatabase, outbox: Outbox, clock: ServerClock, rates: DeviceRates, online: OnlineCommands): GoalUseCases =
        GoalUseCases(db, outbox, clock, rates, online)

    @Provides
    @Singleton
    fun warranties(db: AppDatabase, clock: ServerClock): WarrantyUseCases = WarrantyUseCases(db, clock)

    @Provides
    @Singleton
    fun budgets(db: AppDatabase, outbox: Outbox, clock: ServerClock, rates: DeviceRates, source: StatisticsSource): BudgetUseCases =
        BudgetUseCases(db, outbox, clock, rates, source)

    @Provides
    @Singleton
    fun advice(@ApplicationContext context: Context, source: StatisticsSource, statistics: StatisticsUseCases, budgets: BudgetUseCases): AdviceUseCases =
        AdviceUseCases(source, statistics, budgets, HiddenAdvice(context))

    @Provides
    @Singleton
    fun onlineCommands(
        @ApplicationContext context: Context, db: AppDatabase, api: CommandApi, uploader: OutboxUploader, clock: ServerClock, downloader: ChangeDownloader,
    ): OnlineCommands = OnlineCommands(db, api, uploader, clock, { NetworkState.online(context) }, refresh = { downloader.download() })

    @Provides
    @Singleton
    fun shopping(@ApplicationContext context: Context, db: AppDatabase, outbox: Outbox, clock: ServerClock, online: OnlineCommands): ShoppingUseCases =
        ShoppingUseCases(db, outbox, clock, online) { NetworkState.online(context) }

    @Provides
    @Singleton
    fun groups(db: AppDatabase, online: OnlineCommands, rates: DeviceRates, clock: ServerClock): GroupUseCases = GroupUseCases(db, online, rates, clock)

    @Provides
    @Singleton
    fun sharedExpenses(db: AppDatabase, outbox: Outbox, clock: ServerClock, groups: GroupUseCases): com.yourfinanceapp.app.groups.domain.SharedExpenseUseCases =
        com.yourfinanceapp.app.groups.domain.SharedExpenseUseCases(db, outbox, clock, groups)

    @Provides
    @Singleton
    fun challenges(db: AppDatabase, online: OnlineCommands, sharing: com.yourfinanceapp.app.sharing.domain.SharingUseCases, clock: ServerClock): com.yourfinanceapp.app.goals.domain.ChallengeUseCases =
        com.yourfinanceapp.app.goals.domain.ChallengeUseCases(db, online, sharing, clock)

    @Provides
    @Singleton
    fun jointAccounts(@ApplicationContext context: Context, db: AppDatabase, online: OnlineCommands, api: ApiClient, downloader: ChangeDownloader): JointAccountUseCases =
        JointAccountUseCases(db, online, HttpJointAccountApi(api), { NetworkState.online(context) }) { downloader.download() }

    @Provides
    @Singleton
    fun outbox(db: AppDatabase): Outbox = Outbox(db.outbox())

    @Provides
    @Singleton
    fun uploader(@ApplicationContext context: Context, db: AppDatabase, api: CommandApi, notifier: SyncNotifier): OutboxUploader =
        OutboxUploader(db, api, notifier) { com.yourfinanceapp.app.core.net.NetworkState.online(context) }

    @Provides
    @Singleton
    fun categoryNames(@ApplicationContext context: Context, language: AppLanguage): DefaultCategoryNames = ResourceCategoryNames(context) { language.current }

    @Provides
    @Singleton
    fun appLanguage(@ApplicationContext context: Context): AppLanguage = AppLanguage {
        com.yourfinanceapp.app.core.LanguageMemo.keep(context, it)
        // FR-XCT-009: what the phone's settings call the notifications of the app changes with it.
        com.yourfinanceapp.app.core.guarded("notification channels", Unit) { com.yourfinanceapp.app.notifications.push.NoticeChannel.create(context) }
    }

    @Provides
    @Singleton
    fun settings(db: AppDatabase, outbox: Outbox, clock: ServerClock, language: AppLanguage, names: DefaultCategoryNames): SettingsUseCases =
        SettingsUseCases(db, outbox, clock, language, names)

    @Provides
    @Singleton
    fun tags(db: AppDatabase, outbox: Outbox, clock: ServerClock): TagUseCases = TagUseCases(db, outbox, clock)

    /** FR-HOM-016. */
    @Provides
    @Singleton
    fun firstSteps(@ApplicationContext context: Context, db: AppDatabase): com.yourfinanceapp.app.home.domain.FirstSteps = com.yourfinanceapp.app.home.domain.FirstSteps(context, db)

    /** ADR-0041: the widgets of the phone's home screen. */
    @Provides
    @Singleton
    fun widgets(@ApplicationContext context: Context, db: AppDatabase, statistics: StatisticsUseCases, budgets: com.yourfinanceapp.app.budgets.domain.BudgetUseCases, goals: com.yourfinanceapp.app.goals.domain.GoalUseCases, planned: com.yourfinanceapp.app.planned.domain.PlannedPaymentUseCases, lock: DeviceLock, ended: EndedSession): com.yourfinanceapp.app.widget.MoneyWidgets =
        com.yourfinanceapp.app.widget.MoneyWidgets(context, db, statistics, budgets, goals, planned, lock) { ended.userId.value != null }

    /** One per process: the app starts locked when the lock is on (BR-SET-005). */
    @Provides
    @Singleton
    fun deviceLock(@ApplicationContext context: Context): DeviceLock = DeviceLock(KeystoreSecretStore(context), PlatformBiometricSupport(context))

    @Provides
    @Singleton
    fun streakReporter(@ApplicationContext context: Context, api: ApiClient, identity: FirebaseIdentity, lock: DeviceLock, clock: ServerClock): StreakReporter =
        // DEC-158: the only caller of the streak's opening; the application wires it to the foreground, the network and unlocking.
        StreakReporter(
            HttpStreakApi(api), { NetworkState.online(context) }, identity::current, { lock.locked }, com.yourfinanceapp.app.streaks.data.SharedStreakMemory(context),
            now = { clock.now().let { it.instant.atZone(java.time.ZoneId.of(it.zone)) } },
            scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO.limitedParallelism(1)),
        ).also { reporter -> lock.onUnlocked = reporter::unlocked }

    @Provides
    @Singleton
    fun accountDeletion(@ApplicationContext context: Context, api: ApiClient, signOut: SignOut): AccountDeletion =
        AccountDeletion(HttpDeletionApi(api), { NetworkState.online(context) }, signOut)

    @Provides
    @Singleton
    fun lockRecovery(@ApplicationContext context: Context, lock: DeviceLock): LockRecovery = LockRecovery(lock) { NetworkState.online(context) }

    @Provides
    @Singleton
    fun categories(db: AppDatabase, outbox: Outbox, clock: ServerClock, names: DefaultCategoryNames): CategoryUseCases =
        CategoryUseCases(db, outbox, clock, names)

    @Provides
    @Singleton
    fun accounts(db: AppDatabase, outbox: Outbox, clock: ServerClock, names: DefaultCategoryNames, online: OnlineCommands): AccountUseCases =
        AccountUseCases(db, outbox, clock, names, online)

    @Provides
    @Singleton
    fun cardDebts(db: AppDatabase, outbox: Outbox, clock: ServerClock, names: DefaultCategoryNames): CardDebtUseCases =
        CardDebtUseCases(db, outbox, clock, names)

    @Provides
    @Singleton
    fun transactions(db: AppDatabase, outbox: Outbox, clock: ServerClock, names: DefaultCategoryNames, online: OnlineCommands): TransactionUseCases =
        TransactionUseCases(db, outbox, clock, names, online)

    /** BR-TRX-016: one per process, so the filters last until the app starts again. */
    @Provides
    @Singleton
    fun historyFilters(): HistoryFilterState = HistoryFilterState()

    @Provides
    @Singleton
    fun history(db: AppDatabase): TransactionHistory = TransactionHistory(db)

    @Provides
    @Singleton
    fun categoryLabels(db: AppDatabase, names: DefaultCategoryNames): CategoryLabels = CategoryLabels(db, names)

    @Provides
    @Singleton
    fun plannedPayments(db: AppDatabase, outbox: Outbox, clock: ServerClock, transactions: TransactionUseCases, online: OnlineCommands): PlannedPaymentUseCases =
        PlannedPaymentUseCases(db, outbox, clock, transactions, online)

    @Provides
    @Singleton
    fun cards(db: AppDatabase, outbox: Outbox, clock: ServerClock, planned: PlannedPaymentUseCases): com.yourfinanceapp.app.cards.domain.CardUseCases =
        com.yourfinanceapp.app.cards.domain.CardUseCases(db, outbox, clock, planned)

    @Provides
    @Singleton
    fun pockets(db: AppDatabase, outbox: Outbox, clock: ServerClock): com.yourfinanceapp.app.pockets.domain.PocketUseCases =
        com.yourfinanceapp.app.pockets.domain.PocketUseCases(db, outbox, clock)

    @Provides
    @Singleton
    fun sharedPlans(db: AppDatabase, online: OnlineCommands, planned: PlannedPaymentUseCases): SharedPlanUseCases =
        SharedPlanUseCases(db, online, planned)

    /** Work that outlives the screen that started it, such as the download after a social action. */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

}
