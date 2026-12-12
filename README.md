<div align="center">

<img src="docs/icon.svg" width="112" height="112" alt="Vulcan sunset logo">

# Vulcan

**A full launcher under 1 MB.**<br>
Grids, gestures, icon packs, widgets and smart search, with no libraries and no internet access.

### 0.7 MB download · 0 third-party libraries · 0 network permissions

[![Latest release](https://img.shields.io/github/v/release/krishnanunnir/vulcan-launcher?label=release&color=E8721C)](https://github.com/krishnanunnir/vulcan-launcher/releases/latest)
[![Android 8+](https://img.shields.io/badge/Android-8%2B-4E8F3A?logo=android&logoColor=white)](docs/GUIDE.md#install)
[![No internet permission](https://img.shields.io/badge/internet%20permission-none-2A2A28)](docs/PERMISSIONS.md)
[![License: MIT](https://img.shields.io/github/license/krishnanunnir/vulcan-launcher?color=595752)](LICENSE)

<a href="https://f-droid.org/packages/dev.vulcanlauncher/"><img src="https://f-droid.org/badge/get-it-on.png" height="66" alt="Get it on F-Droid"></a>
<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/krishnanunnir/vulcan-launcher"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" height="66" alt="Get it on Obtainium"></a>
<a href="https://vulcanlauncher.dev/design/"><img src="docs/design/badge.svg" height="66" alt="Style it in the Vulcan designer"></a>
<br>
<a href="https://github.com/krishnanunnir/vulcan-launcher/releases/latest/download/vulcan-launcher.apk"><img src="https://img.shields.io/badge/Download%20APK-E8721C?style=for-the-badge&logo=android&logoColor=white" height="44" alt="Download the latest Vulcan APK"></a>
&nbsp;
<a href="https://github.com/krishnanunnir/vulcan-launcher/releases"><img src="https://img.shields.io/badge/All%20releases-2A2A28?style=for-the-badge&logo=github&logoColor=white" height="44" alt="All Vulcan releases on GitHub"></a>

<img src="docs/screenshots/home.jpg" width="40%" alt="Home screen: a clock widget over a sunset wallpaper, a row of apps with a Media folder, five dock apps and the search bar">
&nbsp;
<img src="docs/screenshots/settings.jpg" width="40%" alt="Settings: the Vulcan logo and version above home screen, app drawer, folder, search, gesture, Now page and badge options">

</div>

## Features

- **Your layout:** grids up to 12×12, up to 9 pages with transition effects, widgets you can resize, stack, overlap or place in the dock, a replaceable home search bar, a multi-page dock with a default page, and a layout lock.
- **App drawer:** a vertical grid, a list or horizontal pages, with search, tabs, nested drawer folders, favourites, a frequently used row and hidden apps.
- **Smarter search:** forgives typos, matches initials, finds shortcuts, settings and contacts, does sums and unit conversions, sets timers and alarms.
- **Gestures:** swipe, double-tap, pinch, or swipe and rotate with two fingers to open apps, websites, shortcuts, Private Space, notifications, the flashlight or the screen lock.
- **Your look:** icon packs, themed icons, shapes, custom icons and labels, folder previews, app launch animations, per-app language picker, night mode on a schedule.
- **Notification badges:** dots, counts or the notification's own picture on app icons.
- **Now page:** date, music, upcoming events, favourite contacts and cards of your own.
- **Import and backups:** bring your home screen, app drawer, gestures and icon shape across from Nova, Lawnchair or Octopi, and back up or share your whole setup.
- **Private by design:** no internet permission, no ads, no analytics. [What each permission is for](docs/PERMISSIONS.md).

## Vulcan performance

**Starts about 4× faster than Nova and needs less than half the home-screen memory of any other launcher tested, from a 0.7 MB download.**

| Lower is better | **Vulcan** 0.33.1 | Octopi 1.955 | Lawnchair 15 Beta 3 | Nova 9.0.2 |
|---|---|---|---|---|
| Cold start | **144 ms** | 157 ms | 467 ms | 565 ms |
| Memory, home screen idle | **69 MB** | 376 MB | 144 MB | 308 MB |
| Memory, app drawer open | **122 MB** | 236 MB | 173 MB | 378 MB |
| Janky frames, drawer scroll | **1.5%** | 4.0% | 2.4% | 2.1% |

Galaxy S23, Android 17, 29 Nov 2026. Cold start is the median of 5 runs; memory and jank are one run each and vary by a few MB and a few percent between runs, so the jank gap is small: all four scroll smoothly. Method and charts: [vulcanlauncher.dev/benchmark](https://vulcanlauncher.dev/benchmark) ([source](docs/benchmark.html)). Re-run it with `tools/perf/release-check.sh`.

### Release-over-release metrics

We track user-felt metrics across releases so regressions stand out immediately. Memory and APK size are treated as ceilings (a few extra MB is fine when it keeps returning home and opening the drawer instant), not numbers to squeeze at the cost of responsiveness or visual polish.

| Version | APK | Cold start | Cold drawer (p50 / p95) | Search (p50 / p95) | Scroll (p50 / p95) | Idle home PSS | Drawer PSS | Background `onStop` PSS (views) | `TRIM_MEMORY_BACKGROUND` PSS (views) |
|---|---:|---:|---|---|---|---:|---:|---|---|
| 0.34 | 656.9 KB | 1130 ms | 53 / 77 ms | 69 / 150 ms | 32 / 57 ms | 27.8 MB | 32.2 MB | 36.2 MB (162) | 32.7 MB (210) |
| 0.34.1 | 683.0 KB | 1839 ms | 81 / 121 ms | 34 / 81 ms | 32 / 113 ms | 28.3 MB | 32.7 MB | 36.4 MB (162) | 33.0 MB (210) |
| 0.34.2 | 687.0 KB | 266 ms | 65 / 85 ms | 53 / 150 ms | 48 / 69 ms | 27.1 MB | 37.3 MB | 38.6 MB (150) | 35.4 MB (198) |
| 0.35 | 918.1 KB | 346 ms | 53 / 61 ms | 32 / 65 ms | 32 / 61 ms | 35.6 MB | 37.3 MB | 39.3 MB (146) | 36.0 MB (194) |
| 0.35.1 | 651.6 KB | 271 ms | 48 / 57 ms | 40 / 85 ms | 32 / 53 ms | 26.5 MB | 32.5 MB | 30.3 MB (57) | 29.8 MB (57) |
| **0.35.2** | **654.9 KB** | **237 ms** | **46 / 61 ms** | **36 / 81 ms** | **31 / 57 ms** | **26.8 MB** | **37.0 MB** | **31.3 MB (146)** | **26.6 MB (57)** |

Android 17 emulator (`vulcan-37-phone`, 4 GB RAM / MID tier, software GL, signed release APKs), 9 Dec 2026; medians of 3 rounds per version via `tools/perf/user-metrics.py`. Emulator frame times are higher in absolute ms than physical hardware and report `Graphics: 0` (SwiftShader), so compare rows relative to each other and verify real `EGL/GL mtrack` on HIGH-tier hardware with `tools/perf/release-check.sh`. Re-run and compare with `ANDROID_SERIAL=<serial> tools/perf/user-metrics.py <label> --rounds 3 --apk <apk>`.

## Install

Get it from [F-Droid](https://f-droid.org/packages/dev.vulcanlauncher/), [Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/krishnanunnir/vulcan-launcher) or as an [APK](https://github.com/krishnanunnir/vulcan-launcher/releases/latest/download/vulcan-launcher.apk) (Android 8+), then press **Home** and pick **Vulcan → Always**. Coming from another launcher? See the [guide](docs/GUIDE.md#coming-from-another-launcher).

## Learn more

- [Website](https://vulcanlauncher.dev/): overview, [Vulcan vs Nova](https://vulcanlauncher.dev/nova-alternative), [Nova 8.9.4 privacy analysis](https://vulcanlauncher.dev/nova-launcher-privacy), [migration guide](https://vulcanlauncher.dev/migrate), [download & APK verification](https://vulcanlauncher.dev/download), [changelog](https://vulcanlauncher.dev/changelog), [Vulcan Designer](https://vulcanlauncher.dev/design/), and [wallpapers](https://vulcanlauncher.dev/wallpapers)
- [Guide](docs/GUIDE.md) ([web](https://vulcanlauncher.dev/guide)): install options, importing from another launcher, sharing a style, AI-assisted layouts, what Vulcan won't do
- [Privacy and permissions](docs/PERMISSIONS.md) ([web](https://vulcanlauncher.dev/permissions)) and [privacy policy](https://vulcanlauncher.dev/privacy)
- [Building from source](docs/BUILDING.md) and [architecture](docs/ARCHITECTURE.md)
- [Translating](docs/TRANSLATING.md)
- [Discord](https://discord.gg/SH4R7ERCVK): quick questions, help and home screen setups (bugs and ideas stay on GitHub)

## License

[MIT](LICENSE).
