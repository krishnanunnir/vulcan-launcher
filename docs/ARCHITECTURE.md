# Architecture

Plain Android Views plus the Kotlin standard library. No AndroidX, no Compose, no third-party libraries at runtime; JUnit and org.json are used only for tests.

```
MainActivity root (FrameLayout, handles window insets itself)
├── content (LinearLayout, vertical)
│   ├── search bar (optional, top)
│   ├── Workspace ─ CellLayout × pages        home pages, paged sideways with a transition effect
│   ├── Indicator                              page dots / line
│   ├── dockBox ─ Workspace ─ CellLayout × dock pages (one row each)
│   └── search bar (optional, bottom)
├── Drawer.root                                overlay, GONE until opened
├── dropBar (Remove | App info | Uninstall)    shown only while dragging
└── overlay (folder, overview, widget resize frame, Now page, menu), added on demand by `showOverlay`
```

## Where things live

The code is under `app/src/main/java/dev/vulcanlauncher`, in one package per area. Kotlin has no package-private visibility, so the packages are for finding things, not for hiding them.

| Package | What is in it |
|---|---|
| (root) | The classes the manifest names: `MainActivity`, `SettingsActivity`, `IconGridActivity`, `PinActivity`, the two services, `PersonaCardProvider`; and `VulcanActivity`, their base. **These must not move**: Android remembers the default home, the accessibility grant and the notification-listener grant by class name. |
| `model` | The stored layout and settings, apps, profiles, actions and search: no views. |
| `importer` | Reading other launchers' backups. |
| `home` | The home screen: pages, drag and drop, menus, folders, overlays, widgets, touch, the Now page, the welcome screen. |
| `drawer` | The app drawer. |
| `settings` | Settings pages and editors. |
| `icons` | Icons, icon packs, the icon view, symbols. |
| `ui` | `Palette.kt` (colours), `Kit.kt` (text, buttons, rows, fields, the toggle, the snackbar), `Dialogs.kt`, `Blur.kt`. |

One Kotlin file per area (home grid, drawer, settings, icons, theme, Now page, Nova import, and so on) named after it. `MainActivity` builds the screen, holds the items and renders them; the rest of the home screen sits in classes it owns, each taking the activity:

- `AppRepo` (`repo`): the installed apps, their icons and labels, profiles and shortcuts. The only one that doesn't know the activity.
- `WidgetFlow` (`widgetFlow`): widget views and stacks, and the pick, bind, configure and place steps of adding one.
- `DragController` (`drag`): drag and drop, the drop bar, and the shrunk-page states with their extra pages.
- `HomeMenus` (`homeMenus`): the long-press menu, the home overview and menu, and the actions a gesture or menu row runs.
- `Drawer` (`drawer`): the app drawer's tabs, pages and app grid. Its open and close motion is in `DrawerMotion`, what search finds besides apps in `DrawerSearch`, and tabs and folders as data in `Groups.kt`. How many cells fit, how tall a row is and how wide a column, in every drawer style, is decided in `DrawerCells.kt` only: the row height is the list area's at rest split into rows, and neither the keyboard nor a search moves it (#151). The paged style shows a typed query's results as a scrolling list.
- `FolderFx` (`folderFx`): the folder window.

Settings are split by job: `SettingsUi.kt` (the screen and its pages), `settings/EditDialogs.kt` (an item's label, icon and swipe), `IconGrid.kt` (an icon pack's grid, its own activity) and `GroupEditor.kt` (app pickers, drawer tabs and folders).

Pure logic (grid geometry, gestures, page effects, parsing, colour) is kept in top-level functions so it can be unit-tested without a device.

Settings are declared once, as `Choice` entries in `LOOKS` (`Looks.kt`): stored keys and values are English identifiers, and titles come from string resources. The model and storage are in `Store.kt`, in three SharedPreferences files: `layout`, `looks` and `data`. The backup file (format 2) is a readable JSON with a `howTo` and a `reference` section; it's a user-facing contract, so older formats stay readable.

## Data flow

1. `pageLayout` in `MainActivity` (a `PageLayout`: the items, the page count and the default page) is the single source of truth, and `editLayout { layout -> layout' }` is the only way to change it: the edit is a pure function, its result is held to the stored layout's rules (`checked`), saved in one write with the three together (layout version 3), then home is rebuilt if the page count changed or redrawn if only the items did. `items` is read-only outside it. Code outside home (PinActivity, a widget restore, an import) uses `Store.editLayout`. Only one activity edits the layout: a second one started outside the home task hands off to the home one and finishes. While home shows a stand-in for a stored layout it can't read, an edit marked `automatic` (the load on start, package sweeps) changes home only; the user's first edit saves over the stored text. The page count and default page were settings in `looks` before version 3; `Store.adoptPages` moves them once a readable layout is stored (`pageAdoption`).
2. `HomeRenderer` owns mounting and deferred work. For local edits, `renderEdit()` compares the ordered items on each home and dock page with the last mounted layout. It remounts changed pages and preserves the other views and their bindings. A pending first draw or a changed `AppRepo.version` forces a full render. Call `render()` for non-layout changes such as package or icon updates. `HomeLayout` builds the page container and drop bar.
3. Apps that are missing for now (mid-update, disabled, on an unmounted SD card) are skipped, never deleted. Items are removed only when Android says the package or profile is gone for good.
4. Items that no longer fit a smaller grid, dock or page count stay stored and come back when it grows.
5. The layout file records its own format version and subgrid factor, so it reads correctly whatever the settings say. If it can't be read, the launcher falls back to the newest readable automatic backup; a single bad item is dropped on its own. A layout from a newer build is kept in `files/layout-v<N>.json`, never read as this build's.
6. Anything read from outside this build (stored preferences, a backup, another launcher's backup, an icon pack) goes through one decoder per source, which returns typed, range-checked values and reports what it dropped or repaired: `decodeLayout` and `wellFormed` (items), `dataValue` (data types), `decodeBackup` (backup files), `importToItems` (`.novabackup` rows), `readAppfilter` (icon packs), `groupsFromJson`. Code after them doesn't check again; `CorruptionTest` feeds them corrupted backups. Files are written with `writeAtomically` (temp file, sync, rename), and a failure is thrown to the caller.
7. **Saved state has one write path.** Every write to the `layout`, `looks`, `data` and `usage` preferences goes through `Store.edit { }` (`editSaved`, `model/Store.kt`), and so does every write to the automatic backups. It holds one lock in every Store and activity, runs the edit on the state as stored now (`current`), never a copy read earlier, commits every file it touched together and bumps `Store.layoutRevision` once when the layout was one of them. A change to one file is applied; a change to several, or one asked `sync`, is committed to disk, and a failed commit puts back what it had written and throws `NotSavedException`. `MainActivity.editLayout` runs inside it and reloads first when `loadedRevision != Store.layoutRevision`, so an edit from PinActivity or a restore is never written over. A change that replaces the setup (a restore, an import, a reset) is one `Store.replace { }`: the automatic backup of what it replaces is written first and takes its slot only after the commit, and nothing destructive (deleting widget IDs, a backup slot, a file) happens before it. The backup folder's copies are read under the lock and written outside it, off the UI thread. No failure on these paths is swallowed: it reaches the caller as a result (`RestoreResult` with what was dropped or repaired, `applyImport`'s false, `copyAutoBackupsToFolder`'s count or null) and the user sees it. A `runCatching` that turns a failure into a value in `Store.kt` or `importer/` says why in a `// fallback:` comment. `WritePathTest` fails on a raw editor outside `Store.kt` or an unmarked fallback.
8. Settings is its own screen (`SettingsActivity`), and so is an icon pack's grid (`IconGridActivity`). Each opens in a task of its own: in home's task, the Home gesture animated them away and back together with home (#100). Changing a setting marks home stale only if its `Choice.reload` is `REBUILD` (the default); home builds itself again once, in `onStart`, before it shows. A `LIVE` setting (a gesture's action) is read when it's used. Both activities extend `VulcanActivity` (settings, palette, dialogs). Every colour comes from one palette built at startup from the theme setting and night mode.

## Home's state and lifetime

- `MainActivity` owns home's views and the layout, and only it assigns them: its fields have private setters, so `a.workspace = …` or `a.pageLayout = …` from another file doesn't compile. A feature that needs state of its own keeps it in a small class beside its code, which home holds one of: `depth` (`Depth`, how far home sits behind a panel), `glance` (`Glance`, the clock's status line), `nowAhead` (`NowAhead`, the Now page built ahead, and its widget editor's unsaved draft) and `badges` (`Badges`). Don't add a feature's fields to `MainActivity`.
- What is open over home is one `Overlay` (`home/Overlays.kt`; the panels themselves are in `Overview.kt`, `Resize.kt`, `Now.kt` and `Folders.kt`): its kind, its view, an optional exit animation, an optional `refresh`, an optional `back` (what Back does instead of closing it) and a `closed` callback. `OverlayHost` (`overlays`) holds two slots, a panel (folder, overview, resize frame, Now page) and a menu, which can sit over a panel. Only `showOverlay` and `closeOverlay` (through the host) change them. Back asks the overlay (`onBack`), the status-bar rule reads its kind, and an overlay whose view leaves the root is closed.
- After every model change `render()` calls `refreshOverlay()`: an open folder refills from its data, or closes once the folder is gone. Nothing refills a panel by hand.
- `rebuild()` starts with one `teardown()`: it closes every overlay (their `closed` callbacks run, so a pending rename is kept), resets drag and depth, hides the drawer and ends home's `Lifetime`.
- Work deferred against home goes through the lifetime, so a rebuild drops it: `later(ms) {}` for a posted runnable or timer (cancel with `cancelLater`), `lifetime.token()` checked in an animator's update and end or in an async result, and `afterLayout(view) {}` for work that needs a view measured (#70, #111, #117). Long-press timers also check the view still has a parent and window focus. Three waits are left unbound on purpose: a widget being placed (it survives a rebuild), the undo bar's timeout (it finishes a removal) and the Now page's background build (it touches no old views).
- **Every hand-off to another app is one tracked flow** (`home/HandOff.kt`). Whenever home or Settings opens another app's screen and waits for its answer (a widget's bind or setup, a shortcut maker, an image or document picker, voice, saving an APK, a backup file), it goes through `handOffs.launch` or `launchWidgetSetup`. That records one `HandOff`: its `REQ_` code, the payload its answer needs, and when it started, recorded only once the launch returned. Home keeps it in `data`, because `MainActivity` is `stateNotNeeded` and a killed home starts with no saved state, while the answer still comes. Each way it ends reaches the activity's `handedBack` once: the answer (`DELIVERED`), Back or a no (`CANCELLED`), a launch that threw (`FAILED`, handled at once), or `EXPIRED`, given up on `onResume` after 30 minutes with no answer, or when a newer hand-off starts. Its handler undoes what the flow holds (a widget ID). Nothing else keeps an "awaiting result" flag: the layout lock reads `handOffs.current`. `HandOffTest.onlyTheFlowStartsHandOffs` fails on a `startActivityForResult`, `startIntentSenderForResult` or `onActivityResult`, or on a new `REQ_` constant, anywhere else.

## One source for each derived value

A value worked out from settings, the screen or the platform has one function that computes it, and every surface reads that function. Two copies of a rule drift apart, and the bug shows only where they meet.

- **System insets**: `systemInsets` (`ui/Insets.kt`) gives the sides clear of bars and cutout, the navigation bar's height whether or not it shows (`bars`, #124; the window's stable bottom before Android 11, #142), the keyboard's part beyond it and the gesture strips. Home, the drawer, sheets, the icon grid and the persona page all read it; `InsetsTest` fails the build if `systemWindowInset`, `stableInset`, `getInsetsIgnoringVisibility` or `rootWindowInsets` appears anywhere else.
- **Drawer cells**: `DrawerCells` (`drawer/DrawerCells.kt`) decides the rows, a row's height and a column's width with the side paddings that centre the columns, from the list area left after the drawer's own chrome (search, tabs, frequent row, page indicator, insets), on every measure. The grid uses its column width instead of GridView's stretch, which kept the width of the first measure (#264).
- **Icon geometry**: legacy and pack icons are scaled by `normalInset` (`icons/Icons.kt`) to the visible extent of the current shape's own mask, the size adaptive icons are clipped to, so the two match (#322). Icons load plain (`getIcon(0)`), and `IconImage` draws the profile badge over the bottom corner from the icon's badge key (`badgeKeyProfile`), so a work icon keeps its size and shape (#320). `IconGeometryTest` fails if `getBadgedIcon`, `getUserBadgedIcon` or `getShortcutBadgedIconDrawable` appears in the app.
- **Dock shown**: `HomeChrome.dockShown` (`dockShown` in `home/HomeChrome.kt`) is the Dock setting flipped by the Toggle dock gesture. Code that means "showing now" (Home's return to the default pages, the close animation's target, the drop bar's reserve) reads it; a raw `looks.dockOn` means the setting (space kept for the dock, settings rows). `DockShownTest` lists every raw read with its label (#302).

## Who owns a touch

Every touch on home has exactly one owner, fixed by the first claim (`Touch.kt`, `HomeRoot`). Home's root sees each event first and feeds it to `HomeTouch`, a pure state machine with ordered claimants: overlay, drag, drawer moving, drawer close, drawer tabs, icon swipe, drawer pull, home gestures. Each claimant is two lambdas, `may` (asked at DOWN) and `claims` (asked on each event until one says yes). Once a claimant has it, the root intercepts and Android cancels every child that had the touch.

- A child claims the touch with `requestDisallowInterceptTouchEvent(true)`: the pager turning a page, a widget stack flipping, a scrolling list, the letter index, the Now page's sideways close, a reorder. After that no root claimant takes it.
- A second finger is never a new owner mid-stream. It may end a pull where it is; when the followed finger lifts, tracking moves to the one left without a jump (`PointerTrack`).
- The system drag (`startDragAndDrop`) cancels the touch: that cancel means the drag owns it, and is no gesture (#129).
- Whatever must happen when a touch ends, even unseen by the view that started it (a widget frame's long-press, the Now page's hold menu), goes through `whenTouchEnds`, which runs once on UP or CANCEL (#60, #105). Timers also check the view still has a parent and window focus.
- While home shows with nothing open the root excludes itself from the back gesture (all of it as the default home, a 200 dp band otherwise); the resize frame excludes its handles. A DOWN in the mandatory gesture strips (API 30+) gets no claimant (#127).
- The arbiter hears only touch events, so whatever changes home from outside a touch cuts the touch first: HOME (`onNewIntent`), BACK (`handleBack`) and a rebuild (`teardown`) call `cutTouch()` before they act. A cut gives the owner and the children a CANCEL, runs the `whenTouchEnds` callbacks, drops the rest of that touch and cancels a system drag. Without it a finger still down after HOME reopened the drawer or dropped a dragged icon on the default page. A new outside event (a broadcast that changes home, a new key) does the same.

**A new gesture is a new claimant or a child claim, never a flag.** Outside `cutTouch()`: no synthesised CANCELs, no "ignore the rest of this touch" fields, no second handler for the same swipe: if two places can start the same gesture, the claimant asks where the DOWN was. Each claimant's touches are replayed in `TouchTest`, named by the issue or commit they broke in.

**A recogniser compares distances in dp, never only a ratio or an angle.** Fingers close together reach any ratio of their gap, or any angle, by drifting a few dp: that is how a two-finger swipe became a pinch (#160). So `twoFingerGesture` asks how far the fingers went the same way against how far they moved relative to each other. A recogniser's tests include strokes as a hand makes them (the gap drifting, one finger behind, a pinch that travels), as `TwoFingerTest` does, not only straight ones.

## Apps and profiles

Apps come from `LauncherApps` for every profile, so work-profile and Private Space apps are included. An app's key is package, class and user serial. A package callback reloads the list when apps change.

## Performance and memory policy

Treat RAM and APK size as **generous ceilings**, not a race to zero. Slightly higher RAM or APK size is acceptable whenever avoiding it would cause visible latency, blank icons, or user-facing bugs. Optimize cold start and structural overhead aggressively, but protect warm returns, instant tab switches, and native visual feel, and measure each release with `tools/perf/user-metrics.py`:

1. **Retained app icons** use an LRU charged by bitmap allocation bytes. The ceiling is 1% of reported physical RAM, bounded to 12–96 MiB (24 MiB maximum on Android low-RAM devices). Each app has one bitmap, at the largest size any surface shows, as Launcher3 keeps them; smaller surfaces scale it when drawing. This budget covers app bitmaps only. Views can retain evicted icons, and custom icons, shadows and parsed packs have separate lifetimes. Only the high RAM tier enables stretch overscroll on API 31+.
2. **Ordinary app switches** retain decoded icons, the parsed pack and drawer views (#198, #218). Background memory pressure releases the cache and hidden views. Legacy foreground critical pressure clears app icons. Android schedules garbage collection. Package, style and pressure invalidation advance a generation under the same lock used to publish completed icons, so stale workers cannot refill the cache.
3. **Loading order** on two expiring workers is visible cells (newest first), nearby rows and pages (FIFO), then a warm pass that loads every app one icon at a time, from disk or drawn afresh. The warm runs after layout on each resume while home is resumed, so a start, a restyle or memory pressure is followed by a full cache and a drawer scroll decodes nothing, as in Launcher3 (#218). It stops just short of the budget; with more apps than fit, the rest load as they scroll in. Workers serialize on the same app during decoding. Home rendering never waits on that lock. Keep drawer binding checks and separate view and prefetch cancellation (#202). `adb shell setprop log.tag.VulcanIcons DEBUG` logs each decode and its thread.
4. **Visual continuity on cold misses:** Uncached drawer icons show a shared icon-shape silhouette (`ShapePlaceholderDrawable`) and fade in over 110 ms via a dedicated `ObjectAnimator` (with `hasOverlappingRendering() = false`, no offscreen GPU layer) once the drawer has settled open; warm cache hits and in-flight drawer opens render immediately with zero animation.
5. **Release gate:** Cold start `≤ 180 ms` (reference hardware), warm return / tab switch `0 ms` blank icons (`< 80 ms` cold drawer), scroll jank `≤ 2%`, and PSS under ceiling (`≤ 65 MB` idle home / `≤ 95 MB` drawer / `≤ 50 MB` after `TRIM_MEMORY_BACKGROUND` on reference hardware with real `EGL/GL mtrack`, or `≤ 45 / 50 / 35 MB` on software-GL 4 GB emulators).

For repeatable checks on a disposable emulator, run `DeviceCheck` with `-e check iconcache` for pressure and the warm pass and `-e check iconbench` for two passes over all launcher entries. The benchmark clears the memory cache, requests icons in batches of 24 and reports misses and retained bytes. Run once to populate disk before comparing builds. Its timings measure requests and callbacks, not frame times.

## Caches

A cache that outlives one draw knows everything it depends on. Without that rule a cache shows what was true when it was filled: a Now page with an app just disabled (#300), a theme overlay's icon after the theme was turned off (#270), a chat badge with no face (#277).

1. **Keyed by, or stamped with, all of its inputs.** The disk icon cache (`AppCache`) stamps each entry with the app's APK and its mtime, its resource overlays (with each overlay file's mtime and length) and per-app Samsung Theme Park PNGs (`/data/overlays/themepark/icons/`), day or night, `ICON_CACHE_VERSION`, the system build, `Icons.signature` (pack, its update time and version code, shape options, size, themed colours, and `systemIconTheme` covering Monet palette roles, AOSP `theme_customization_overlay_packages`, the adaptive-icon mask, launcher overlays, Samsung Galaxy Themes / Theme Park / Color Palette app icons, ColorOS/OxygenOS `ux_icon_config`, and MIUI theme mode), OEM theme file stamps, and the custom icon. An `app:` custom icon also takes the other app's APK, overlays and Theme Park PNG; a `pack:` custom icon takes that pack's install version. A dynamic badge's face is keyed by notification key and post time. Bump `ICON_CACHE_VERSION` when drawing changes. Live OEM theme and overlay changes (`OVERLAY_CHANGED`, `THEME_APPLY`, `ACTION_THEME_CHANGED`, `SKIN_CHANGED`, settings observers, `Configuration` theme/asset sequences, and an off-thread Theme Park directory digest check on resume) drop held RAM icons and re-check disk stamps without needing a restart; tapping Restart launcher in Settings clears the disk and RAM icon caches as a manual fallback (#270).
2. **One change signal for the model.** `AppRepo.version` moves with every package, profile (Private Space locked or unlocked), hidden-app, custom name or icon, icon style, night and date event: `loadApps`, `restyle` and `night` call `changed()`, a store listener does for the `hidden` and `custom` data keys (`MODEL_KEYS`), and home's date receiver does. A cache that shows model data holds the version it was built at and drops itself when it differs: the Now page built ahead (`NowAhead`), the drawer's lists (`baseInputs`). Don't add a clear at each event; read the version. Badge updates don't move it: badge faces are keyed by their own inputs, and the Now page's media card is rebuilt on its own notice.
3. **A reused view starts clean.** A view reused from a cache or moved into a new parent without a rebuild (a widget frame into a stack, a kept frame after a render) resets its per-gesture and per-bind state when it is taken off and when the touch ends, not only on its next DOWN, which a frame in a stack never sees (#296). A stack has one look: its padding and colour style every widget in it, so a preview styles every widget too (#303).

`CacheRuleTest` lists every map field and `getOrPut` cache in the app's code with its inputs and how it is dropped (the version or its event, with its views, or an input that can't change). A new one fails the test until it is listed. `ModelSignalTest` checks each event moves the signal, and `IconCacheTest` the stamp's inputs.

## Drag and drop

This uses the framework's `View.startDragAndDrop`. The payload says what's moving: a home item, an app from the drawer, an item out of a folder, or an app shortcut from the long-press menu. A drag that barely moves is a long-press and opens the menu instead. Dropping an app-like payload on another merges them into a folder; otherwise the drop needs free cells, unless widget overlap is on.

## Widgets

If a provider view throws during traversal, `WidgetHostView` posts the system error view after traversal. The next update retries the same widget ID. The layout stays intact.

The flow is pick, bind (silently, or through Android's permission prompt), configure, then place. Cancelling at any step frees the widget ID, and so does startup for any ID no item holds. Bind and configure are hand-offs (below): the widget mid-setup is their payload, so its result still lands if the launcher is killed meanwhile, and restoring a backup's widgets goes through the same steps. Resizing stays within the provider's limits.

## Tests

- **JVM unit tests** (`app/src/test`) cover all pure logic, plus a check that every translation's names and placeholders match English.
- **DeviceCheck** (`app/src/androidTest`) is a plain `Instrumentation` that sends real multi-touch events into the launcher window, for what can't be tested off-device (gestures, the real import path).
- **Maestro flows** (`flows/`) drive whole scenarios through the UI.
- **Device scripts** in `tools/` cover emulators, performance, leaks and accessibility checks.

[BUILDING.md](BUILDING.md) has the commands.

## Shortcuts taken on purpose

Simplifications are marked in the code with `ponytail:` comments. Each one says where it stops working and what the upgrade is. Find them with `grep -rn "ponytail:" app/src`.
