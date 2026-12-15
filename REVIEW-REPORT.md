# Codebase Review — MorningRoutine

Scope: full review of the repository (Android/Kotlin app, Gradle build, CI workflows,
voice-generation tooling) for security, privacy, reliability, and maintenance.
Reviewed at commit `0bfa292` on `main`. Findings ranked P0–P3 per `AGENTS.md`.

## Summary

The codebase is small (~1,900 lines of Kotlin plus one Python tool), well organized, and
follows its own `AGENTS.md` rules: no secrets committed, `data/` is Android-free and unit
tested, the alarm path is carefully handled, and the LAN web server enforces the PIN with
rate limiting. No P0 issues found. The main real findings are around the cleartext LAN
web server (P1/P2), the PIN echoed back in the settings API (P2), and a handful of
maintainability items (P2/P3).

## P1 — likely bugs / security-relevant weaknesses

1. **The PIN is returned by `GET /api/settings`.**
   `WebServer.handle` answers `GET /api/settings` with `store.settingsJson()`
   (`web/WebServer.kt:127`), and `Settings` includes the `pin` field (`data/Settings.kt:56`).
   The web UI only needs the PIN once (it keeps it in a JS variable), so echoing it back on
   every call is unnecessary exposure — over cleartext HTTP on a shared LAN it is readable
   by anyone who can sniff traffic. Fix: serialize settings for the API with `pin` blanked.

2. **The LAN web server binds to all interfaces over plain HTTP.**
   `WebServer.start` binds a wildcard `InetSocketAddress(port)` (`web/WebServer.kt:47`), so the
   server answers on every interface (Wi-Fi, hotspot, VPN), not just the home LAN, and the
   4-digit PIN travels in cleartext in the `X-Pin` header on every API call. The rate limiting
   (5 failures → 1, 2, 4 … min lockout, capped at 1 h, `web/WebServer.kt:104-118`) makes
   brute force impractical, but sniffing is not. Mitigations to consider: bind to the Wi-Fi
   interface address only, and/or require a pairing step instead of a static PIN.

## P2 — maintainability / hardening

3. **`allowBackup="true"` with a plaintext PIN in `settings.json`.**
   `AndroidManifest.xml:17` plus `data/Store.kt` (settings persisted as plain JSON in
   `filesDir`) means the 4-digit PIN is included in cloud backups. Low impact (4 digits,
   local threat), but `allowBackup="false"` or excluding `settings.json` via backup rules
   would be cleaner for a PIN-protected settings store.

4. **XXE guard is best-effort.**
   `HolidayImport.readXlsx` disables DOCTYPE via `runCatching { setFeature(...) }`
   (`data/HolidayImport.kt:141-143`); if the feature were rejected, the XLSX parser would
   silently run without the guard. It also reads all zip entries named `xl/worksheets/sheet*`
   and `sharedStrings.xml` without a size cap — a hostile XLSX could be huge. The input is a
   parent-imported canton file, so risk is low, but enforcing the feature (fail if unset) and
   capping decompressed size would harden it.

5. **Release builds silently fall back to the debug key, and lint never blocks.**
   `app/build.gradle.kts:35-40` signs release with the debug key when `MR_KEYSTORE_FILE` is
   unset (documented in README, so intentional, but easy to miss when distributing an APK),
   and `lint { abortOnError = false; checkReleaseBuilds = false }` (`app/build.gradle.kts:55-58`)
   means lint findings never fail CI. Also `isMinifyEnabled = false` — fine at this size, just
   a conscious trade-off.

6. **CI permissions are broader than needed.**
   `.github/workflows/build.yml` sets top-level `permissions: contents: write` for all triggers,
   though only the `main`-only release-publish step needs it. Scope it to that step/job. The
   `ai-review.yml` workflow is well done: `pull_request` (not `_target`), empty top-level
   permissions, fork PRs skipped.

7. **Minor robustness items:**
   - `Store.atomicWrite` (`data/Store.kt:64-67`) ignores `renameTo`'s boolean result — a failed
     rename silently loses the write.
   - `WebServer` spawns an unbounded thread per connection; fine on a home LAN behind the
     PIN lockout, but a connection cap would be cheap insurance.
   - PIN comparison in `WebServer.pinOk` uses `==` (not constant-time); irrelevant at 4 digits
     with rate limiting, noted for completeness.
   - Web `index.html` renders settings with `innerHTML`; most fields go through `esc()`, but
     `o.kind` / `off[d.off]` are interpolated unescaped. Values are constrained by the
     PIN-protected API, so this is self-XSS at worst — still worth escaping uniformly.

## P3 — optional improvements

8. Test coverage exists only for `Planner`; the regex-heavy `HolidayImport` parsing and the
   `WebServer` request parser have no tests despite being the most parsing-heavy code.
9. No dependency-update automation (no Dependabot/Renovate config); AGP 8.11.1 / Kotlin 2.2.0 /
   Gradle 8.14.3 are current today but will drift.
10. If the process is killed mid-routine, the alarm-stream volume set in
    `RoutineEngine.setRoutineVolume` is never restored (no persistent record); unavoidable
    without a persistent flag, just noting the edge.

## What was checked and is good

- **Secrets:** none committed. `tools/voicegen/.env` is git-ignored with a committed
  `.env.example`; workflows use repository secrets only; release signing keys come from
  secrets/env, never the repo. `.gitignore` covers keystores and `.env`.
- **Privacy (public repo rules):** no names/photos/voice recordings of family members;
  voice library uses preset/licensed voices only (no cloning), per README and
  `tools/voicegen/voices.json`. Voice line counts are consistent across
  en/de/gsw/el for every step and kind (verified mechanically against
  `assets/voice/lines.json`).
- **Alarm reliability:** exact alarm via `setAlarmClock` with a fallback, full-screen
  intent notification, rescheduling on boot/update/time/timezone/permission changes and on
  every settings change (`App.kt`, `alarm/Alarms.kt`); day-off precedence
  (skip > on > weekday > public holiday > school holiday) in `Planner` is unit tested in
  `PlannerTest.kt`; routine volume is restored on end/release.
- **Web server:** every `/api/` route requires the `X-Pin` header; wrong PINs get
  exponential lockout; the PIN, setup flag, and the web switch/port itself cannot be changed
  over the network (`WebServer.kt:131-135`); request headers capped at 16 KB, body at 1 MB,
  10 s socket timeout.
- **Manifest:** only `MainActivity` and the boot receiver are exported; `RoutineActivity`
  and `AlarmReceiver` are not. Permissions match the features used.
- **Docs:** README and `AGENTS.md` match the code; no TODO/FIXME markers anywhere.
