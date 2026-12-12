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
- `Drawer` (`drawer`): the app drawer's tabs, pages and app grid. Its open and close motion is in `DrawerMotion`, what search finds besides apps in `DrawerSearch`, and tabs and folders as data in `Groups.kt`. How many cells fit and how tall a row is, in every drawer style, is decided in `DrawerCells.kt` only: the row height is the list area's at rest split into rows, and neither the keyboard nor a search moves it (#151). The paged style shows a typed query's results as a scrolling list.
- `FolderFx` (`folderFx`): the folder window.

Settings are split by job: `SettingsUi.kt` (the screen and its pages), `settings/EditDialogs.kt` (an item's label, icon and swipe), `IconGrid.kt` (an icon pack's grid, its own activity) and `GroupEditor.kt` (app pickers, drawer tabs and folders).

Pure logic (grid geometry, gestures, page effects, parsing, colour) is kept in top-level functions so it can be unit-tested without a device.

Settings are declared once, as `Choice` entries in `LOOKS` (`Looks.kt`): stored keys and values are English identifiers, and titles come from string resources. The model and storage are in `Store.kt`, in three SharedPreferences files: `layout`, `looks` and `data`. The backup file (format 2) is a readable JSON with a `howTo` and a `reference` section; it's a user-facing contract, so older formats stay readable.

## Data flow

1. `pageLayout` in `MainActivity` (a `PageLayout`: the items, the page count and the default page) is the single source of truth, and `editLayout { layout -> layout' }` is the only way to change it: the edit is a pure function, its result is held to the stored layout's rules (`checked`), saved in one write with the three together (layout version 3), then home is rebuilt if the page count changed or redrawn if only the items did. `items` is read-only outside it. Code outside home (PinActivity, a widget restore, an import) uses `Store.editLayout`. Only one activity edits the layout: a second one started outside the home task hands off to the home one and finishes. While home shows a stand-in for a stored layout it can't read, an edit marked `automatic` (the load on start, package sweeps) changes home only; the user's first edit saves over the stored text. The page count and default page were settings in `looks` before version 3; `Store.adoptPages` moves them once a readable layout is stored (`pageAdoption`).
2. Rendering rebuilds the views from `items`; widget views are kept and re-attached so widgets don't reload.
3. Apps that are missing for now (mid-update, disabled, on an unmounted SD card) are skipped, never deleted. Items are removed only when Android says the package or profile is gone for good.
4. Items that no longer fit a smaller grid, dock or page count stay stored and come back when it grows.
5. The layout file records its own format version and subgrid factor, so it reads correctly whatever the settings say. If it can't be read, the launcher falls back to the newest readable automatic backup; a single bad item is dropped on its own. A layout from a newer build is kept in `files/layout-v<N>.json`, never read as this build's.
6. Anything read from outside this build (stored preferences, a backup, another launcher's backup, an icon pack) goes through one decoder per source, which returns typed, range-checked values and reports what it dropped or repaired: `decodeLayout` and `wellFormed` (items), `dataValue` (data types), `decodeBackup` (backup files), `importToItems` (`.novabackup` rows), `readAppfilter` (icon packs), `groupsFromJson`. Code after them doesn't check again; `CorruptionTest` feeds them corrupted backups. Files are written with `writeAtomically` (temp file, sync, rename), and a failure is thrown to the caller.
7. Settings is its own screen (`SettingsActivity`), and so is an icon pack's grid (`IconGridActivity`). Each opens in a task of its own: in home's task, the Home gesture animated them away and back together with home (#100). Changing a setting marks home stale only if its `Choice.reload` is `REBUILD` (the default); home builds itself again once, in `onStart`, before it shows. A `LIVE` setting (a gesture's action) is read when it's used. Both activities extend `VulcanActivity` (settings, palette, dialogs). Every colour comes from one palette built at startup from the theme setting and night mode.

## Home's state and lifetime

- `MainActivity` owns home's views and the layout, and only it assigns them: its fields have private setters, so `a.workspace = …` or `a.pageLayout = …` from another file doesn't compile. A feature that needs state of its own keeps it in a small class beside its code, which home holds one of: `depth` (`Depth`, how far home sits behind a panel), `glance` (`Glance`, the clock's status line), `nowAhead` (`NowAhead`, the Now page built ahead) and `badges` (`Badges`). Don't add a feature's fields to `MainActivity`.
- What is open over home is one `Overlay` (`home/Overlays.kt`; the panels themselves are in `Overview.kt`, `Resize.kt`, `Now.kt` and `Folders.kt`): its kind, its view, an optional exit animation, an optional `refresh` and a `closed` callback. `OverlayHost` (`overlays`) holds two slots, a panel (folder, overview, resize frame, Now page) and a menu, which can sit over a panel. Only `showOverlay` and `closeOverlay` (through the host) change them. Back asks the overlay (`onBack`), the status-bar rule reads its kind, and an overlay whose view leaves the root is closed.
- After every model change `render()` calls `refreshOverlay()`: an open folder refills from its data, or closes once the folder is gone. Nothing refills a panel by hand.
- `rebuild()` starts with one `teardown()`: it closes every overlay (their `closed` callbacks run, so a pending rename is kept), resets drag and depth, hides the drawer and ends home's `Lifetime`.
- Work deferred against home goes through the lifetime, so a rebuild drops it: `later(ms) {}` for a posted runnable or timer (cancel with `cancelLater`), `lifetime.token()` checked in an animator's update and end or in an async result, and `afterLayout(view) {}` for work that needs a view measured (#70, #111, #117). Long-press timers also check the view still has a parent and window focus. Three waits are left unbound on purpose: a widget being placed (it survives a rebuild), the undo bar's timeout (it finishes a removal) and the Now page's background build (it touches no old views).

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

Treat RAM and APK size as **generous ceilings**, not a race to zero. Slightly higher RAM or APK size is acceptable whenever avoiding it would cause visible latency, blank icons, or user-facing bugs. Optimize cold start and structural overhead aggressively, but protect warm returns, instant tab switches, and native visual feel — and track each release in the `README.md` release-over-release table via `tools/perf/user-metrics.py`:

1. **RAM-tiered budgets (`memoryBudget` in `AppRepo.kt`):** Cache capacity and retention scale automatically from `ActivityManager.getMemoryInfo().totalMem` and `isLowRamDevice` — no user memory toggle.
   - **Low (`isLowRamDevice` or `≤ 3.2 GB` usable):** 128 icons; `OVER_SCROLL_NEVER` on API 31+.
   - **Mid (`≤ 6.2 GB` usable, 4–6 GB devices):** 1000 icons (every app); `OVER_SCROLL_NEVER` on API 31+.
   - **High (`> 6.2 GB` usable, 8 GB+ devices):** 1000 icons (every app); native `StretchEffect` overscroll enabled.
2. **App switches keep everything; only real pressure evicts:** Ordinary app switches (`onStop()`, `TRIM_MEMORY_UI_HIDDEN`) keep every decoded icon, the parsed icon pack and the drawer's views and lists; only the prebuilt Now page goes, and it is rebuilt on resume. A smaller icon cache re-decoded icons on every return to home and every scroll back, and dropping the pack re-parsed a multi-MB `appfilter.xml` mid-scroll (#218). Eviction (`releaseViews = true`, full `iconCache` clear, icon packs, shadow cache) waits for `TRIM_MEMORY_BACKGROUND` / `TRIM_MEMORY_COMPLETE` (and `RUNNING_CRITICAL` on Android 8–13; `RUNNING_LOW` drops only the packs) and runs one off-thread `Runtime.getRuntime().gc()` only while backgrounded so unreachable hardware bitmaps are reclaimed promptly. Never call `Runtime.getRuntime().gc()` on `onStop()` or while decoding icons.
3. **Two-lane priority icon engine:** Visible icon decodes run on a 2-thread expiring `PriorityBlockingQueue` (`Thread.NORM_PRIORITY - 1`, `ICON_PRIORITY_VISIBLE`, LIFO) ahead of 1-icon-per-task speculative prefetch (`ICON_PRIORITY_PREFETCH`, FIFO, cancelled/re-queued on `SCROLL_STATE_FLING` and O(1)-cancelled via separate `viewGen`/`prefetchGen` tokens + `WeakReference` so closing the drawer cancels prefetches without abandoning attached views). Heavy non-interactive work (`queryAllDateIcons`, cache file writes) runs on a separate low-priority expiring maintenance thread so Binder scans never stall visible icons.
4. **Visual continuity on cold misses:** Uncached drawer icons show a shared icon-shape silhouette (`ShapePlaceholderDrawable`) and fade in over 110 ms via a dedicated `ObjectAnimator` (with `hasOverlappingRendering() = false`, no offscreen GPU layer) once the drawer has settled open; warm cache hits and in-flight drawer opens render immediately with zero animation.
5. **Release gate:** Cold start `≤ 180 ms` (reference hardware), warm return / tab switch `0 ms` blank icons (`< 80 ms` cold drawer), scroll jank `≤ 2%`, and PSS under ceiling (`≤ 65 MB` idle home / `≤ 95 MB` drawer / `≤ 50 MB` after `TRIM_MEMORY_BACKGROUND` on reference hardware with real `EGL/GL mtrack`, or `≤ 45 / 50 / 35 MB` on software-GL 4 GB emulators).

## Drag and drop

This uses the framework's `View.startDragAndDrop`. The payload says what's moving: a home item, an app from the drawer, an item out of a folder, or an app shortcut from the long-press menu. A drag that barely moves is a long-press and opens the menu instead. Dropping an app-like payload on another merges them into a folder; otherwise the drop needs free cells, unless widget overlap is on.

## Widgets

The flow is pick, bind (silently, or through Android's permission prompt), configure, then place. Cancelling at any step frees the widget ID, and so does startup for any ID no item holds. The widget mid-setup is saved, so its result still lands if the launcher is killed meanwhile. Resizing stays within the provider's limits.

## Tests

- **JVM unit tests** (`app/src/test`) cover all pure logic, plus a check that every translation's names and placeholders match English.
- **DeviceCheck** (`app/src/androidTest`) is a plain `Instrumentation` that sends real multi-touch events into the launcher window, for what can't be tested off-device (gestures, the real import path).
- **Maestro flows** (`flows/`) drive whole scenarios through the UI.
- **Device scripts** in `tools/` cover emulators, performance, leaks and accessibility checks.

[BUILDING.md](BUILDING.md) has the commands.

## Shortcuts taken on purpose

Simplifications are marked in the code with `ponytail:` comments. Each one says where it stops working and what the upgrade is. Find them with `grep -rn "ponytail:" app/src`.
