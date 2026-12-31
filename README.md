# your-finance-app-android

Android app of YourFinanceApp: Kotlin, Jetpack Compose, Room, WorkManager and Hilt. Requirements,
specification and technical decisions live in the backend repository (`your-finance-app/docs`).

```
./gradlew test                 # unit tests of the data layer (JVM, no device)
./gradlew :app:assembleDebug   # debug build
./gradlew jacocoUnitTestReport # unit tests + code coverage in app/build/reports/jacoco/index.html (ADR-0031)
```

## Setup

1. Check out the backend repository next to this one (`../your-finance-app`). Until the shared `rules`
   library is published, it is built from there (`includeBuild` in `settings.gradle.kts`, which also
   explains how to switch to the published version).
2. `local.properties` with the Android SDK path: `sdk.dir=/home/<you>/Android/Sdk`. Never committed.
3. Copy `.env.example` to `.env` and fill it in. Never committed; CI sets the same names as
   environment variables.
4. JDK 17 to run Gradle. The backend repository also needs JDK 21 installed, for its own module.
5. `app/google-services.json`, the Firebase configuration of the app (next section). Never committed.

## Firebase configuration

Signing in uses Firebase Authentication. The file `app/google-services.json` identifies the app to the
Firebase project and is not in the repository:

1. Firebase console → the project → Project settings → Your apps → the Android app with package
   `com.yourfinanceapp` → download `google-services.json` and place it in `app/`.
2. For sign in with Google: Authentication → Sign-in method → enable Google. Then, in the same
   Android app of Project settings, add the SHA-1 of the certificate that signs the build
   (`./gradlew :app:signingReport` prints the one of the debug keystore) and download the file again:
   only then does it contain the OAuth client the app needs.

3. For registration with email and password: Authentication → Sign-in method → enable Email/Password.
   In Authentication → Settings → Password policy, require at least 8 characters and a number, so the
   page where a recovered password is set applies the same rule as the app (BR-AUT-004).

Without the file the app still builds and the tests run; signing in answers that it is not
configured. The same happens with a file downloaded before Google was enabled.

### Manual test: sign in with Google on a phone

Checked on 2026-12-07 with a Galaxy A15 (Android 16) and the debug build.

1. Start the backend: `./gradlew :backend:bootRun --args='--spring.profiles.active=local'` in the
   backend repository.
2. Connect the phone with USB debugging and run `adb reverse tcp:8080 tcp:8080`, then
   `./gradlew :app:installDebug`.
3. Open the app, enter `http://127.0.0.1:8080` as the backend address and save it.
4. Choose "Sign in with Google" and pick an account. Expected: the account chooser of Google opens;
   after choosing, the state reads `NeedsProfile` with the first and last name of the account.
5. Enter country and currency (`CO`, `COP`) and create the account. Expected: the state reads
   `SignedIn` with the generated username; "Sync now" ends with 0 pending changes.

If step 4 fails with error `28444`, the SHA-1 of the signing certificate is not registered in Firebase
or `google-services.json` was downloaded before registering it.

### Manual test: notifications on a phone

Checked on 2026-12-31 on an emulator with Android 15, with the debug build and its page of tests
(`adb shell am start -n com.yourfinanceapp/com.yourfinanceapp.app.DebugActivity`). Needs
`google-services.json` (with Cloud Messaging) in the app and, in the backend,
`GOOGLE_APPLICATION_CREDENTIALS` pointing to the Firebase service account key.

1. Sign in as in the previous test. On Android 13 or later the app asks for its notifications each time it is
   entered; closing the question leaves the rest to use, and every option about notifications is disabled and
   says why. Allow them: one notification shows how they arrive.
2. "Sync now". Expected: table `app.device` has a row for the user with a push token and the phone's time
   zone, and `app.app_user.time_zone` is that zone.
3. "Balance alert test". Expected, at once and also in airplane mode: "Minimum balance reached", in the phone
   and in the inbox. With a connection again it is not told twice.
4. "Reminder in two minutes", with a connection. Expected: it comes in its minute, once, and the backend logs
   `push sent type=planned_payments devices=1 delivered=1`.
5. The same in airplane mode, with the app closed (`adb shell am kill com.yourfinanceapp`) and the screen off,
   and again restarting the phone before its time. Expected: in its minute with exact alarms allowed for the app;
   without them, within the 10 minutes after.
6. Touch the notification, "Pay" and "Skip". Expected: the payment, its sheet and its question.
7. "In 2 hours", with the app closed and in airplane mode. Expected: the notification leaves, the phone says when it
   comes again without opening the app, and 2 hours later it is there once more; the inbox still has one entry.

## Running against a local backend

A release build talks only to `YFA_RELEASE_API_URL`, which must be an `https://` address: the build stops
otherwise, and at run time the app refuses any other address.

The debug build talks to the address in `yfa.apiBaseUrl` of `local.properties` (a file of your machine,
ignored by git); without it, to `YFA_API_URL`, and by default to `http://10.0.2.2:8080`: the developer's
machine as the emulator sees it.

On a physical phone, forward the port over USB and use `localhost`:

```
# local.properties
yfa.apiBaseUrl=http://localhost:8080
```

```
adb reverse tcp:8080 tcp:8080     # again after reconnecting the phone
./gradlew :app:installDebug
```

With `scripts/local-server.sh start` of the backend repository everything runs on this computer, database and
photos included. The address can be given for one build, without touching `local.properties`:

```bash
YFA_LOCAL_API_URL=http://localhost:8080 ./gradlew :app:installDebug
```

### Two phones without phones

`EveryFlowTest` goes through each flow of one person (accounts and cards, movements, a credit card, debts and loans,
planned payments, pockets, budgets and lists, two days without connection). After every step it compares all the tables
of the phone before and after the server answered, and those of another phone of the same person: anything that does not
arrive, or arrives different, fails with its table and column.

`TwoPhonesTest` drives the app's real data layer as two people who share an account, a fixed expense, a split
expense, a debt, a list and a goal through a real server. It is skipped unless the server's address is given:

```bash
../your-finance-app/scripts/local-server.sh start --fake
YFA_E2E_URL=http://localhost:8080 ./gradlew :app:testDebugUnitTest --tests '*e2e*'
```

The other classes of `e2e` cover the rest: `ChoicesFlowTest` (home, settings, notices, warranties, currencies),
`UndoneFlowTest` (what is undone or refused), and `SamePersonTwoPhonesTest` (one person who uses two phones at once).

`AnyOrderTest` and `TwoPeopleAnyOrderTest` do things at random, one person and two friends, and compare the phones
with the server and with a new phone. A failure prints its seed and its last steps. Other seeds, one or many:

```bash
YFA_E2E_SEEDS=100-130 YFA_E2E_URL=http://localhost:8080 ./gradlew :app:testDebugUnitTest --tests '*AnyOrderTest'
```

### On a phone through the local test server

When the backend runs as the local test server of the backend repository (README, "Local test server"),
behind the ngrok tunnel, point the debug build at the tunnel over HTTPS; no plain HTTP is needed:

```
# local.properties
yfa.apiBaseUrl=https://<your-domain>.ngrok-free.dev
```

Then install the debug build on the phone:

1. On the phone, enable *Developer options* (tap *Build number* seven times in *About phone*) and turn
   on *USB debugging*.
2. Connect it by USB, accept the computer's key, and check that `adb devices` lists it.
3. `./gradlew :app:installDebug` (again after every change of `local.properties`: the address is fixed
   when the app is built).

The phone then reaches the server from any network, not only over USB. Debug builds add
`ngrok-skip-browser-warning` to requests to ngrok domains.

#### A fixed commit, from its own worktree

To keep testing one version while work goes on in this checkout, build the app from a separate git
worktree at the app commit that matches the server's commit. Its `rules` come from the server's
worktree (`../yfa-test-server`, created by `scripts/test-server.sh` of the backend repository), so app
and server share the same business rules; `YFA_RULES_BUILD` points the build there. The local files
are linked, never copied.

```bash
# once, from this repository
git worktree add --detach ../yfa-test-app <app-commit>
ln -s "$PWD/local.properties" ../yfa-test-app/local.properties
ln -s "$PWD/app/google-services.json" ../yfa-test-app/app/google-services.json

# build and install on the phone connected by USB
cd ../yfa-test-app
YFA_RULES_BUILD=../yfa-test-server ./gradlew :app:installDebug

# later, another commit
git -C ../yfa-test-app checkout --detach <other-app-commit>
```

The test build replaces any debug build already on the phone (same package, same debug key). When the
local database version of the new build differs, the app starts with an empty local database and
downloads everything again from the server. Remove the worktree with `git worktree remove ../yfa-test-app`.

Plain HTTP is allowed only in the debug variant (`src/debug`, with its own network security
configuration) and only to `localhost`, `127.0.0.1` and `10.0.2.2`; any other address must be `https://`,
also in a debug build and in the address a debug build lets you enter at run time. Release builds refuse
plain HTTP and cannot change the address at run time.

## Layout

| Package `com.yourfinanceapp.app.` | Contents |
|---|---|
| `core.db` | Room database (the source of truth of the app), entities, DAOs, the key of the encrypted database |
| `core.sync` | Outbox, upload of commands one at a time, download of the change feed, discarding rejected changes, the sync worker; it runs when the app comes to the foreground, on a change notice from the server, after every local change and every 12 hours as a safety net, never by polling (FR-XCT-012, ADR-0029) |
| `core.net` | Address of the backend and authenticated calls |
| `auth` | Session (Firebase Authentication): registration with email and password and its verification (resends limited on the device), sign in with a password or with Google, password recovery through the backend, profile edits (names, username, email, country, icon), the profile photo (placed in the circle, 512 × 512 WebP) and signing out (FR-AUT-001 to FR-AUT-015) |
| `core.time` | Device clock corrected by the offset to the server clock |
| `core.di` | Dependency graph |
| `accounts.domain` | Create, update and delete accounts |
| `categories.domain` | Names of the default categories from the app's resources (`res/values*/categories.xml`, one text per default key, English and Spanish); creating, editing, showing or hiding and deleting a category; the choice for a record, most frequent first and searched (FR-CAT-007); `CategoryLabels`, the search key of each default name in the app's language, refreshed after each download |
| `transactions.domain` | Record, edit, reclassify and delete transactions; confirm an installment and delete a confirmed one; `LedgerWriter`, the effects on account balances shared by every feature that records transactions; `TransactionHistory`, the history read from the device database with every filter combined, the running balance and planned payments, and `HistoryFilterState`, the filters kept until the app starts again (BR-TRX-016). Each change has a check that writes nothing, run before asking to confirm |
| `core.db` | Room entities and DAOs; `SearchSql`, the search by fragments as `like` over the `*Key` columns (BR-XCT-012); `KeyedWrites`, the writes that keep those keys and the recording order (BR-TRX-025) |
| `counterparties.data` | `PUT /v1/counterparties/{id}/link` with the friend's user id |
| `counterparties.domain` | Payers, payees and debt parties: create, rename, unlink and delete offline; search while typing; linking to a friend online only (FR-CPT-001 to FR-CPT-005, DEC-108) |
| `social.data` | User search, public profiles, friend requests, friends, blocks, reports and terms of use (`/v1/users`, `/v1/friend-requests`, `/v1/friends`, `/v1/blocks`, `/v1/reports`, `/v1/terms`) |
| `social.domain` | Friends, requests and blocks observed from the device database (filled by the change feed); every change online, followed by a download (FR-SOC-001 to FR-SOC-008) |
| `debts.domain` | Debts with persons: lend, borrow, repay, increase, extend the due date and delete the latest movement, offline; active and closed lists with search by person (FR-DBT-001 to FR-DBT-009). Each change has a check that writes nothing, run before asking to confirm |
| `currencies.data` | `GET /v1/currencies`: offered currencies, the user's ones and their stored rates |
| `currencies.domain` | Refresh after each download; conversions and proposed amounts with the rate of the day, also offline (FR-CUR-004, BR-CUR-005); adding and removing currencies, online only (FR-CUR-002, BR-CUR-004) |
| `notifications.data` | `GET /v1/notification-preferences`, `POST /v1/devices` |
| `notifications.domain` | Inbox newest first, unread count, open and mark all as read, types on or off and reminder times, all offline through the outbox (FR-NOT-001 to FR-NOT-003, BR-NOT-005); what the phone raises by itself, also without a connection (ADR-0044): `Reminders` with one alarm for the next one, the ones the user postponed (BR-NOT-013) and the weekly summary (FR-NOT-011) among them, `MoneyAlerts` after each change of the data, and `NoticeBoard`, where these and the pushes of the server meet so that each is told once (BR-NOT-010), the newest one about the same thing in the place of the one before (BR-NOT-014); refresh of the settings and registration of the device with its push token and time zone after each download (ADR-0012) |
| `notifications.push` | What the phone does for them: its four channels, what it lets the app notify (`NotifyAccess`, FR-NOT-008), the alarm of the next reminder and the signals that set it again (a restart, a change of the clock or the time zone, an update, a reminder postponed from its notification), Firebase Cloud Messaging and its token |
| `tags.domain` | Tags: create, rename, recolor and delete, listed by name and searched (FR-TAG-001 to FR-TAG-004) |
| `settings.domain` | Preferences stored in the profile and applied at once (`SettingsUseCases`), the language of the names the app writes (`AppLanguage`), the app lock with a hashed PIN (`DeviceLock`), deleting all data or the profile after signing in again (`AccountDeletion`) |
| `settings.data` | Secrets encrypted with an Android Keystore key; fingerprint support (ADR-0011) |
| `goals.domain` | Goals: create, edit and delete offline, with their linked savings accounts; progress from the linked balances at the latest rate (FR-GOL-001 to FR-GOL-005). The server and the phone notify when a goal gets to half and when it is reached |
| `budgets.domain` | Budgets: create, edit and delete offline, with their scope; progress and projection of the current period from the user's own transactions, exceeded budgets first (FR-BUD-001 to FR-BUD-005). The server sends the alerts |
| `statistics.domain` | `StatisticsSource`, what statistics and budgets read from the device: the user's own transactions (never what others recorded in a joint account, BR-ACC-023), the accounts that count, planned occurrences and debts; `StatisticsUseCases`, each card computed by the shared rules (FR-STA-004 to FR-STA-023) |
| `sharing.domain` (contributions) | `MemberContributions`: what each member put into anything that lives on a joint account (BR-SHR-007), reused by joint accounts and ready for shared goals, shared fixed expenses and linked debts |
| `shopping.domain` | Shopping lists and their items, totals and each member's contribution (FR-SHP-001 to FR-SHP-007). A list only the user is in works offline through the outbox; a shared list is changed only with a connection (BR-XCT-009) |
| `groups.domain` | Groups: the group itself, accounts shared with it, expenses attached to it, group budgets with their progress, splits and the activity (FR-GRP-001 to FR-GRP-007, DEC-138). Read from the device database; every change online only, with a check that sends nothing before asking to confirm |
| `accounts.data`, `accounts.domain` (joint) | Joint accounts (ADR-0027): `JointAccountUseCases.write` runs any change of transactions with all its checks and sends it to `/v1/joint-accounts/{id}/transactions` instead of storing it; the user's own alerts (`PUT /v1/joint-accounts/{id}/alerts`), the membership chat events and each member's contribution |
| `core.sync` (online) | `OnlineCommands`: commands that need the server are sent at once, after the outbox, and never kept for later; `SharedChanges`: the rows of shared things in the change feed. What a group only shows (`access` = `group`) is stored apart from the user's ledger |
| `planned.domain` | Planned payments: create, edit, delete, confirm and skip; their occurrences up to the 12-month horizon and those of installment plans, with the same ids the server derives (ADR-0024) |

Every change is checked with the `rules` library and written, in one local transaction, together with
the command that uploads it. Nothing reads the network to show data.

## Components page and the preview build

The debug build adds a launcher entry, "Components", with every piece of the design system in both themes,
light, dark and automatic mode, the contrast report and every icon. A debuggable build runs Compose several
times slower than a phone does in production, so animations and theme changes stutter there. To judge them,
install the `preview` build: the same code, backend and components page as debug, without the debugger.

It is an app of its own, "YourFinanceApp Test" (`com.yourfinanceapp.test`), so it can be next to the one from Google
Play without touching it or its data:

```bash
YFA_LOCAL_API_URL=http://localhost:8080 ./gradlew :app:packagePreview   # assemblePreview also runs the static analysis
adb install -r app/build/outputs/apk/preview/app-preview.apk
```

With the server of `scripts/local-server.sh start`, its `usb` option forwards the port of the phone. The build writes
the Firebase configuration of the test app from the one of `app/google-services.json` (git ignores both). Email and
password work at once; Google sign-in needs the Android app `com.yourfinanceapp.test` with the SHA-1 of the debug key
in the Firebase project, and its new `google-services.json`. Both apps share the Firebase accounts: deleting a profile
in one deletes the sign-in of the other.

## Release build and R8

The release build is shrunk and obfuscated by R8 (`app/proguard-rules.pro`: SQLCipher, kotlinx.serialization,
Room, Hilt workers, the push service). It is signed with the key of `keystore.properties` (`storeFile`,
`storePassword`, `keyAlias`, `keyPassword`), a file of the developer's machine ignored by git; without it the
build is unsigned.

- **Versions** (ADR-0045) are standard ones (SemVer, `MAJOR.MINOR.PATCH`), in `versionName` of `app/build.gradle.kts`: the
  patch goes up when there are only corrections, the minor when there is something new, the major when something stops
  being compatible. The version code is the number of the workflow's run plus 2: it goes in the names of the files and in
  the text of the release, for Google Play.
- **Automatic release** (`.github/workflows/release.yml`): every push that passes the tests, with a version above the last
  one released, creates a tag and a GitHub release with the signed `.aab` (the file Google Play takes), the signed `.apk`
  and the R8 mapping. Its notes come from the commits (`feat`, `perf`, `fix`). Without a higher version, or with changes of
  documentation only, nothing is released.

  | Branch | Release | Tag |
  |---|---|---|
  | `master` | the final version | `v1.2.0` |
  | `develop` | a pre-release of the version that comes, to try it | `v1.2.0-7`, with its version code |

  The first three (`v1.0.0-4`, `v1.1.0-5` and `v1.1.1-6`) came from `master` before this and keep their tags.
- The key, its passwords and `google-services.json` are secrets of the `release` environment of the repository, which only
  the branches allowed in it can use (`master` and `develop`): `UPLOAD_KEYSTORE_BASE64`, `UPLOAD_STORE_PASSWORD`, `UPLOAD_KEY_ALIAS`, `UPLOAD_KEY_PASSWORD` and
  `GOOGLE_SERVICES_BASE64`; the variable `YFA_RELEASE_API_URL` is the backend. GitHub never shows a secret again, so the
  key still needs a copy somewhere else.
- Every release build copies its mapping file to `app/mappings/<versionName>-<versionCode>/mapping.txt`,
  which is committed: crash reports of that version are read with it (`retrace`).
- R8 removes what it sees nobody use, and what is created or looked for by its name is not seen: a class needs a rule that
  names its constructor (`app/proguard-rules.pro`), and a resource, its line in `app/src/main/res/raw/keep.xml`.
  `KeptResourcesTest` watches over the second, and `.github/scripts/check-package.sh` looks for both in the bundle for Google
  Play and in the package to install: nothing is published without them.
- The `minified` build is the release build signed with the debug key. Its smoke test runs on a phone, and before a version is
  uploaded to Google Play:
  `./gradlew connectedMinifiedAndroidTest -Pyfa.testBuildType=minified`. It always checks that the app
  starts, opens its encrypted database and works in the background; with `yfa.smoke.email` and `yfa.smoke.password` of an account
  for tests in `local.properties`, and the backend of `yfa.apiBaseUrl` running, it also signs in, syncs,
  writes a tag, removes it and signs out. It reaches the app only through `SmokeChecks`, kept by name.
  `app/proguard-minified-rules.pro` keeps the few libraries the test runner takes from the app's process.

## Start-up profile

`app/src/main/baseline-prof.txt` names the code that runs when the app opens and in its main screens. Google Play compiles that
code when it installs or updates the app, so the first openings are as fast as the ones that follow (NFR-PERF-001); without it
the phone interprets everything until it learns what is used. Every build carries it, and R8 follows the names it changes.

It is made with the app itself, after a change in the opening, the home or the statistics: with the preview build installed on
an emulator or a phone with Android 13 or later, signed in to an account with transactions,

```bash
scripts/startup-profile.sh
```

## Local database versions

The Room schema of every version is exported to `app/schemas` and committed.

- Version 22 (`Migrations.BETA`) is the baseline of the beta. From it on, every change of
  `AppDatabase.VERSION` comes with its migration in `core/db/Migrations.kt` and keeps the user's data, in
  every build. `MigrationsTest` fails when a version has no migration or no exported schema, and migrates a
  database of the beta with rows to the current version with `MigrationTestHelper`; add a test with the
  data each new migration moves.
- A debug build may delete a database older than the beta and download it again
  (`fallbackToDestructiveMigrationFrom`, versions 1 to 21 only); it writes to the log, tag `SchemaReset`,
  whether changes that were never uploaded are being lost. A release build never deletes it.
- The schemas are assets of the debug build only, so the migration tests can read them.

## Tests

Tests run on the JVM against a real Room database in memory and never use the network; the server is a
scripted fake or a local mock server. They are named after the acceptance criterion, rule or decision
record they prove.

### Code coverage pending until the real services exist

`./gradlew jacocoUnitTestReport` measures every class except generated code (ADR-0031). The classes below
call Firebase directly and are thin shells: what to do with a push or a token is decided by `PushHandler`,
the notifications by `SystemNotifications`, both tested. They stay counted as not covered and are checked
by hand on a phone (see the manual tests above) until tests with a Firebase project for tests exist.

| Class | File | Why no test runs it |
|---|---|---|
| `FirebaseIdentity` | `auth/FirebaseIdentity.kt` | Firebase Authentication: tokens, sign-in, sign-up, password changes |
| `PushService` | `notifications/push/PushDelivery.kt` | Entry point of Firebase Cloud Messaging; passes each push and token to `PushHandler` |
| `FirebasePushIdentity` | `notifications/push/PushDelivery.kt` | Reads the Firebase Cloud Messaging token and the signed-in Firebase account |

### Code coverage of the earlier stages

On 2026-12-09 the whole app stands at 93.1 % of lines and 87.3 % of branches with unit tests, and at
95.4 % of lines and 88.6 % of branches with the instrumented tests too (`jacocoFullReport`). The branches
left are mostly `FirebaseIdentity` (93 branches, waiting for a Firebase project for tests) and the null
checks the Kotlin compiler adds around `?:` in suspending code, which no test can reach. The product owner
accepted this figure for the code written before the stages of the remaining domains; new code reaches 95 %
as it is written.

On 2026-12-29, with every screen built, the unit tests run 93.1 % of the lines and 77.8 % of the branches of the
whole app: 94.4 % and 76.2 % of the screens, 90.9 % and 82.1 % of the rest. The end-to-end tests against a local
server are not in these figures. The branches are below the 95 % asked for: part of them are the ones the Compose
compiler adds to every composable and the null checks of suspending code, and `FirebaseIdentity` has no tests; the
rest have not been sorted one by one.

### Instrumented tests

`KeystoreSecretStore`, `DatabaseKey` and `LocalDatabase` need the Android Keystore and SQLCipher of a real
device; their tests are in `app/src/androidTest/` and run on a phone or an emulator (a Google APIs image).
They use Keystore aliases, files and databases of their own, never the app's.

1. Connect a phone with USB debugging on, or start an emulator (Android Studio > Device Manager, a Google
   APIs system image). `adb devices` must list it.
2. `./gradlew connectedDebugAndroidTest` runs them; `./gradlew jacocoFullReport` runs unit and
   instrumented tests and writes one coverage report in `app/build/reports/jacoco-full/index.html`.

Running them installs the debug build and its test package and removes both when they finish, so the
debug app on that device loses its local data and sign-in (the server keeps everything).

The HTML report adds a column with the percentage of covered lines next to the line counts
(`gradle/jacoco-lines.js`, injected when the report is written).

| Class | File | Why no unit test runs it |
|---|---|---|
| `FirebaseIdentity` | `auth/FirebaseIdentity.kt` | Firebase Authentication: tokens, sign-in, sign-up, password changes |
| `FirebasePushIdentity`, `PushService` | `notifications/push/PushDelivery.kt` | Firebase Cloud Messaging token and incoming messages |
| `KeystoreSecretStore`, `DatabaseKey` | `settings/data/`, `core/db/` | Android Keystore, absent from the JVM |


## License

YourFinanceApp is free and its code is public. It is developed by Ismael Barrionuevo (2026) and published
under the [PolyForm Noncommercial License 1.0.0](LICENSE.md): anyone can use, study, change and share it
free of charge for noncommercial purposes. Selling it or using it for commercial purposes is not allowed.
Third-party libraries, icons, sounds and fonts keep their own licenses (see `app/src/main/assets/credits.md`
and `app/src/main/assets/licenses/` in the Android repository).

- Android app: https://github.com/DavidRamirez206/your-finance-app-android
- Server, shared rules and docs: https://github.com/DavidRamirez206/your-finance-app
