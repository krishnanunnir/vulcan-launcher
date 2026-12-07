# Vulcan Cards & Extensions — Architecture & Design

**Status:** Draft for review  
**Scope:** Unifies portable offline **Vulcan Cards** (KWGT-style custom cards as tiny JSON files/links, zero APKs) with **Vulcan Extensions** (companion APK hooks strictly for networked or external-app integrations).

---

## 1. Why Split Cards from Extensions?

Android launchers face two fundamentally different customization needs that break down when forced into one mechanism:

1. **Offline, aesthetic, personal cards** — Year Progress, 12-Month Dot Matrix, World Clocks, Countdowns, Battery/RAM/Storage telemetry, Focus timers, Habit streaks, Quotes, Quick Links.
   - These require **zero extra permissions** (`0 INTERNET`, `0 LOCATION`).
   - Shipping them as separate APKs is bad UX: it clutters the app drawer and Settings → Apps, requires Android Studio and signing to tweak, and cannot be shared as a 25-line snippet.
   - **Delivery format:** a tiny portable **`.vulcan-card.json` file or `#c=` link** (like Vulcan's existing `StyleLink`), rendered natively inside Vulcan.

2. **Networked or external-app integrations** — Open-Meteo Weather, Home Assistant, Obsidian/Logseq vault search, Todoist, Transit, Termux scripts.
   - Vulcan itself must remain **strictly zero `INTERNET`**, **zero `QUERY_ALL_PACKAGES`**, and **zero third-party runtime dependencies**.
   - On Android, a separate package (APK) is the **only OS-enforced permission boundary** that lets a launcher surface live weather or third-party app data without taking on those permissions itself.
   - **Delivery format:** a companion **APK Extension** implementing the hardened `dev.vulcanlauncher.EXTENSION` v1 `ContentProvider` hook.

### How this compares to KWGT

| Capability | KWGT | Vulcan Cards (JSON / `#c=` link) | Vulcan Extensions (APK) |
|---|---|---|---|
| Delivery format | `.kwgt` preset (requires KWGT Pro app) | **1–3 KB JSON file or link** (zero extra apps) | Companion APK |
| Works on Home, Now, and Glance | Home widgets only | **Home, Now, and Glance** | **Home, Now, Glance, and Drawer Search** |
| Permissions added to launcher | KWGT holds `INTERNET`, location, storage, notifications, etc. | **Zero** | **Zero** (permissions stay isolated in the extension APK) |
| Rendering | `RemoteViews` bitmaps | **Native Vulcan Views** (6 Appliance Blocks, `m3` theme, 1 Hz `Chronometer`) | **Same 6 Native Appliance Blocks** |
| Easy to tweak & share from a laptop | Yes | **Yes** (plain JSON / web link + auto-generated parameter sheet) | Author-built APK |

**One renderer, two sources:** Both Vulcan Cards and Vulcan Extensions produce the **exact same `ExtCardPayload` (6 Native Appliance Blocks)** rendered by [`ExtensionCardView.kt`](../app/src/main/java/dev/vulcanlauncher/home/ExtensionCardView.kt) on Home (`Card` / `Translucent` / `Floating`) and Now.

---

## 2. Design Principles & Non-Goals

1. **Zero `INTERNET` and zero `QUERY_ALL_PACKAGES` in Vulcan core.** Non-negotiable.
2. **Laptop-authored, phone-tweakable — no in-app WYSIWYG editor.** Layout and structure are written on a laptop (in any text editor or via the static `vulcanlauncher.dev/design/` web tool, matching `StyleLink.kt`). On the phone, users resize, switch surface style (`Card` / `Translucent` / `Floating`), and edit declared card parameters (`params`) in a simple native sheet.
3. **No scripting language, no `eval`, no Turing-complete formulas.** Local cards use a flat, deterministic, single-pass `{token}` lookup table with hard bounds. A hostile card file can never loop, crash, stall the UI thread, or escape Vulcan's sandbox.
4. **Native appliance cohesion.** Cards inherit Vulcan's theme palette, typography, corner radius, light/dark mode, and 24-unit vector symbol library (`Symbols.kt`). No arbitrary fonts, bitmaps, WebViews, or custom drawables.
5. **Zero new runtime dependencies.** Standard Android SDK + `org.json` only.

---

## 3. Layer 1: Vulcan Cards (Portable JSON / `#c=` Links)

### 3.1 Distribution & Import Formats

Matching [`StyleLink.kt`](../app/src/main/java/dev/vulcanlauncher/settings/StyleLink.kt) (`https://vulcanlauncher.dev/design/#s=<base64url>`):

- **Shareable link:** `https://vulcanlauncher.dev/design/#c=<unpadded-base64url-utf8-json>`
  - Hard cap: **≤ 8 KB** decoded UTF-8 JSON (typical cards are 400–1,200 bytes).
- **Local file:** `*.vulcan-card.json` imported via Android's system document picker (`ACTION_OPEN_DOCUMENT` — zero storage permissions).
- **Paste JSON or link:** Direct paste box in **Settings → Cards** (or **Home Long-Press → More → Cards → Import**).
- **Built-in starter gallery (optional, ≤ 4 KB total in `res/raw/`):** Ships 4 clean starter templates (Year Progress, World Clocks, System Pulse, Focus & Habits) that users can add in one tap, inspect, export as JSON/link, edit on a laptop, and re-import.

Before importing any external link or file, Vulcan shows a **live rendered preview** of the card (using current local data) plus its declared actions so the user sees exactly what it looks like before saving.

### 3.2 Card Schema (`vulcan-card-1`)

A card JSON document has 5 top-level fields:

```json
{
  "v": 1,
  "id": "year-progress",
  "name": "Year Progress",
  "size": "5x2",
  "refresh": "minute",
  "params": {
    "accentBadge": { "type": "text", "label": "Badge", "default": "Q{date.quarter} · {date.month_short}" },
    "showSubStats": { "type": "toggle", "label": "Show week / month / today", "default": true }
  },
  "glance": "{date.year} · {year.pct1}% · {year.days_left}d left",
  "blocks": [
    {
      "type": "hero",
      "label": "{date.year} PROGRESS",
      "value": "{year.pct1}%",
      "detail": "Day {year.day} of {year.days} · {year.days_left} days left",
      "badge": "{param.accentBadge}",
      "tone": "accent",
      "progress": "{year.pct}"
    },
    {
      "type": "dots",
      "source": "year.months",
      "labels": ["J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D"],
      "altText": "Month {date.month} of 12"
    },
    {
      "type": "columns",
      "when": "{param.showSubStats}",
      "items": [
        { "label": "WEEK", "value": "{date.week}/{date.weeks_in_year}" },
        { "label": "MONTH", "value": "{month.pct}%" },
        { "label": "TODAY", "value": "{day.pct}%" }
      ]
    }
  ]
}
```

#### Field rules & hard caps
| Field | Rule |
|---|---|
| `v` | Required integer `1`. Unknown versions are rejected cleanly. |
| `id` | `^[a-z][a-z0-9_-]{0,31}$` (sanitized via `sanitizePrefix`-style rule). |
| `name` | Card title, max 40 chars (sanitized). |
| `size` | Default grid span `WxH` (`W` in `2..6`, `H` in `1..6`; clamped to `looks.cols`/`looks.rows` on placement). |
| `refresh` | Hint for update cadence: `"static"` (tap/resume only), `"minute"` (when visible on Home/Now), `"battery"` (on sticky battery/screen-on). Never wakes the device in the background. |
| `params` | Optional map of **≤ 8** user-editable parameters (see §3.4). |
| `glance` | Optional Glance line template (max 48 chars after interpolation). Only active if user enables this card for Glance. |
| `blocks` | Required array of **1..6** blocks using the exact 6 Native Appliance Block types (`hero`, `columns`, `sparkline`, `dots`, `rows`, `chips`). |

### 3.3 Built-in Offline Data Tokens (Zero Extra Permissions)

Tokens use strict `{namespace.key}` or `{namespace.arg.key}` syntax resolved in a **single O(n) pass** (max 64 token expansions per card, no nested/recursive expansion beyond 1 level for `{param.*}`). Unrecognized tokens resolve to `""`.

#### Calendar & Time Progress
| Token | Example output | Notes |
|---|---|---|
| `{date.year}`, `{date.quarter}`, `{date.month}`, `{date.month_short}`, `{date.day}`, `{date.weekday_short}` | `2026`, `4`, `12`, `DEC`, `7`, `MON` | Local calendar |
| `{date.week}`, `{date.weeks_in_year}` | `50`, `52` | ISO/locale week |
| `{time.24h}`, `{time.12h}`, `{time.ampm}` | `14:23`, `2:23`, `PM` | Local wall clock |
| `{year.day}`, `{year.days}`, `{year.days_left}`, `{year.pct}`, `{year.pct1}` | `341`, `365`, `24`, `93`, `93.4` | `pct` = integer `0..100` for progress bars; `pct1` = 1 decimal |
| `{month.pct}`, `{day.pct}` | `21`, `60` | Integer `0..100` |
| `source: "year.months"` (on `dots` block) | `[3,3,3,...,2]` | 12-month dot levels (`3`=past, `2`=current, `0`=future) |

#### World Clocks (`tz` = IANA ID or built-in 3-letter alias)
| Token | Example output | Notes |
|---|---|---|
| `{tz.<zone>.24h}` / `{tz.<zone>.12h}` | `08:53` / `8:53 AM` | e.g. `{tz.Europe/London.24h}` or `{tz.TYO.24h}` |
| `{tz.<zone>.symbol}` | `sun` or `moon` | `sun` for local hours `06..18`, `moon` otherwise |
| `{tz.<zone>.offset}` | `UTC+0`, `UTC+5.5`, `UTC-5` | DST-aware via `TimeZone.getOffset` |
| `{tz.<zone>.code}` | `LON`, `TYO`, `NYC` | 3-letter display code |

#### Countdowns & Native 1 Hz Timers
| Token | Example output | Notes |
|---|---|---|
| `{countdown.<YYYY-MM-DD>.days}` | `24` | Days remaining (`0` once passed) |
| `{countdown.<YYYY-MM-DD>.pct}` | `93` | Progress within trailing 365-day window |
| `{countdown.<YYYY-MM-DD>.date}` | `Jan 1, 2027` | Formatted date |
| `{countdown.<YYYY-MM-DD>.epoch_ms}` | `1798761600000` | Can bind to `Hero.chronometerTargetMs` for native 1 Hz countdown |
| `{timer.<key>.target_ms}`, `{timer.<key>.running}`, `{timer.<key>.remaining}` | Live Pomodoro/timer state | Backed by Vulcan's local timer state (0 IPC, ticks natively via `Chronometer`) |

#### Local Device Telemetry (0 permissions)
| Token | Example output | Notes |
|---|---|---|
| `{battery.pct}`, `{battery.state}`, `{battery.tone}`, `{battery.temp_c}`, `{battery.temp_f}`, `{battery.volts}` | `100`, `CHARGING`, `ok`, `25.0`, `77.0`, `5.00` | Sticky `ACTION_BATTERY_CHANGED` |
| `{ram.pct}`, `{ram.used_gb}`, `{ram.total_gb}`, `{ram.free_gb}` | `58`, `2.2`, `3.8`, `1.6` | `ActivityManager.getMemoryInfo` |
| `{storage.pct}`, `{storage.free_gb}`, `{storage.total_gb}` | `38`, `8.5`, `14` | `StatFs` on data partition |
| `{device.uptime}`, `{device.model}`, `{device.android}` | `1d 17h`, `Pixel 9`, `16` | `SystemClock.elapsedRealtime()` + `Build` |
| `source: "ram.history"` / `"battery.history"` (on `sparkline` block) | Rolling 14-point float series | Recorded opportunistically on screen-on / card render (zero background polling) |

#### Local Stateful Counters (Habits, Water, Streaks — 0 permissions)
| Token / Action | Example | Notes |
|---|---|---|
| `{counter.<key>.value}`, `{counter.<key>.goal}`, `{counter.<key>.pct}` | `6`, `8`, `75` | Daily-reset or persistent counter stored in `Store.data` |
| `source: "counter.<key>.week"` (on `dots` block) | `[3,3,2,3,0,3,3]` | 7-day habit dot heatmap |
| Tap action `"counter:<key>:+1"` / `"counter:<key>:reset"` | Inline chip/row tap | Mutates counter and re-renders the card immediately on Home & Now |

#### Optional Graceful Tokens (Only if the user already granted Vulcan that permission)
- If the user has **already** enabled Notification Access for Vulcan's Now Media card: `{media.title}`, `{media.artist}`, `{media.state}` (empty string if not granted — never prompts for permission).
- If the user has **already** enabled Calendar access for Vulcan Search: `{next_event.title}`, `{next_event.in}` (empty string if not granted).

### 3.4 User-Editable Parameters (`params`) — Customization Without a WYSIWYG Editor

This solves *"can the user edit anything?"* without building a drag-and-drop editor inside Vulcan.

Any card can declare up to **8 typed parameters**:
- `"type": "text"` (max 40 chars) — e.g. countdown title, greeting, header label
- `"type": "date"` (`YYYY-MM-DD`) — e.g. countdown target date
- `"type": "int"` (`min`, `max`) — e.g. hydration goal (`1..30`), Pomodoro minutes (`5..90`)
- `"type": "toggle"` (`true` / `false`) — e.g. 24-hour clock, °C vs °F, show/hide sub-columns
- `"type": "choice"` (`options: [...]`) — e.g. chart style (`line` vs `bars`), metric (`ram` vs `battery`)
- `"type": "tz"` — built-in searchable timezone/city picker (for World Clocks!)

When the user long-presses a placed Card on Home → **Edit**, Vulcan automatically builds a clean native M3 sheet from `params` (using existing `SettingPatterns.kt` controls). Saving updates the placed card's parameter overrides and re-renders **instantly** in place.

Each placed instance on Home stores its own parameter overrides — so a user can place **two** Countdown cards from the same template (one for *"Product Launch"* and one for *"Trip to Tokyo"*)!

### 3.5 Safe Card Tap Actions (Allow-List Only)

Local cards can attach tap actions to cards, rows, or inline chips — strictly restricted to a small, audited allow-list:
- `counter:<key>:+1`, `counter:<key>:-1`, `counter:<key>:reset` — updates a local counter/habit
- `timer:<key>:toggle:<minutes>`, `timer:<key>:reset` — starts/pauses/resets a native `Chronometer` focus timer
- `copy:<text>` — copies interpolated text to clipboard with toast confirmation
- `vulcan:<action>` — safe subset of Vulcan's built-in launcher actions (e.g. `search`, `now`, `settings`, `notifications`, `quicksettings`)
- `app:<package>` — opens an installed app via `LauncherApps` (strictly user-tapped, never arbitrary URI schemes like `http://` or `intent://`)

### 3.6 Two More Complete Reference Card Examples

#### World Clocks (`5×1` — ~550 bytes)
```json
{
  "v": 1,
  "id": "world-clocks",
  "name": "World Clocks",
  "size": "5x1",
  "refresh": "minute",
  "params": {
    "c1": { "type": "tz", "label": "City 1", "default": "Asia/Kolkata" },
    "c2": { "type": "tz", "label": "City 2", "default": "Asia/Tokyo" },
    "c3": { "type": "tz", "label": "City 3", "default": "Europe/London" },
    "c4": { "type": "tz", "label": "City 4", "default": "America/New_York" },
    "use24h": { "type": "toggle", "label": "24-hour time", "default": true }
  },
  "blocks": [
    {
      "type": "columns",
      "items": [
        { "label": "{tz.{param.c1}.code}", "symbol": "{tz.{param.c1}.symbol}", "value": "{tz.{param.c1}.time}" },
        { "label": "{tz.{param.c2}.code}", "symbol": "{tz.{param.c2}.symbol}", "value": "{tz.{param.c2}.time}" },
        { "label": "{tz.{param.c3}.code}", "symbol": "{tz.{param.c3}.symbol}", "value": "{tz.{param.c3}.time}" },
        { "label": "{tz.{param.c4}.code}", "symbol": "{tz.{param.c4}.symbol}", "value": "{tz.{param.c4}.time}" }
      ]
    }
  ]
}
```
*(When `use24h` is toggled in the card's Edit sheet, `{tz.*.time}` formats in 24h or 12h.)*

#### System Pulse (`5×2` — ~720 bytes)
```json
{
  "v": 1,
  "id": "system-pulse",
  "name": "System Pulse",
  "size": "5x2",
  "refresh": "battery",
  "params": {
    "fahrenheit": { "type": "toggle", "label": "Temperature in °F", "default": false },
    "chart": { "type": "choice", "label": "History style", "options": ["bars", "line"], "default": "bars" }
  },
  "blocks": [
    {
      "type": "hero",
      "label": "DEVICE TELEMETRY",
      "value": "{battery.pct}%",
      "detail": "{battery.state_label} · {battery.temp} · {battery.volts}V",
      "badge": "{battery.state}",
      "tone": "{battery.tone}",
      "symbol": "bolt",
      "progress": "{battery.pct}"
    },
    {
      "type": "sparkline",
      "source": "ram.history",
      "style": "{param.chart}",
      "altText": "RAM usage history"
    },
    {
      "type": "columns",
      "items": [
        { "label": "RAM", "value": "{ram.used_gb}/{ram.total_gb}G" },
        { "label": "FREE", "value": "{storage.free_gb} GB" },
        { "label": "UPTIME", "value": "{device.uptime}" }
      ]
    }
  ]
}
```

### 3.7 Storage, Backup & Home Placement

- **Card library:** Stored in `Store.data["cards"]` (JSON array of imported card templates, capped at 32 cards, max 8 KB each). **Included in Vulcan backups** because local cards are portable data with no security grants or device-specific signing certs!
- **Placed Home items:** Uses a structured `Item` (either `action = "card"`, `cls = cardId`, `surface = "card"|"tint"|"floating"`, and optional per-instance `params` stored cleanly in `Store.data["cardParams"]` keyed by item slot/UUID, keeping `Item` minimal).
- **Home long-press menu** for a placed Vulcan Card:
  - **Resize**
  - **Card style** (`Card` / `Translucent` / `Floating`)
  - **Edit** (auto-generated sheet from `params`, when declared)
  - **Switch card** (swap to another saved card in place)
  - **Share** (copies `#c=` link or exports `.vulcan-card.json`)
  - **Remove**
- **Refresh model (zero background battery drain):**
  - Never uses `AlarmManager`, `WorkManager`, or background services.
  - Refreshes only while Home or Now is visible (`resumed`):
    - On `onResume` / screen-on (`ACTION_SCREEN_ON`)
    - On `ACTION_TIME_TICK` (once per minute, registered only while Home/Now is resumed AND at least one visible card has `refresh == "minute"`)
    - On tap (`counter:*`, `timer:*`)
  - `Chronometer`-based timers tick at 1 Hz natively in Android's `Chronometer` view with zero evaluation work.

---

## 4. Layer 2: Third-Party Hooks via the Same DSL (`Vulcan Bridge`) & Native Extensions

Because Vulcan core holds **zero `INTERNET`**, Vulcan itself cannot open network sockets. Instead of requiring developers to compile a separate Kotlin APK for every REST API (Weather, Home Assistant, GitHub, Pi-hole, Stocks, Transit, RSS), **one single optional companion APK — `Vulcan Bridge` (`dev.vulcanlauncher.bridge`)** — holds `INTERNET` and executes **declarative HTTP Hook DSL** specs using the exact same `vulcan-card-1` schema:

### 4.1 Declarative `fetch` & `search` Blocks in the DSL

```json
{
  "v": 1,
  "id": "github-repo",
  "name": "GitHub Repo",
  "size": "5x2",
  "params": {
    "repo": { "type": "text", "label": "Repository (owner/name)", "default": "torvalds/linux" }
  },
  "fetch": {
    "url": "https://api.github.com/repos/{param.repo}",
    "allowedHosts": ["api.github.com"],
    "intervalMin": 30,
    "extract": {
      "stars": "$.stargazers_count",
      "forks": "$.forks_count",
      "issues": "$.open_issues_count",
      "lang": "$.language",
      "desc": "$.description"
    }
  },
  "blocks": [
    {
      "type": "hero",
      "label": "{param.repo}",
      "value": "{fetch.stars}",
      "detail": "{fetch.desc}",
      "badge": "{fetch.lang}",
      "tone": "accent",
      "symbol": "star"
    },
    {
      "type": "columns",
      "items": [
        { "label": "STARS", "value": "{fetch.stars}" },
        { "label": "FORKS", "value": "{fetch.forks}" },
        { "label": "ISSUES", "value": "{fetch.issues}" }
      ]
    }
  ]
}
```

#### Third-Party Hook Security Rules (Enforced inside `Vulcan Bridge`)
- **HTTPS only** (rejects `http://`, `file://`, `content://`, private RFC1918 IPs unless explicitly enabled for LAN Home Assistant/Pi-hole).
- **Explicit host allow-list (`allowedHosts`)** shown to the user before enabling; redirects to unlisted hosts are blocked.
- **Local-only secrets (`"type": "secret"` params):** Bearer tokens / API keys are stored locally in `Vulcan Bridge` preferences and **stripped automatically** when exporting `#c=` share links.
- **Flat JSON-path extractor (no JS/`eval`):** Supports `$.a.b[0].c`, array slices `$.hourly.temperature_2m[0..9]` (for sparklines), and safe built-in formatters (`round`, `fixed1`, `kfmt`, `wmo_label`, `wmo_symbol`).
- **Headless `{ext.*}` & Native App Extensions:** Real Android apps with private databases (Obsidian, Todoist, Termux) can still implement the hardened `ContentProvider` v1 hook documented in [`EXTENSIONS.md`](./EXTENSIONS.md) with Binder caller auth, cert pinning, allow-list `grantedCaps`, prefix-only default search, and 4-thread isolated execution.

---

## 5. Security & Abuse Model for Layer 1 Cards

Even though Vulcan Cards run locally with zero permissions, a user may import a `#c=` link from the internet. Guardrails:

| Threat | Defense |
|---|---|
| Oversized / zip-bomb / deeply nested JSON | Hard 8 KB UTF-8 cap before `JSONObject` parsing; flat fixed-depth schema (blocks → items, no recursion). |
| Infinite loop / ReDoS / CPU spike | No scripting engine, no regex evaluation on card content; single linear scan resolving ≤ 64 `{token}` placeholders per render. |
| Zalgo / BiDi spoofing / invisible fillers | Every rendered string passes through `sanitizeText()` (caps combining marks ≤ 2, strips BiDi overrides/isolates & Hangul/Braille fillers, preserves ZWNJ). |
| Clickjacking / phishing links | No arbitrary URL or `intent://` actions allowed. Tap actions are strictly allow-listed (`counter:`, `timer:`, `copy:`, `vulcan:`, `app:`). |
| Silent import / surprise behavior | Importing a `#c=` link or `.json` file always displays a live preview + summary of any `app:` / `vulcan:` actions before saving. |
| Battery drain | Zero background receivers or alarms; `ACTION_TIME_TICK` registered only while resumed and only when a minute-refresh card is actually placed. |

---

## 6. Laptop Authoring & Sharing Workflow

1. **Write or tweak on laptop:**
   - Edit a 25-line `.vulcan-card.json` in any editor (or visually preview/tweak it on the static `vulcanlauncher.dev/design/` web page alongside Vulcan's existing Theme Designer).
   - Export as a `.vulcan-card.json` file or copy the `#c=` share link / QR code.
2. **Import into Vulcan (2 seconds):**
   - Open the `#c=` link (or paste in **Settings → Cards → Import**, or pick the `.vulcan-card.json` file).
   - Preview renders live with real device data → tap **Save** (or **Save & add to Home**).
3. **Customize anytime on phone:**
   - Long-press on Home → **Resize**, **Card style** (`Card` / `Translucent` / `Floating`), **Edit** (auto-generated `params` sheet), **Switch card**, or **Share**.

---

## 7. Implementation Roadmap

### Phase 1 — Core Card Engine (Pure JVM-tested model)
- Add `app/src/main/java/dev/vulcanlauncher/model/Cards.kt`:
  - `CardTemplate`, `CardParam`, `CardParamType`, `parseCardTemplate()`, `encodeCardLink()` / `decodeCardLink()` (`#c=` Base64URL matching `StyleLink.kt`).
  - `TokenResolver` (single-pass O(n) resolver for `date.*`, `year.*`, `month.*`, `day.*`, `tz.*`, `countdown.*`, `battery.*`, `ram.*`, `storage.*`, `device.*`, `counter.*`, `timer.*`) returning a standard `ExtCardPayload`.
  - Unit tests in `CardsTest.kt` (token bounds, leap years, DST timezones, malformed JSON, 8 KB cap, Zalgo/BiDi sanitization, allow-listed actions).

### Phase 2 — Local State & Unified Renderer Wiring
- Refactor `ExtensionCardView.kt` → shared `CardView.kt` rendering `ExtCardPayload` for both **Vulcan Cards** (`item.isCard`) and **Vulcan Extensions** (`item.isExtCard`).
- Add `CardHost.kt` (local counter/timer state in `Store.data`, rolling RAM/battery history ring, resumed-only `ACTION_TIME_TICK` refresh when minute-cards exist).
- Wire **Home Long-Press → More → Cards** (with the 4 built-in starter templates + user-imported cards), plus **Edit** (auto-generated `params` sheet), **Switch card**, and **Share `#c=` link** on placed Home cards.
- Add **Settings → Cards** (import from link/paste/file, preview, manage, export/share).

### Phase 3 — Clean Up Reference Repos
- **Retire local-only demo APKs** (`vulcan-horizon-extension`, `vulcan-pulse-extension`, `vulcan-desk-extension`) by converting them into the 4 tiny built-in / shareable `.vulcan-card.json` templates (**Year Progress**, **World Clocks**, **System Pulse**, **Focus & Habits** — ~2.5 KB total vs. 2.5 MB of 3 separate APKs!).
- Keep **[`vulcan-weather-extension`](../../vulcan-weather-extension)** as the clean canonical reference for **Layer 2 APK Extensions** (demonstrating `INTERNET` isolation, live Open-Meteo forecasts, `w tokyo` Drawer Search, Glance, and Binder caller authentication).
- Add a **Card tab** to the static web designer (`docs/design/`) so users can edit JSON with live preview on their laptop and scan a QR / copy `#c=` directly to Vulcan.
