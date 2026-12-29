# Morning Routine

An Android tablet app that walks a child through the school morning without reading: one circle of
coloured time slices, one per step, runs down to leave time, and a friendly voice announces each slice,
reminds, asks ("Is your Znüni box in your bag?") and celebrates with a star when he is out the door on time.

Built for a landscape 8.7" tablet (Galaxy Tab A9, 1340×800), Android 13 or newer.

## What it does

- **Wakes the tablet** at the wake time: screen on, full screen over the lock screen, kept on until leave time.
- **Sunrise scene** with a soft synthesized melody for the first minutes (configurable).
- **Clock screen:** a single circle split into coloured slices with their icons, nothing else. The first, sun
  yellow slice is waking up: a gentle sound at the start, then quiet, and a short nudge just before the
  first step. A minute hand
  shows the time now and the time that has passed fades out. The step to do now is shown big in the middle; tapping it marks it done;
  the door slice ends the routine.
- **Real clock face:** the clock shows real minutes, like a wall clock. Leaving at 7:55 means the morning ends
  at the 55-minute mark and the last 5 minutes before the hour stay white. Mornings longer than an hour show
  their last hour.
- **Clock look** (Settings > Routine): coloured slices as above, or one red area from now to leave time that
  shrinks as time passes, with each step's icon on the rim where that step has to be finished. The big icon in
  the middle is the same in both.
- **Each slice** is announced when it starts, then reminds N times, closer together toward its end
  (1/2, 3/4, 7/8 of the slice) or evenly spread.
- **Questions** during a slice or at a set time before leaving, whatever slice is running ("Fresh underwear?",
  "Znüni box packed?", "School bag ready?" or your own), and
  check-back questions after a step: ✓ (done) or 🕐 (not yet, ask again in 2 minutes, up to 3 times).
- **Running late:** orange screen with "+N" minutes, a door icon and the steps still open.
- **Stars:** one per morning out the door before the disc ends, a streak, and a treat after N stars.
- **Settings behind a PIN** (long-press the faint gear in the corner):
  - wake and leave time per weekday; weekends off by default
  - the routine as slices in order (a coloured bar on top, one row per slice, the editor beside it), ending at leave time: length, colour, reminders and questions per slice
    (get dressed, breakfast, teeth, Znüni, shoes, out the door), weekday extras such as swim gear on
    Wednesday, your own steps
  - skip tomorrow, skip days, turn a day on once, change the leave time once
  - school holidays by municipality (download the Canton of Zürich "Schulferien" files from zh.ch in one tap,
    import the Excel file by hand, or paste ranges),
    Zürich public holidays computed automatically
  - fixed volume during the routine only
  - voice languages English, Deutsch, Züritüütsch and Ελληνικά (one or several, mixed at random);
    menu language English, Deutsch or Ελληνικά
  - a settings page on the home Wi-Fi (http://tablet-ip:8080) for phone or laptop, same PIN; it only answers
    devices on the local network
- **First-run setup** walks through every permission the alarm needs, including Samsung's battery settings,
  and has a test alarm.

## Server (optional)

`server/` and `admin/` are a self-hosted server with an admin page for the browser: several children, their
routines, days off and one star count, for this app and for a smartwatch
([focuspinetime](https://github.com/docdru/focuspinetime)). Installation: [deploy/](deploy/README.md).

Connect the tablet under **Settings → Server** with the address of the admin page and a code from there. A new
child on the server takes over the tablet's routine and stars. After that:

- Routine, days off and stars are only on the admin page, and so are the wake scene, the languages of the voice
  and how often a question is repeated. PIN, volume, menu language, permissions and tests stay on the tablet.
- The tablet's own settings page for the browser is off while it is connected.
- The server gets the tablet's model name, so the admin page can show which device is connected.
- Changes arrive within seconds while the app is open, otherwise at most every half hour.
- The tablet keeps a copy, and the alarm only uses that. If nothing has arrived for two days, the home screen
  shows ⚠️.
- If the tablet hears of an earlier wake time only after that time, the routine starts at once.
- A morning that ends on the watch ends on the tablet too, and gives one star.
- Up to ten more routines, such as the evening, and checklists, such as packing the school bag, are set up on the admin
  page and appear only on the watch. Each one that is done in time earns a star.
- Steps and questions that are tapped on the watch are done on the tablet, and the other way round, within
  seconds. While the watch is connected, only the watch asks "is it done?". When it gets out of reach, charges,
  or nobody answers it, the tablet asks as usual.

## Install

1. Download the newest APK from the [latest release](../../releases/tag/latest) (or from the build's
   artifacts in the Actions tab).
2. Open it on the tablet and allow installing from this source.
3. Follow the setup screen (PIN, notifications, exact alarms, full screen, battery). "Appear on top" is
   optional: the alarm works through the full-screen notification alone. If Android says the setting is
   restricted, open App info, tap ⋮ and choose "Allow restricted settings" first.
4. Tap **Test alarm in 1 minute**, lock the tablet, and check that it wakes up.

### Updates

The app updates itself from the [tagged releases](../../releases) on GitHub (like `v1.2.0`), never from the
rolling `latest` test build. It checks when the settings open (at most every 6 hours) and under
**Settings → Updates → Check now**. When a newer version is there, tap **Download and install**: the app
downloads the APK, checks its SHA-256 and version, and Android asks for one tap to confirm. The first time,
Android asks to allow "Install unknown apps" for Morning Routine. Settings, stars and alarms are kept, and
the alarm is rescheduled after the update. Updating is disabled while a routine is on screen.

"Newer" means a higher version code (the build number at the end of the APK name), because Android only
installs a higher version code over the old app. A tablet running a newer `latest` test build is therefore
not offered an older release.

## Voice

All sentences live in [`app/src/main/assets/voice/lines.json`](app/src/main/assets/voice/lines.json): a
reminder, a check-back question, a "not yet" line and a "well done" line for every step, several variations
each, in four languages. The app picks one at random and avoids repeats. No names are used.

Audio is pre-generated once and bundled as MP3 files under `app/src/main/assets/voice/audio/<lang>/`.
Lines without audio are spoken by the tablet's own text-to-speech.

To generate audio (needs API keys, which are never committed):

```sh
cp tools/voicegen/.env.example tools/voicegen/.env   # fill in the keys
python3 tools/voicegen/generate.py --list-voices mistral
# choose voices in tools/voicegen/voices.json, then compare a few samples by ear:
python3 tools/voicegen/generate.py --samples 3
# and generate the whole library:
python3 tools/voicegen/generate.py
```

Or without a local setup: **Actions → Generate voices → Run workflow** uses the repository secrets
`MISTRAL_API_KEY`, `SUISSE_SPEECH_API_KEY` and `ELEVENLABS_API_KEY`. Mode `list` shows the available voices,
`samples` makes a few lines per voice to compare (for example `de=mistral:<id>,chatterbox:default`), and
`all` generates the library. Results come back as a draft pull request.

- English and German: Mistral Voxtral TTS (preset voices).
- Free alternative for English, German and Greek: [Chatterbox Multilingual](https://huggingface.co/ResembleAI/chatterbox)
  (MIT, runs locally or on the GitHub runner's CPU, built-in default voice only, no reference clips).
- Züritüütsch: Suisse Speech, Zürich dialect.
- Greek: a licensed preset Greek voice (ElevenLabs by default). Never a cloned voice of a real person
  without their consent.

The Swiss German and Greek lines are drafts and should be proofread before generating audio.

## Build

```sh
./gradlew testDebugUnitTest assembleRelease
```

GitHub Actions builds the APK on every push and pull request. Every push to `main` replaces the `latest`
prerelease (for testing). To publish a version for the in-app updater, either run **Actions → Build APK →
Run workflow** on `main` with a version such as `1.2.0`, or push a tag `v1.2.0` (also works by creating the
release on GitHub with a new tag). The workflow builds the signed APK as `MorningRoutine-1.2.0-<build>.apk`
and publishes release `v1.2.0` as the latest release. Release signing uses the repository secrets
`MR_KEYSTORE_B64`, `MR_KEYSTORE_PASSWORD`, `MR_KEY_ALIAS` and `MR_KEY_PASSWORD`; keep the same key so updates
install over the old version.

## Later

- Play Store release.
- Link the stars to the diamond rewards in the family's kids media app.
