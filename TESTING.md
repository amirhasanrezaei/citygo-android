# Testing

Use Node.js 24+, JDK 17, and Android SDK 35. Run these commands from the project root:

| Check | Command |
| --- | --- |
| Backend HTTP and SQLite | `npm --prefix backend test` |
| Android local tests | `./gradlew :app:testDebugUnitTest` |
| Android debug build and lint | `./gradlew :app:assembleDebug :app:lintDebug` |
| Android instrumentation | `./gradlew :app:connectedDebugAndroidTest` |

On Windows, use `npm.cmd` and `.\gradlew.bat`. Before running instrumentation, see the [emulator fixture setup](README.md#build-and-test) and use an isolated Android emulator and database.

## Phase 1 regression milestone

The last recorded milestone passed 23 backend tests and subtests, 4 Android local tests, and 15 Android emulator tests. The debug APK built and lint reported no errors.

Coverage includes OTP and session handling, role and menu permissions, discovery paging, cart and wallet behavior, development notification isolation, localization, and the server address editor. The emulator suite also covers bilingual profile editing, stale connections, top-up recovery before and after a commit, and cancellation when leaving Wallet.

Update this summary at meaningful milestones. Keep detailed QA notes and raw evidence local, as described in [AGENTS.md](AGENTS.md).
