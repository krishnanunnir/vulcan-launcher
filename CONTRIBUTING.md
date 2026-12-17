# Contributing to Vulcan

Thanks for helping. Most help comes as bug reports, ideas and translations, and all three matter as much as code.

## Report a bug

[Open a bug report](https://github.com/krishnanunnir/vulcan-launcher/issues/new?template=bug_report.yml). Include:

- your Vulcan version (Settings, at the top) and where you got it (F-Droid, Obtainium, APK)
- your phone and Android version
- the steps that make it happen, and what you expected instead
- a screen recording, if you can. It is often the fastest way to a fix.

## Ask for a feature

[Open a feature request](https://github.com/krishnanunnir/vulcan-launcher/issues/new?template=feature_request.yml). Vulcan aims to match Nova Launcher while staying small, so first check [what Vulcan won't do](docs/GUIDE.md). One idea per issue is easier to track than a list.

## Translate

See [docs/TRANSLATING.md](docs/TRANSLATING.md). Open one pull request per language against `main`, titled like `[Update] German for Vulcan v0.37`. You don't need to translate everything: a missing string shows in English.

## Contribute code

Open an issue first for anything bigger than a small fix, so we can agree on the approach before you spend time on it.

**Ground rules.** Vulcan has no `INTERNET` permission, no third-party libraries and no WebView, and the APK stays small. Pull requests that add networking, analytics, ads, a library or a large asset won't be merged. A new permission needs a line in [docs/PERMISSIONS.md](docs/PERMISSIONS.md) saying why.

**Build and check.** You need JDK 21 and the Android SDK; see [docs/BUILDING.md](docs/BUILDING.md). Before you open a pull request, run:

```sh
tools/check.sh
```

It formats the code, runs the unit tests and builds the app. There is no CI, so this is the check. Read [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) before structural changes.

**Which branch.** Fixes go to the open `release/X.Y.Z` branch (the next minor release), features to the open `release/X.Y` branch (the next major release). If only one release branch is open, use that one. Translations and docs go to `main`.

**Commit messages.** Say what changed for the user, and link the issue with `For #123` rather than `Fixes #123`. Issues are closed by hand once the fix ships.

## How issues are labelled

| Label | Meaning |
|---|---|
| `needs triage` | Not looked at yet |
| `needs info` | Waiting on the reporter for steps, device, version or a recording |
| `confirmed` | Reproduced or accepted, not fixed yet |
| `pending release` | Fixed on a release branch, coming in the next version |
| `awaiting confirmation` | Shipped. Please try it and say whether it works, then the issue is closed |
| `partly done` | Some of the issue has shipped, the rest is still open |
| `can't reproduce` | Couldn't make it happen; more details may reopen it |
| `already possible` | Vulcan already does this (the comment says where) |

## License

By contributing you agree that your work is released under the [MIT License](LICENSE).
