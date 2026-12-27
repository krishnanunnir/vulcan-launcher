# Vulcan Settings Patterns

Reference catalogue of UI control patterns for Vulcan's Settings (`SettingsUi.kt` and `settings/*`). Every pattern follows [`DESIGN.md`](../DESIGN.md) and [`CLAUDE.md`](../CLAUDE.md): plain Android Views drawn in Kotlin, zero runtime dependencies, zero bundled raster image assets, Appliance Light & Night tokens, and 7-locale safety (including longer German & Russian labels).

> **Interactive visual showcase:** [`output/vulcan-setting-patterns.html`](../../output/vulcan-setting-patterns.html) (local preview).

---

## Core Design Rules (from `DESIGN.md`)

Every pattern below must obey these invariants:

1. **Raised or Recessed:** Every panel is either a raised face (`1 dp` top-lit rim, `2 dp` rest / `8 dp` lift) or a recessed well. No decorative gradients or Material You tonal selection pills.
2. **One Signal:** Signal orange (`#E8721C` / custom accent) marks the single live control or active indicator dot — never small body text on a light surface (fails WCAG AA).
3. **Ink Not Accent:** Dialog/sheet actions (`Cancel`, `Done`, `OK`), section legends, and carets stay in legend ink. Switch green marks checked/on states only.
4. **One Color Sheet:** Every color setting opens the shared `ColorEditor` sheet (`settings/ColorEditor.kt`). Do not build a second color picker or duplicate swatch strip that bypasses it.
5. **Bottom Sheets for Pickers, Centered Dialogs for Confirms:** Pickers, visual editors, and clubbed forms slide up from the bottom edge in thumb reach (wrapped in a `ScrollView` for landscape & large font scale). Confirmations and destructive warnings stay centered.
6. **Vector / `Canvas` Visuals Only:** All thumbnails, option diagrams, and live previews are drawn with lightweight custom `View` / `Canvas` code (following `PaddingPreview`, `partSample`, `shapeSample`, and `badgeSample`) — sharp at every DPI, reactive to Light/Night + live state, and only a few KB of bytecode.
7. **Search & Localization Safety:**
   - Every setting inside a composite/clubbed sheet must still resolve via Settings search (map member key → parent row token in `SECTIONS`).
   - Horizontal segmented controls are limited to **2–3 short words**. Use wrapping chips, visual cards, or a visual radio list for 4+ options (`#85`).
   - **Never stack two pill bars on one sheet:** If a composite sheet uses a 2-tab switcher (`Grid | Padding`, `Size | Font & color`, `Layout | Background`, `Style | Layout`), render the tab bar as a recessed well + raised key (`sheetTabs`) and use visual cards, switches, or steppers inside it.
   - **Never resize a tabbed sheet when switching tabs:** Always place tab pages inside `sheetTabDeck(...)` (`FrameLayout` with `measureAllChildren = true`) so the sheet height stays locked to the tallest tab and never jumps under the user's finger.
   - Inactive dependent rows stay readable using AA-muted secondary text explaining *why* they don't apply (never `alpha = 0.5f` on clickable rows).

## Settings Design Language

The rules a new setting follows so it looks and reads like the rest without a design pass. Each names the helper that already does it; reuse the helper rather than redrawing the look.

1. **One selected look (The Latched Key Rule, DESIGN.md).** A picked text chip is latched: filled with legend ink (`tabFill()`), label in `onColor`. Unpicked is a plain `outline` stroke. The segmented control latches the same way. Picture cards show the choice with a `2 dp` legend-ink rim (`visualCardGrid`). Never mark a selection with switch green, signal orange, a grey well or a ✓ under a card. Helpers: `chipFace` / `chipInk`, `wrappingChipsRow`, `visualCardGrid`.
2. **Several-of rows** pass `picked` to `wrappingChipsRow`: each chip carries its ✓, invisible until picked, so the row never reflows under the finger, and TalkBack reads the plain label.
3. **Unavailable, two ways.** One option that can't be picked right now: a fainter outline and secondary ink (`disabled = setOf(i)`), with the reason in the row's footer. A whole row that doesn't apply: the same faint look, `enabled = false`, and a reason line. Never a grey well, never `alpha`.
4. **Fold, don't grey, a dead block.** When a master style is off and three or more controls under it do nothing (Badges), fold them away behind one line saying what turns them on, and add their keys to `FOCUS_FALLBACK` (`Looks.kt`) so search lands on the master row. One or two dependent controls stay, muted, with their reason.
5. **Follow-home sizes** use `sameAsHomeSlider`: a chip row named by the setting (Off where labels can be hidden, Same as home screen, Own size), with the slider only for Own size. No slider stop may mean "off" or "follow home".
6. **Thumbnails tell rows apart.** Two rows on one page never share a picture: draw what the row changes (Dock Background draws the bar alone, Popup actions the action tiles). A dark wallpaper tile means "how it looks on home"; a light tile is a diagram. "None" or "Off" is drawn as what you'd then see (icons on bare wallpaper, a still icon), never as an empty box.
7. **Names say what they do.** A setting's title names the thing and where it is ("Swipe-up arrow above the dock"); option names are parallel and short ("All at top" / "Tabs at bottom" / "All at bottom"). When options differ in where things go or how they look, draw each as a picture card (`visualCardGrid`) and put the picked option's full sentence in one line under the cards (Tabs & list position), never a sentence for a name. An option that follows something else says what it gives right now on its card ("From the theme · Big clock now"), never a rule naming a theme. "From the theme" is the one name for anything that follows the theme.
8. **Sections earn their place.** Put a setting in the section where it reads naturally on the page; don't open a one-row section for it.
9. **A sheet fits one screen.** If a sheet's controls scroll past the buttons on a phone, split it into two rows that share the preview (App drawer's Grid and Icons & labels both come from `drawerGridIconsRow(icons)`), and use the same row names the other pages use.
   - **Long option lists:** past about eight picture options, use a three-wide `visualCardGrid` instead of a `visualRadioList` (Transition effect's thirteen effects).
   - **Two groups of controls:** split them with `sheetTabs` under one shared preview (Home search bar: Position & shape · Logo & buttons).
   - **Colours:** the `ColorEditor` shows colour families, then the shades of the picked family, never every tone at once.
10. **A row that opens a page ends in ›** (`pageArrow()`), so it reads apart from rows that open a sheet (Dock, Tabs, Drawer folders, Custom colors).

---

## Pattern Catalogue (15 Building Blocks)

### Group A · Direct Inline Controls *(1 gesture on the parent page)*

| # | Pattern | Control Type | Best Used For | Avoid When | Vulcan Examples |
|---|---|---|---|---|---|
| **01** | **Toggle Switch Row** | On/off switch | Independent boolean behaviors | Setting gates 3+ complex visuals | `infiniteScroll`, `lockLayout`, `fastScroll`, `autoAdd`, `frequent`, `folderSwipe` |
| **02** | **Inline Slider Row** | Continuous range | Single numeric setting with self-evident units | Value needs a live preview to understand | `drawerAlpha`, `iconSize` (when standalone) |
| **03** | **Tactile Stepper Pill** (`− 3 +`) | Small integer | Exact low-range counts (`1–7`) where sliders feel loose | Range has >8 steps or needs a preview | `pages`, `defaultPage`, `dockPages`, `labelLines` |
| **04** | **Segmented Control (2–3)** | 2–3 mutually exclusive pills | 2–3 short options (`<= 10` chars each in DE/RU) | 4+ options or multi-word labels (`#85`) | `orientation` (Portrait / Auto / Landscape), `folderScroll` (Vertical / Horizontal pages) |
| **05** | **Wrapping Choice Chips** | Wrapping multi-row chips | 4–6 text choices without needing a modal | Choices are purely visual (use cards/visuals instead) | `drawerSort`, `webSearch`, `wallpaperScroll` |
| **06** | **Inline Visual Card Strip** | 3–5 illustrated selectable cards | Purely visual style choices picked in 1 tap right on the page | Page already has >6 rows or labels exceed 2 words | `folderPreview` (Grid / Stack / Fan), `drawerStyle` (if inline) |

---

### Group B · Sheets, Accordions & Rich Visual Containers

| # | Pattern | Control Type | Best Used For | Avoid When | Vulcan Examples |
|---|---|---|---|---|---|
| **07** | **Expandable Accordion Row** | Master toggle unfolding 2–3 child rows | One toggle gating a few simple sub-settings; keeps parent short when OFF | Children are hidden from Settings search unless expanded on focus | `labels` → size / lines / shadow; `nightMode` → start / end |
| **08** | **Visual Picker Bottom Sheet** | Live in-context preview + visual options | Single visual setting with 4–6 options where context matters | Setting is purely behavioral/non-visual | `indicator` (home bottom preview + tap-to-step pages), `shape`, `badges` |
| **09** | **Clubbed Composite Bottom Sheet** | Shared live preview + 2–5 coupled controls (+ optional 2-tab switcher) | Tightly coupled settings affecting the same visual part; stages destructive reflows behind `Cancel`/`OK` | Unrelated settings forced together without a shared preview | `Grid & padding` (`cols+rows+subgrid+pageMargin`), `Status bar`, `Widget frame`, `Dock background`, `Home search bar`, `Folder icon`, `Folder window`, `Icons & labels` |
| **10** | **2-Up Bento Specimen Cards** | Side-by-side illustrated cards on parent page | Contrasting visual pairs that should be unmistakable on arrival | More than 4 cards on one page (causes excessive vertical scroll) | `Folder icon` (Closed) beside `Folder window` (Open); `Status bar` beside `Widget frame` |
| **11** | **Color Row → Shared Color Sheet** | Trailing live swatch chip (or inline preset dots + wheel) → `ColorEditor` | Every color setting (obeys **The One Sheet Rule**) | Never build a standalone second color picker | `accent`, `dockColor`, `folderColor`, `searchColor`, `labelColor`, `badgeColor` |
| **12** | **Subpage Link & Undo Action** | Tonal icon-well row (no iOS chevrons) / destructive row + Undo snackbar or confirm dialog | Full-screen CRUD editors; irreversible resets (`Reset all colors`, `Restore from file`) | Flat 3–6 row groups (use a Bottom Sheet instead of depth-2 subpages) | `Dock`, `Tabs`, `Drawer folders`, `Hidden apps`, `Colors`, `Reset all colors` (with `snackbar(..., onUndo)`) |

---

### Group C · Normal Rows Enhanced with Visual Options

Keeps parent pages calm, scannable, and localization-safe while still giving every visual setting a picture.

| # | Pattern | Control Type | Best Used For | Avoid When | Vulcan Examples |
|---|---|---|---|---|---|
| **13** | **Normal Row + Live Thumbnail** | Standard `Title` + `Subtitle` row + trailing `44×34 dp` live `Canvas` thumbnail | Parent-page entry row for any Visual Picker (#08) or Clubbed Sheet (#09) | Pure behavior toggles (don't add decorative icons) | `Grid & padding`, `Icons & labels`, `Page indicator`, `Widget frame`, `Status bar`, `Drawer style`, `Drawer search`, `Folder icon`, `Folder window`, `Dock background`, `Home search bar` |
| **14** | **Normal Option List + Visuals** | Standard vertical radio list (sheet/dialog) where each row carries a drawn diagram on the right | 4–6 visual choices that also benefit from a short 1-line subtitle or have long German/Russian names | Only 2–3 choices with tiny labels | `scrollEffect` (Simple / Card stack / Cube / Depth), `indicator`, `shape`, `badges`, `drawerStyle` |
| **15** | **Compact Visual Value Pill** | Trailing pill combining a tiny `16 dp` graphic + active label (`[▢ Squircle]`, `[● Count]`) | Dense parent rows where a `44×34 dp` thumbnail box feels too heavy | Complex multi-element schematics (use #13 instead) | `shape`, `badges`, `folderBg` |

---

## Quick Decision Guide: Picking a Pattern for Any Setting

1. **Is it a standalone on/off behavior?** → **#01 Toggle Switch Row** on the parent page.
2. **Is it a color?** → **#11 Color Row → shared `ColorEditor` sheet**.
3. **Is it a full CRUD list / multi-item manager?** → **#12 Tonal Icon-Well Subpage** (`Tabs`, `Drawer folders`, `Hidden apps`, `Colors`).
4. **Is it a single non-visual choice or number?**
   - Small exact integer (`1–7`) → **#03 Stepper Pill**
   - Continuous slider (`10–100%`) → **#02 Inline Slider**
   - 2–3 short words → **#04 Segmented Control**
   - 4–6 text choices → **#05 Wrapping Choice Chips** (or **#14** if a diagram helps explain it)
5. **Is it visual or spatial?**
   - **On the parent page:** use **#13 Normal Row + Live Thumbnail** (or **#10 2-Up Bento Specimen Cards** for a flagship pair like `Folder icon` vs. `Folder window`, or **#15 Compact Pill** for simple icon/shape tokens).
   - **On tap:**
     - One visual choice → **#08 Visual Picker Bottom Sheet** (with **#14 Visual Radio List** if labels need descriptions/room for DE/RU).
     - 2–5 co-dependent visual choices → **#09 Clubbed Composite Bottom Sheet** with a shared live `Canvas` preview.
6. **Is it destructive?** → Confirm dialog (for file restore / factory reset) or immediate **Undo snackbar** (`Reset all colors`, **#12**).

---

## Implementation Notes for `vulcan-launcher`

- **Single source of truth (`SECTIONS`):** Clubbed sheets use joined tokens (e.g. `"cols+rows+subgrid+pageMargin"`) so `SettingsUi.kt`, `LooksTest.sectionsCoverEverySetting`, and Settings search-to-focus stay in sync without duplicating key lists.
- **Section row cap:** Every section stays `<= 8` rows (`LooksTest.MAX_SECTION_ROWS`).
- **Accessibility floor:** Touch targets `>= 48 dp`, section legends marked `isAccessibilityHeading = true` (API 28+), page/sheet max width `640 dp` (`DESIGN.md`), and all text `>= 4.5:1` contrast in both Light and Night.
