# AGENTS.md

An offline-first Android launcher with **no network access**. Read `docs/ARCHITECTURE.md` before changing structure, `PRODUCT.md`, `DESIGN.md`, and `docs/SETTINGS-PATTERNS.md` before UX/UI edits, and `docs/BUILDING.md` for release, F-Droid, or Play builds.

## Build and test

```sh
tools/check.sh
```

- `tools/check.sh` is the one command before a commit: formatting, unit tests, debug and `androidTest` builds, and with `ANDROID_SERIAL` set to an emulator it also runs the on-device checks there. By hand: `export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home`, then `./gradlew testDebugUnitTest assembleDebug`.
- **No per-commit CI or scheduled auto-releases.** `tools/check.sh` is the local gate; releases run manually via `.github/workflows/auto-release.yml` (`workflow_dispatch`). Don't add PR/push CI or scheduled auto-release workflows.
- APK: `app/build/outputs/apk/debug/app-debug.apk`. Install with `adb -s "$ANDROID_SERIAL" install -r <apk>`.
- The first build downloads Gradle, AGP and Kotlin (versions in `gradle/wrapper/gradle-wrapper.properties` and the build files). In restricted sandboxes where Java network access times out, run Gradle outside the sandbox when dependencies must be fetched.
- Emulators: `tools/emulators.sh setup` once, then `tools/emulators.sh check` after `assembleDebug`. `tools/emulators.sh flows` runs the Maestro scenarios in `flows/`.
- **Don't run the Maestro flows unless the user asks for them.** They take a long time, so they aren't routine checks after a change, and neither `tools/check.sh` nor a commit needs them. Use `tools/check.sh` with `ANDROID_SERIAL` set to a disposable emulator, or drive the screen you changed by hand. When Maestro flows are requested, run only the relevant flows (`maestro test flows/<name>.yaml`), and pass `--exclude-tags edits` on any real phone.
- **Real phone vs. disposable emulator safety:** Always check `adb devices -l` first and export `ANDROID_SERIAL` so you don't hit the wrong device or collide with another session's emulator. Never wipe data, install a debug APK over a live release install, or run destructive `DeviceCheck` (`pages`/`issues`/`openissues`/`persona`/`review`) or `edits`-tagged Maestro flows on a real personal phone — run those on a disposable emulator. Check inset and bottom-sheet UI changes on Android 17 (`vulcan-37-phone`) as well as Android 15 (`vulcan-35-phone`).
- Before a release, on a physical test phone with the signed release build as home: `ANDROID_SERIAL=<serial> tools/perf/release-check.sh <version>`, then `tools/perf/summ.py .local/perf/*.txt` to compare against earlier versions. `tools/perf/screens.py <version>` checks individual screens and Settings pages; trace slow frames with Perfetto (`.local/tools/trace_processor`).
- Stress, also before a release: `ANDROID_SERIAL=<serial> tools/stress/endurance.py <version> [rounds] [folder label]` loops the drawer, Now page, overview, a folder, and app launches (~100 s/round) and fails on crashes, process kills, or growing memory. `tools/stress/hostile-backups.py <backup.json>` generates broken backups to test restore handling; only test accepted `repair-*` restores on an emulator.
- To check permissions after a build: `$(ls -d /opt/homebrew/share/android-commandlinetools/build-tools/* | sort -V | tail -1)/aapt2 dump permissions <apk>`.

## Hard rules

- **Never add the `INTERNET` permission or any networking, analytics, ads, WebView, or crash-reporting library.** That's the project's reason to exist.
- Every permission must be listed and justified in the Permissions table in `docs/PERMISSIONS.md`. Prefer a permission the user explicitly turns on (accessibility, notification listener) over one granted silently.
- **Keep the codebase clean-room.** Never copy code, resources, or assets from third-party launchers, and never commit third-party APKs or decompiled sources.
- No runtime dependencies (no AndroidX, no Compose) unless a feature truly cannot be done with the platform API. Discuss it before adding one. Test-only dependencies are fine.
- **Every new setting goes in the right place, in two spots.** Add it to `LOOKS` with the right group, and add its key to `SECTIONS` (both in `Looks.kt`), next to the settings it relates to (not at the end). A setting missing from `SECTIONS` fails `LooksTest.sectionsCoverEverySetting`.
- **Keep Settings structure coherent.** Settings has two parts: **Settings** (Home screen with Dock inside it, App drawer, Folders, Search, Gestures & inputs, Now page, Badges) and **Style** (Look & feel, Night mode). Place each option in the existing category and section where it naturally belongs; add a new category or section only when no existing home fits, and say so in the commit message.
- **Settings must not grow without end.** "Calm by default" means fewer, better settings. Before adding one, ask whether a better default or an existing setting with one more value would do. A new setting should replace or merge an old one. `LooksTest.settingsStayWithinBudget` caps the total (`SETTINGS_BUDGET`) and each section at 8 rows. Raise the cap only when the user explicitly says yes, and say so in the commit message.
- **Performance & memory balance (`docs/ARCHITECTURE.md`):** Treat RAM and APK size as generous ceilings, never targets to squeeze at the expense of daily UX. Slightly higher RAM or size is explicitly acceptable whenever avoiding it would cause visible latency, blank drawer icons, lost native feel, or bugs. Reserve view teardown and deep cache eviction for `onTrimMemory(TRIM_MEMORY_BACKGROUND)` (never force `Runtime.getRuntime().gc()` on `onStop()`).

## Conventions

- Plain Views, built in Kotlin code (no XML layouts). Match the existing style: small files, `apply {}` builders, sizes in dp via `dp`.
- **Settings UI:** Follow `docs/SETTINGS-PATTERNS.md` and reuse `settings/SettingPatterns.kt` (`thumbRow`, `+`-joined `SECTIONS` tokens → ScrollView-wrapped `compositeSheet`, `sheetTabs` + `sheetTabDeck`, `visualCardGrid` / `visualRadioList` / `wrappingChipsRow`, `colorLinkRow` → shared `ColorEditor`). For non-trivial UI or Settings redesigns, build a quick light-theme HTML mock for user sign-off before coding.
- **Reproduce first, fix root causes:** Reproduce reported bugs on an emulator (or cite the exact failing code path if ADB cannot trigger it) before editing code, and prefer structural root-cause fixes over incremental band-aids. Use `For #N` (never `Fixes #N` / `Closes #N`) in commit messages so GitHub issues stay open until a release ships.
- Formatting is ktfmt's (kotlinlang style, 120 columns, one statement per line). Run `tools/format.sh` before a commit; `tools/format.sh --check` fails if a file needs it.
- `MainActivity`'s fields are assigned only inside it (private setters). A feature's own state goes in a small class next to the feature (`Depth`, `Glance`, `NowAhead`, `Badges`), not in a new `MainActivity` field. The classes the manifest names stay in the root package (`docs/ARCHITECTURE.md`, Where things live).
- `pageLayout` in `MainActivity` is the single source of truth, changed only through `editLayout { … }` (`docs/ARCHITECTURE.md`, Data flow).
- Anything shown over home is an `Overlay`, opened with `showOverlay` and closed with `closeOverlay` or its own `close()`; don't keep your own "is open" field. A panel that shows model data gives a `refresh`.
- Anything that changes home from outside a touch (HOME, BACK, a rebuild, a broadcast) calls `cutTouch()` first, so a finger still down can't carry on a gesture into the new state (`docs/ARCHITECTURE.md`, Who owns a touch).
- Deferred work against home's views goes through `later`, `afterLayout` or a `lifetime.token()` check, never a bare `post`/`postDelayed`, so a rebuild drops it. Keep an `onDetachedFromWindow` cancel only for a view that is re-parented without a rebuild (a widget frame).
- A new setting declares its `reload` level only when it's lower than `REBUILD` and home provably reads it at use time; pin it in `LooksTest.onlyUseTimeSettingsSkipTheRebuild`.
- User-facing text goes in `res/values/strings.xml` (English) and is read with `getString(R.string.…)`; counts use `<plurals>`. Settings keep English keys and values in `LOOKS` (stored, backed up) and take their titles and names from resources. Debug builds have the `en-XA` pseudo-locale (`adb shell cmd locale set-app-locales dev.vulcanlauncher --locales en-XA`): text that isn't accented is hardcoded.
- **Auto-translate new strings ourselves:** Whenever adding or changing user-facing strings or plurals in `res/values/strings.xml`, auto-translate them into every existing `res/values-*/strings.xml` locale in the same change (matching placeholders, XML escaping, and each locale's CLDR plural categories so `StringsTest` and `lintRelease` pass). Don't leave new keys untranslated waiting for PRs — let contributor PRs focus on refining wording and adding new languages.
- Mark deliberate shortcuts with a `// ponytail:` comment that names the limit and the upgrade path.
- Pure logic (geometry, parsing, settings mapping) goes in top-level functions with a JUnit test in `app/src/test`. View code isn't unit-tested.
- When finishing a user-visible feature, update `README.md` (features), `docs/GUIDE.md` (how to, won't do), or `docs/PERMISSIONS.md` (permissions) if it changes them.
- **Branching & release isolation:** Never mix unreleased features and bug fixes on the same branch or land app changes straight to `main` ahead of a release. Simple non-app changes (README, docs, `AGENTS.md`, website pages) don't need a release branch and can go straight to `main`.
  - **Patch releases (`kind=minor`):** Collect all patchable app changes (bug fixes, translations, small safe fixes) for the next patch release in a **single branch and PR** off `main` named with the upcoming version number (e.g. `release/X.Y.Z`), merged to `main` when ready to ship that patch release.
  - **Major-release features (`kind=major`):** Keep each feature on its own `feat/<name>` branch off `main` until cutting the target major release (e.g. `X.Y`, optionally assembling multiple features in `release/X.Y` first). Never bury unrelated bug fixes in a `feat/*` branch — put fixes in the upcoming patch branch/PR instead.
  - **After a release ships:** Pull `origin/main` (including CI's release commit) and merge `main` into active local branches so ongoing work stays current and avoids drift.
- **Git & worktree hygiene:** Check `git worktree list` before committing or pushing so you never confuse a feature checkout with `main`. Stage files explicitly (never `git add -A`, as untracked scratch folders may exist), and clean up merged feature branches and temporary worktrees.
- `minSdk 26`, `targetSdk 36`, Java/Kotlin target 17.
