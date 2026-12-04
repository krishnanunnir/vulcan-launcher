# CLAUDE.md

A from-scratch Android launcher aiming at Nova Launcher feature parity with **no network access**.

`tools/check.sh` is the one command before a commit (formatting, unit tests, debug build). The tests hold every rule a test can (`RulesTest`, `LooksTest`, `StringsTest`): when one fails, fix the change, not the test. Gradle needs the Claude Code sandbox disabled to fetch dependencies. Don't run the Maestro flows (`flows/`) unless asked, and then only the ones the change touches.

What the tests can't catch:

- **Never copy code, resources or assets from Nova Launcher.** `docs/nova-reference.md` is a feature list only.
- A new permission or runtime dependency needs the owner's yes first. Prefer a permission the user turns on (accessibility, notification listener) over one granted silently.
- **A new setting must earn its place.** First ask whether a better default, or one more value on an existing setting, would do; a new one should replace or merge an old one. Raise `SETTINGS_BUDGET` only when the user explicitly says yes, and say so in the commit message. Place it where Nova 8.9.4 puts the same option, next to the settings it relates to, not in whichever section is nearest or has room.
- A feature's own state goes in a small class next to the feature (`Depth`, `Glance`, `Badges`), not in a new `MainActivity` field.
- Anything shown over home is an `Overlay` (`showOverlay`/`closeOverlay`); don't keep your own "is open" field.
- Anything that changes home from outside a touch (HOME, BACK, a rebuild, a broadcast) calls `cutTouch()` first. A new gesture is a new claimant in `HomeTouch`, never a flag.
- User-facing text goes in `res/values/strings.xml`, never a Kotlin literal.
- Pure logic goes in top-level functions with a JUnit test; mark a deliberate shortcut with a `// ponytail:` comment naming its limit and upgrade path.
- A user-visible feature updates the README, docs/GUIDE.md or docs/PERMISSIONS.md when it changes them.

Read `docs/ARCHITECTURE.md` before changing structure. Release, performance and stress steps are in `docs/BUILDING.md` and the headers of the scripts in `tools/`.
