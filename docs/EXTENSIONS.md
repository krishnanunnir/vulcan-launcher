# Vulcan Extensions (Protocol v1)

Vulcan stays offline, sub-megabyte and free of third-party runtime dependencies. Optional features — weather, feeds, notes search, focus timers, home automation — plug into Vulcan as standalone Android APKs authored on a laptop and called over a narrow `ContentProvider` JSON contract.

Core Vulcan (`dev.vulcanlauncher`) never declares `INTERNET` or `QUERY_ALL_PACKAGES`, and never loads executable code from extensions. Each extension runs in its own Android sandbox and declares its own permissions.

## Hooks

| Capability | Where it shows | Timeout | Max output |
|---|---|---|---|
| `glance` | Status line beside the date on the home clock | 500 ms | 1 line (48 chars) |
| `card` (alias `now_card`) | Now page **and** placeable resizable Home-screen cards (`card`, `tint`, or `floating`) | 600 ms | 1 card, up to 6 appliance blocks (`hero`, `columns`, `sparkline`, `dots`, `rows`, `chips`, `ring`, `clock`) |
| `search` | Full-width attributed Spotlight cards in drawer search | 450 ms (2.5 s when prefixed) | Up to 5 results per extension |

## Manifest declaration

Vulcan discovers installed extensions via `<queries>` for `dev.vulcanlauncher.EXTENSION`. Each extension declares:

1. An exported `<activity>` with `dev.vulcanlauncher.EXTENSION` (and optional `dev.vulcanlauncher.EXTENSION_ACTIVATE` for navigation-only taps) plus `<meta-data>`:
   - `vulcan.protocol` (`Int`, required): `1`
   - `vulcan.authority` (`String`, required): must resolve to an exported, enabled `<provider>` in the **same package**
   - `vulcan.capabilities` (`String`, required): comma-separated subset of `glance`, `card`, `search`
   - `vulcan.cards` (`String`, optional): static card catalog `"id:Label:WxH,..."` (e.g. `"forecast:Forecast:4x2,compact:Compact:2x1"`)
   - `vulcan.summary` (`String`, optional, max 100 chars)
   - `vulcan.search_prefix` (`String`, optional, letter-initial `^[a-z][a-z0-9]{0,11}$`)
   - `vulcan.has_settings` (`Boolean`, optional, default `true`)
2. An exported `<provider>` with `android:authorities` matching `vulcan.authority`.

## Caller authentication (required for extensions)

Every extension `ContentProvider.call()` must verify its Binder caller before returning user data or performing actions:

```kotlin
if (callingPackage != "dev.vulcanlauncher") return null
```

For sensitive data, also verify Vulcan’s signing certificate SHA-256 (`GET_SIGNING_CERTIFICATES` on API 28+, `GET_SIGNATURES` on API 26–27). Treat `EXTENSION_ACTIVATE` intents as navigation-only; perform state mutations exclusively inside `ContentProvider.call("action", actionId, extras)`.

## ContentProvider contract

Vulcan calls `ContentProvider.call(method, arg, extras)` through `acquireUnstableContentProviderClient(authority)` on a dedicated 4-thread daemon pool. Every reply is a `Bundle` containing `"json"` (UTF-8, **≤ 32 KB**) and optional `PendingIntent`s whose `creatorPackage` equals the extension package.

### 1. `glance`
`method = "glance"`, `arg = null`, `extras = { protocol: 1, dark: Boolean }`
```json
{ "text": "27°C Partly cloudy", "expiresAt": 1796623800000 }
```
Optional `"tap"` `PendingIntent`.

### 2. `card` (Home & Now cards)
`method = "card"`, `arg = cardId` (e.g. `"forecast"` or `"default"`), `extras = { protocol: 1, dark: Boolean, widthDp: Int, heightDp: Int, surface: "card"|"tint"|"floating" }`

Supports up to **8 composable native appliance blocks** in `"blocks": [...]`:
- `hero`: `value`, `label`, `detail`, `badge`, `tone` (`neutral`|`accent`|`ok`|`warn`), `symbol`, `progress` (`0..100`), optional `chronometerTargetMs` + `countDown` (native in-process 1 Hz `Chronometer`)
- `ring`: `value` (`0..100`), `label`, `text`, `subtext`, `tone` (`neutral`|`accent`|`ok`|`warn`) — crisp vector dial ring
- `clock`: `hour` (`0..23`), `minute` (`0..59`), optional `label`, `day` (`1..31`), `showDate` — native analog clock dial
- `columns`: 2–4 `items` (`label`, `value`, `symbol`)
- `sparkline`: 2–24 finite `values`, optional `style` (`"line"`|`"bars"`), `minLabel`, `maxLabel`, `altText`
- `dots`: 1–14 `values` (`0..3` or boolean), optional `labels`, `altText`
- `rows`: up to 6 `items` (`title`, `subtitle`, `value`, `symbol`, `lines` `1..2`, `progress` `0..100`, `actionId`, `inline`, `copyText`)
- `chips`: up to 3 `items` (`label`, `symbol`, `actionId`, `inline`, `copyText`)

Optional `"tap"`, `"row_taps"`, and `"chip_taps"` `PendingIntent` bundles.

### 3. `search`
`method = "search"`, `arg = cleanedQuery`, `extras = { protocol: 1, prefixed: Boolean }`
```json
{
  "results": [
    { "title": "Tokyo, Japan", "subtitle": "Overcast · Feels 12°C", "value": "12°C", "symbol": "cloud", "copyText": "Tokyo: 12°C Overcast" }
  ]
}
```
All search extensions are **prefix-only by default**; extensions holding `INTERNET` are strictly prefix-only. Extensions without `INTERNET` may be opted into all-queries by the user, and unprefixed hits always render below installed apps.

### 4. Inline `action` & push updates
- Inline `action`: `method = "action"`, `arg = actionId`. Refreshes Glance, Home cards, and Now in place without opening another app (a `null` reply is treated as success).
- Push updates: call `contentResolver.notifyChange(Uri.parse("content://<authority>/vulcan"), null)`. Vulcan listens only while Home is resumed (marks dirty while paused), throttles to at most once every **30 s** per extension (leading + trailing), and refreshes only the notifying extension.

## Hardening summary

- **Crash & hang isolation:** `acquireUnstableContentProviderClient`, fixed 4-thread pool (`applicationContext` only), max 1 active Binder thread per package, token-safe `inFlight` cleanup, per-`(pkg, cap)` circuit breaker (auto-pauses after 5 consecutive failures).
- **No silent escalation:** allow-list `grantedCaps`, signing-cert SHA-256 pinning (API 26–36), effective `checkPermission(INTERNET)` check (catches `sharedUserId`), excluded from backups (`PASSING_STATE`) while preserved across restores, uninstalled packages pruned.
- **No spoofing or dead zones:** attributed search cards, apps always beat extensions when matched, Home cards always render a visible removable state (never null) with `cacheDir` disk fallback on cold start, ZWNJ preserved while BiDi/Zalgo/invisible fillers are stripped.
