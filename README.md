# CityGo — Phase 1

A native Kotlin/Compose Android app and a Node.js/SQLite backend. Requires JDK 17,
Android SDK 35, and Node.js 24 or newer.

## Implementation checklist

- [ ] Server-side phone OTP and sessions; four roles and ownership checks.
- [ ] Profiles, restaurant details and versioned menus, paged search and cart.
- [ ] Room search history and DataStore settings; Persian/English and three themes.
- [ ] Shared wallet and ledger; lost-response retry and concurrent-withdrawal tests.
- [ ] Pickup preview, isolated test notifications, seed data and end-to-end checks.
- [ ] Debug APK and physical-device setup instructions.

Start the development API from `backend/` with `npm start`. Check `GET /health`.
