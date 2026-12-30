# AGENTS.md

Guidance for AI agents working on or reviewing this repository. Feature overview: [README.md](README.md).

## Project rules

- **Public repository.** Never commit private family information: names, photos, voice recordings of
  family members, addresses, schedules tied to identity. General Swiss / Zürich / Männedorf references
  are fine. The sentence library never uses the child's name.
- **No secrets.** API keys for voice generation live only in the git-ignored `tools/voicegen/.env`.
  Release signing uses GitHub Actions secrets (`MR_KEYSTORE_B64`, `MR_KEYSTORE_PASSWORD`, `MR_KEY_ALIAS`,
  `MR_KEY_PASSWORD`).
- **Voices:** preset or licensed voices only. Never clone a celebrity or a voice taken from online videos.
- **Kid screens are icon-only.** The child reads slowly: no instructions in text on kid screens.
- `app/src/main/java/app/morningroutine/data/` has no Android dependencies, so it runs in plain JVM tests.

## Layout and commands

| What | Where | Command |
|---|---|---|
| App | `app/` (Kotlin, Compose) | `./gradlew assembleRelease` |
| Unit tests | `app/src/test/` | `./gradlew testDebugUnitTest` |
| Sentence library | `app/src/main/assets/voice/lines.json` | |
| Audio generation | `tools/voicegen/` | `python3 tools/voicegen/generate.py --help` |
| LAN settings page | `app/src/main/assets/web/index.html` | |
| Server (FastAPI, SQLite) | `server/` | `uv sync && uv run ruff check . && uv run ruff format --check . && uv run mypy && uv run pytest` |
| Admin page (React, Vite) | `admin/` | `pnpm install && pnpm lint && pnpm test && pnpm build` |
| Server installation | `Dockerfile`, `deploy/` | |
| AI review (shared action `docdru/ai-review`) | `.github/ai-review.toml` | read from `main`. Repository variable `AI_REVIEW_AUTO=off` stops automatic reviews; the PR label `ai-review` still starts one |

## Review guidelines

Report only real problems, ranked: **P0** breaks a rule, security, privacy or data; **P1** is a likely bug
or a docs mismatch; **P2** is maintainability; **P3** is a minor, optional improvement. Skip style nits.

Always check:

1. **The alarm must never fail silently.** Exact alarm via `setAlarmClock`, full-screen intent, rescheduling
   after boot, app update, time and time zone changes, and after every settings change.
2. **Day decisions** in `Planner`: skip > turn-on-once > weekday off > public holiday > school holiday.
   Steps are relative to leave time. New rules need a `PlannerTest` case. The server has the same rules in
   `server/src/morningserver/routine.py`, with the field names of `Settings.kt`: change both, with a test
   on both sides.
3. **Volume** set for the routine is always restored afterwards.
4. **LAN web server:** every `/api/` call needs the PIN; wrong PINs are rate limited; the PIN can't be
   changed over the network and is never sent back by the API; only private/link-local addresses are answered.
5. **Languages in step:** UI strings in `values`, `values-de`, `values-el`; voice lines with the same count
   per step and kind in `en`, `de`, `gsw`, `el` (audio file names depend on the index).
6. **Privacy and secrets** as in the project rules above.
7. **Landscape only:** both activities use `sensorLandscape`; the manifest opts out of Android 16's
   large-screen orientation override (`PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY`). That opt-out stops
   working at targetSdk 37, so raising targetSdk needs a portrait layout first.
8. **Server:** every `/api/admin/` route needs a session, and changes the CSRF header; every `/api/device/`
   route but `pair` needs a device token and only reaches that device's child. Tokens are stored hashed.
   No names, addresses or tokens in logs. Schema changes come with an Alembic migration.
   The tablet's side is `data/ServerClient.kt`, `data/ServerRoutine.kt` and `ServerSync.kt`; the smartwatch's
   bridge app in docdru/focuspinetime uses the same routes, so they must stay compatible.
9. **Without the server** the alarm rings with the tablet's own copy of the routine. A routine that the app
   can't use never replaces it.
   A wake time that a change moves into the past starts the routine at once
   (`Planner.wakeMissedByChange`), unless one is running or was today.
   `SERVER_FIELDS` names the settings that come from the server; a new one needs its field in `routine.py`.
10. **Stars:** one per child and morning at most, no matter how often or by which device it is reported. Another
   routine or a checklist on the watch earns one per day and start, and never touches the streak.
