# CityGo project status — Phase 1

## Implemented and tested

| Area | Implementation and verification |
| --- | --- |
| Accounts and roles | Development OTP, server-side expiry and resend, persistent sessions, logout, and profile editing. All four roles have demo accounts and role-specific screens. Backend and emulator tests cover sign-in, access checks, and account switching. |
| Restaurant menus, discovery, and cart | Restaurant details, operating status, and menu edits are owner-checked and versioned. Customers can search restaurants and dishes with Paging 3, revisit account-scoped Room search history offline, and change a cart validated by the server. Backend and emulator tests cover these flows. The development seed has 32 distinct restaurants and 192 dishes; backend tests cover paging and the legacy seed upgrade. |
| Shared wallet | All four roles can view their balance and paged ledger. Backend tests cover a lost top-up response followed by a same-key retry and an intentional new top-up, plus two concurrent withdrawals with only one success. Emulator coverage includes top-up recovery. |
| Settings and pickup preview | English/Persian with LTR/RTL, light/dark/system themes, DataStore persistence, a custom adaptive icon, and a static pickup preview. Emulator tests cover settings persistence and the pickup preview. |
| Development notifications | Android notification permission handling and background inbox checks through WorkManager. Backend and emulator tests cover session/account isolation in the development path. |

Latest checks: 23 backend tests and subtests and 4 Android unit tests passed. The debug APK built and lint reported no errors. See [TESTING.md](TESTING.md) for emulator coverage and milestone results.

## Latest fixes

- Profile and restaurant editors use the selected app language in their dialogs. The profile email field keeps LTR text in Persian mode.
- Wallet top-up checks the existing receipt after an interrupted write and retains the original request for recovery if still unconfirmed. A balance refresh failure is reported separately.
- A pooled read that loses its connection retries once outside the regular idle pool. Leaving Wallet cancels its reads without surfacing them on Home.

## Pending Phase 1 requirements

- **Live SMS OTP:** SMS.ir integration code exists, but real delivery and sign-in through SMS.ir or another supported provider have not been verified.
- **Live Firebase Cloud Messaging:** FCM integration code exists, but remote background delivery and account isolation after switching accounts have not been verified against Firebase.
- **Acceptance and hand-in:** Verify the matching APK on a physical phone with all four roles, including loading, empty, offline, and retry states in both languages and light/dark themes. Record the short submission video.

## Architecture to preserve

- Kotlin/Compose with Data, Domain, and UI layers; Koin injection, `StateFlow` UI state, and channel-based one-time messages. Room stores search history by account and backend; DataStore stores settings, the Keystore-encrypted session, and pending top-ups.
- Node.js and SQLite own role and restaurant authorization, menu versions, cart validation, and wallet balances. Wallet amounts are integer tomans; the balance and ledger change atomically and the ledger deduplicates request keys per account.
- Notifications use a session-scoped server inbox. FCM signals the app to fetch that inbox using the active session; development uses WorkManager checks.

## Next steps

Verify these fixes on a physical phone with the matching app and backend. Then configure and verify real SMS and FCM, including the notification account-switch scenario, before the final acceptance pass and submission.
