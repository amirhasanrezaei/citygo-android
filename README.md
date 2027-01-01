# CityGo — Phase 1

CityGo is a single Android app for customers, drivers, restaurant operators, and couriers. Phase 1 covers account access, settings, menu discovery and management, the cart, wallet, a pickup preview, and test notifications.

## Requirements checklist

- [x] Server-side phone OTP, expiry, resend, sessions, logout, profiles, and four roles.
- [x] Restaurant ownership checks, operating status, menu editing and version checks.
- [x] Paging 3 for restaurant, food, menu, search history and transaction lists; cancellable search; account-scoped Room history.
- [x] Persistent cart with server-side quantity, price, and availability validation.
- [x] Shared wallet, transactional ledger, durable top-up retries, and the two withdrawal/response-loss scenarios.
- [x] English and Persian (LTR/RTL), light/dark/system themes, DataStore settings, adaptive icon, and pickup preview.
- [x] Account-scoped test notifications and Android 13+ permission handling. Real SMS and FCM require external configuration.
- [ ] Physical phone verification and the short submission video (assignment hand-in).

## Architecture

- **Android:** Kotlin, Compose Material 3, one app module with `domain`, `data`, and `ui` packages. `CityGoViewModel` exposes `UiState` via `StateFlow`, accepts UI events, and sends one-time messages via a `Channel`. Koin injects the repository, validation use case, Room, and OkHttp. OkHttp cancellation follows coroutine cancellation; `flatMapLatest` replaces obsolete searches. Room partitions history by server and phone. DataStore stores preferences, the pending wallet request, and the session (encrypted with an Android Keystore key).
- **Server:** Node.js 24+ with its HTTP and SQLite libraries. Roles and restaurant ownership come from the authenticated session. The database runs in WAL mode with foreign keys; writes that must stay consistent use `BEGIN IMMEDIATE`. Menu writes require the version the client edited and advance it on success. Paging menu requests are pinned to a version; reconnect and Refresh fetch the latest metadata before loading that version’s pages. HTTP responses carry `X-Request-Id`; errors return a stable code and request ID.
- **Wallet:** Integer tomans. One account balance is shared across its services. A unique `(account_id, request_key)` ledger entry stores the original result, including declines. The balance check, balance update, and ledger insert commit together. The app stores the top-up key and amount before sending. If a response is lost, it checks the account's receipt using `GET /wallet/topup` with the same `Idempotency-Key`. A missing receipt permits one replay with the original key and amount. If the outcome still cannot be confirmed, **Retry this top-up** can resume recovery, including after an app restart. An intentional new top-up uses a new key. Run the matching backend version for receipt lookup. Debit testing is exposed only in development; checkout, real payments, and ride fares belong to later phases.
- **Notifications:** The server queues messages for individual sessions. FCM sends a data-only inbox signal; the app fetches the inbox using the active session and checks that the session is still active before showing anything. Logout revokes the session, removes its queued notifications, and clears visible CityGo notifications. Without FCM, WorkManager checks after the in-app test is scheduled and periodically. The debug build also checks shortly after the app goes to the background; Android may defer work under battery restrictions.

## Run the backend on Windows

Requirements: Node.js 24 or later, JDK 17 and Android SDK Platform 35 for the app. No Android Studio or standalone SQLite server is required.

```powershell
cd backend
npm.cmd ci
$env:CITYGO_MODE = 'development'
npm.cmd start
```

The default is `http://127.0.0.1:8080`; `GET /health` should return `{"ok":true}`. Use `HOST`, `PORT`, and `CITYGO_DB` to change the bind address, port, or database location. Development defaults to `backend/citygo-dev.sqlite`. The backend prints a fresh six-digit OTP in the terminal when requested; the code is never returned by the API. Development mode does not send SMS. The OTP expires after three minutes, resends are limited to one per 30 seconds per number, and verification locks after five incorrect attempts until a new code is issued.

| Role | Phone | Seed name |
| --- | --- | --- |
| Customer | `09120000001` | Nika Ahmadi |
| Driver | `09120000002` | Arman Kazemi |
| Restaurant | `09120000003` | Cedar Kitchen |
| Courier | `09120000004` | Sara Moradi |
| Second restaurant | `09120000005` | Saffron House |
| Second customer | `09120000006` | Kian Rahimi |

New development databases have 32 distinct bilingual restaurants and 192 menu items, including unavailable dishes and closed listings. Each restaurant operator manages one restaurant. For account isolation, open a second PowerShell terminal in `backend` with `CITYGO_MODE=development` and run `node admin.js notify 09120000001` or `node admin.js notify 09120000004`. The command prints the number of signed-in sessions queued.

To upgrade an existing database created with the original development seed, run from the project root:

```text
node backend/migrate-catalog.js backend/citygo-dev.sqlite PATH_TO_NEW_PRIVATE_BACKUP.sqlite
```

Use the actual development database path if configured differently. The command makes a consistent SQLite backup before changing any rows and will not overwrite a backup. It upgrades only complete, unedited seed menus with no items in a cart. It preserves their IDs, owners, and availability, and skips edited or ambiguous records. The upgrade is recorded in the database; rerunning it does not change rows again. Starting the backend alone does not upgrade an existing catalog.

## Build and test

See [TESTING.md](TESTING.md) for the milestone test summary and QA documentation policy.

From the repository root, set `JAVA_HOME` to JDK 17 and `ANDROID_HOME` to the existing SDK.

```powershell
$env:JAVA_HOME = '<path to JDK 17>'
$env:ANDROID_HOME = "<path to Android SDK>"
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
npm.cmd --prefix backend test
```

If direct Google Maven access fails, append `-PcitygoGoogleMirror=https://maven.aliyun.com/repository/google` to the Gradle command, or use an approved Google Maven mirror. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

For the Compose-to-server and background notification tests, start a fresh in-memory test fixture from the root in a separate terminal, then set up `adb reverse` on the test emulator. Restart the fixture before repeating the suite so the seeded balances, menus, and fault simulations start clean. The fixture binds to loopback and uses a deterministic code only for tests. Use a clean CityGo installation on the test emulator. Do not run this suite against an installation containing personal CityGo data.

```powershell
node backend/tools/emulator-fixture.js
```

```powershell
adb -s EMULATOR_SERIAL reverse tcp:8081 tcp:8081
.\gradlew.bat :app:connectedDebugAndroidTest
```

If Gradle’s connected runner cannot attach on Windows, install the same APKs and invoke AndroidJUnitRunner directly. Use your test emulator’s serial in place of `EMULATOR_SERIAL`:

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
adb -s EMULATOR_SERIAL install -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s EMULATOR_SERIAL install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s EMULATOR_SERIAL shell am instrument -w -r com.citygo.app.test/androidx.test.runner.AndroidJUnitRunner
```

The backend suite checks real HTTP requests against SQLite, including expired OTP, role and ownership rejection, menu version conflicts, bilingual paging, cart validation, session-scoped notifications, rollback, and duplicate retry. It explicitly drops the response after the 100,000-toman commit and checks that a retry leaves one transaction, then checks that a new key creates a second transaction. It also submits two simultaneous 80,000-toman withdrawals from 100,000 and expects one debit and 20,000 remaining.

## Install and test on a physical Android phone

1. Start the development backend. For USB, leave it on `127.0.0.1`. Enable USB debugging, connect the phone, approve its prompt, and find its serial with `adb devices`. Then run:
   ```powershell
   adb -s PHONE_SERIAL reverse tcp:8080 tcp:8080
   adb -s PHONE_SERIAL install -r 'app\build\outputs\apk\debug\app-debug.apk'
   ```
   The app’s default backend URL works with this setup. Keep the USB connection active while testing.
2. For Wi-Fi or manual APK transfer, instead set `$env:HOST='0.0.0.0'` before starting the development backend. On the PC run `ipconfig` to find the Wi-Fi IPv4 address. On the phone, connect to the same Wi-Fi and visit `http://PC_IPV4:8080/health` in a browser. If unreachable, check the Wi-Fi network isolation and allow inbound TCP 8080 on the Windows **Private** network if needed. Copy the APK to Downloads, open it, and allow installation from the transfer/file-manager app when prompted. In CityGo, tap **Backend URL** on the sign-in screen and save `http://PC_IPV4:8080`.
3. Request a code for each of the four demo roles and use the fresh code in the backend terminal. Verify profile edits, reopen the app without signing in again, check the role-specific home and sign out between accounts.
4. As a restaurant, set a dish price, change its availability, and check the customer view after refresh. In the customer role, search for two different dishes quickly, add an available dish, adjust quantity, and remove it. Confirm that a sold-out dish cannot be added and that an existing cart line is flagged after a menu edit.
5. Open the shared wallet, top up, and confirm the ledger and amount. Use **Settings** to select Persian, English, light, dark and system mode. Reopen the app to verify persistence. Turn off the network while browsing, open the recent search history, then reconnect and retry. Open **Ride preview** and check the two layouts.
6. In **Settings**, allow notifications and schedule a test. Press Home and wait for the alert. Sign out, sign in with a different account, and background the app. From the backend terminal run `node admin.js notify PHONE` for both accounts. Only the active account’s notification should appear on this phone. For a reproducible no-FCM demonstration, send both tests immediately after backgrounding so the debug WorkManager checks can receive them.
7. Record the assignment’s short demonstration video after testing the APK on the phone. Submit the matching APK and video.

## External service configuration

**SMS.ir:** Outside development, set `OTP_SECRET` to a private random value of at least 32 characters, `SMS_IR_KEY`, `SMS_IR_TEMPLATE` (the approved verify template ID), and optionally `SMS_IR_PARAMETER` (default `CODE`). Run behind HTTPS and use a separate production database. Provision privileged accounts before first sign-in using `node admin.js provision PHONE driver`, `restaurant`, or `courier`; any verified number without a preassigned role is a customer. Do not use real SMS with demo numbers.

**FCM:** Register `com.citygo.app` in Firebase. Set `citygoFcmAppId`, `citygoFcmApiKey`, `citygoFcmProjectId`, and `citygoFcmSenderId` in your local user Gradle properties (`%USERPROFILE%\.gradle\gradle.properties`) and rebuild. On the server, set `FCM_PROJECT_ID` and Google Application Default Credentials with permission to send messages in that project (`GOOGLE_APPLICATION_CREDENTIALS` can point to a file outside the repository). App identifiers are packaged in the configured APK; never use the server credentials there. No live SMS or FCM credentials are needed for the development workflows.
