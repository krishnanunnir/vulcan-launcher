<div align="center">

<img src="docs/icon.svg" width="112" height="112" alt="Vulcan sunset logo">

# Vulcan

**A full launcher in half a megabyte.**<br>
Grids, gestures, icon packs, widgets and smart search, with no libraries and no internet access.

### 0.5 MB download · 0 third-party libraries · 0 network permissions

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

- **Your layout:** grids up to 12×12, up to 9 pages with transition effects, widgets you can resize, stack or overlap, a dock with pages of its own that you can hide, and a layout lock.
- **App drawer:** a vertical grid, a list or horizontal pages, with search, tabs, folders, favourites, a frequently used row and hidden apps.
- **Smarter search:** forgives typos, matches initials, finds shortcuts, settings and contacts, does sums and unit conversions, sets timers and alarms.
- **Gestures:** swipe, double-tap, pinch, or swipe and rotate with two fingers to open apps, shortcuts, notifications, the flashlight or the screen lock.
- **Your look:** icon packs, themed icons, shapes, custom icons and labels, folder previews, app launch animations, night mode on a schedule.
- **Notification badges:** dots, counts or the notification's own picture on app icons.
- **Now page:** date, music, upcoming events, favourite contacts and cards of your own.
- **Import and backups:** bring your home screen, app drawer, gestures and icon shape across from Nova, Lawnchair or Octopi, and back up or share your whole setup.
- **Private by design:** no internet permission, no ads, no analytics. [What each permission is for](docs/PERMISSIONS.md).

## Vulcan performance

Measured against Nova, Lawnchair and Octopi on a Galaxy S23. Shorter bars are better. Method and versions are in [docs/benchmark.html](docs/benchmark.html).

### Cold start

<img src="docs/screenshots/benchmark-0.png" alt="Cold start, median of 5 runs: Vulcan 144 ms, Octopi 157 ms, Lawnchair 467 ms, Nova 565 ms">

### Memory on the home screen

<img src="docs/screenshots/benchmark-1.png" alt="Memory on the home screen, idle: Vulcan 69 MB, Lawnchair 144 MB, Nova 308 MB, Octopi 376 MB">

### Memory with the drawer open

<img src="docs/screenshots/benchmark-2.png" alt="Memory with the app drawer open: Vulcan 122 MB, Lawnchair 173 MB, Octopi 236 MB, Nova 378 MB">

### Drawer scroll jank

<img src="docs/screenshots/benchmark-3.png" alt="Janky frames while scrolling the app drawer: Vulcan 1.5%, Nova 2.1%, Lawnchair 2.4%, Octopi 4.0%">

## Install

Get it from [F-Droid](https://f-droid.org/packages/dev.vulcanlauncher/), [Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/krishnanunnir/vulcan-launcher) or as an [APK](https://github.com/krishnanunnir/vulcan-launcher/releases/latest/download/vulcan-launcher.apk) (Android 8+), then press **Home** and pick **Vulcan → Always**. Coming from another launcher? See the [guide](docs/GUIDE.md#coming-from-another-launcher).

## Learn more

- [Guide](docs/GUIDE.md): install options, importing from another launcher, sharing a style, AI-assisted layouts, what Vulcan won't do
- [Privacy and permissions](docs/PERMISSIONS.md)
- [Building from source](docs/BUILDING.md) and [architecture](docs/ARCHITECTURE.md)
- [Translating](docs/TRANSLATING.md)
- [Discord](https://discord.gg/SH4R7ERCVK): quick questions, help and home screen setups (bugs and ideas stay on GitHub)

## License

[MIT](LICENSE).
