#!/usr/bin/env python3
"""Generate docs/changelog.html from fastlane changelogs and git release tags."""

from html import escape
from pathlib import Path
import json
import re
import subprocess

ROOT = Path(__file__).resolve().parent.parent
CHANGELOG_DIR = ROOT / "fastlane/metadata/android/en-US/changelogs"
OUT = ROOT / "docs/changelog.html"
FEED_OUT = ROOT / "docs/feed.xml"


def load_releases():
    tags = subprocess.check_output(
        ["git", "-C", str(ROOT), "tag", "--sort=-creatordate", "--format=%(refname:short) %(creatordate:short)"],
        text=True,
    ).strip().splitlines()

    by_code = {}
    for line in tags:
        parts = line.split()
        if len(parts) != 2:
            continue
        tag, date = parts
        try:
            gradle = subprocess.check_output(
                ["git", "-C", str(ROOT), "show", f"{tag}:app/build.gradle.kts"],
                text=True,
                stderr=subprocess.DEVNULL,
            )
        except subprocess.CalledProcessError:
            continue
        vc = re.search(r"versionCode\s*=\s*(\d+)", gradle)
        vn = re.search(r'versionName\s*=\s*"([^"]+)"', gradle)
        if not vc or not vn:
            continue
        code = int(vc.group(1))
        if code not in by_code:
            by_code[code] = {"code": code, "tag": tag, "version": vn.group(1), "date": date}

    releases = []
    for txt in sorted(CHANGELOG_DIR.glob("*.txt"), key=lambda p: int(p.stem), reverse=True):
        code = int(txt.stem)
        meta = by_code.get(code)
        if not meta:
            continue
        raw_lines = [ln.strip() for ln in txt.read_text(encoding="utf-8").splitlines() if ln.strip()]
        bullets = [re.sub(r"^[-*•]\s*", "", ln) for ln in raw_lines]
        if bullets:
            releases.append({**meta, "bullets": bullets})
    return releases


def main():
    releases = load_releases()
    latest = releases[0]

    jsonld = {
        "@context": "https://schema.org",
        "@graph": [
            {
                "@type": "WebPage",
                "@id": "https://vulcanlauncher.dev/changelog#webpage",
                "url": "https://vulcanlauncher.dev/changelog",
                "name": "Vulcan Changelog — Release Notes & Version History",
                "dateModified": latest["date"],
                "inLanguage": "en",
                "isPartOf": {"@id": "https://vulcanlauncher.dev/#website"},
                "breadcrumb": {"@id": "https://vulcanlauncher.dev/changelog#breadcrumb"},
                "mainEntity": {"@id": "https://vulcanlauncher.dev/changelog#list"},
            },
            {
                "@type": "ItemList",
                "@id": "https://vulcanlauncher.dev/changelog#list",
                "name": "Vulcan Releases",
                "numberOfItems": len(releases),
                "itemListElement": [
                    {
                        "@type": "ListItem",
                        "position": idx + 1,
                        "name": f"Vulcan {r['version']} ({r['date']})",
                        "url": f"https://vulcanlauncher.dev/changelog#{r['tag']}",
                    }
                    for idx, r in enumerate(releases[:15])
                ],
            },
            {
                "@type": "BreadcrumbList",
                "@id": "https://vulcanlauncher.dev/changelog#breadcrumb",
                "itemListElement": [
                    {"@type": "ListItem", "position": 1, "name": "Home", "item": "https://vulcanlauncher.dev/"},
                    {"@type": "ListItem", "position": 2, "name": "Changelog", "item": "https://vulcanlauncher.dev/changelog"},
                ],
            },
        ],
    }

    cards = []
    for r in releases:
        items_html = "\n".join(f"          <li>{escape(b)}</li>" for b in r["bullets"])
        cards.append(
            f"""      <article class="card" id="{escape(r['tag'])}" style="margin-bottom:18px;">
        <div style="display:flex;flex-wrap:wrap;justify-content:space-between;align-items:baseline;gap:8px 16px;margin-bottom:10px;">
          <h2 style="font-size:24px;margin:0;">Vulcan {escape(r['version'])}</h2>
          <span style="font-size:14px;color:var(--ink-2);font-variant-numeric:tabular-nums;"><time datetime="{escape(r['date'])}">{escape(r['date'])}</time> · <a href="https://github.com/krishnanunnir/vulcan-launcher/releases/tag/{escape(r['tag'])}">GitHub release</a></span>
        </div>
        <ul style="margin:0;padding-left:20px;color:var(--ink-2);display:grid;gap:6px;">
{items_html}
        </ul>
      </article>"""
        )

    html = f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Vulcan Changelog — Release Notes &amp; Version History</title>
<meta name="description" content="Release history for Vulcan open-source Android launcher (latest: v{escape(latest['version'])}, {escape(latest['date'])}). Every feature, speed improvement, and fix.">
<meta name="robots" content="index, follow, max-image-preview:large">
<link rel="canonical" href="https://vulcanlauncher.dev/changelog">
<meta property="og:site_name" content="Vulcan">
<meta property="og:title" content="Vulcan Changelog — Release Notes &amp; Version History">
<meta property="og:description" content="Complete release notes for Vulcan open-source Android launcher, generated from release changelogs (latest: v{escape(latest['version'])}).">
<meta property="og:type" content="website">
<meta property="og:url" content="https://vulcanlauncher.dev/changelog">
<meta property="og:image" content="https://vulcanlauncher.dev/og-card.png">
<meta property="og:image:type" content="image/png">
<meta property="og:image:width" content="1200">
<meta property="og:image:height" content="630">
<meta property="og:image:alt" content="Vulcan Android launcher release notes and version history">
<meta name="twitter:card" content="summary_large_image">
<meta name="twitter:title" content="Vulcan Changelog — Release Notes &amp; Version History">
<meta name="twitter:description" content="Release history for Vulcan open-source Android launcher, latest v{escape(latest['version'])} ({escape(latest['date'])}).">
<meta name="twitter:image" content="https://vulcanlauncher.dev/og-card.png">
<link rel="icon" href="favicon.ico" sizes="16x16 32x32 48x48">
<link rel="icon" href="icon.svg" type="image/svg+xml">
<link rel="apple-touch-icon" href="apple-touch-icon.png" sizes="180x180">
<meta name="theme-color" content="#FFFFFF">
<link rel="preload" as="font" href="fonts/figtree-latin.woff2" type="font/woff2" crossorigin>
<link rel="alternate" type="application/atom+xml" title="Vulcan Releases" href="feed.xml">
<link rel="stylesheet" href="site.css?v=3">
<script type="application/ld+json">
{json.dumps(jsonld, indent=2)}
</script>
</head>
<body>
<div class="wrap">
  <header class="top">
    <a class="brand" href="./"><img src="icon.svg" width="30" height="30" alt="">Vulcan</a>
    <nav class="main-nav" aria-label="Primary">
      <a href="nova-alternative">Vs Nova</a>
      <a href="migrate">Migrate</a>
      <a href="guide">Guide</a>
      <a href="permissions">Permissions</a>
      <a href="design/">Designer</a>
      <a href="download">Download</a>
    </nav>
  </header>
  <nav class="crumb" aria-label="Breadcrumb">
    <ol>
      <li><a href="./">Home</a></li>
      <li aria-current="page">Changelog</li>
    </ol>
  </nav>
</div>

<main>
  <div class="wrap page-hero">
    <p class="kicker">Release history · {len(releases)} versions</p>
    <h1>Vulcan changelog.</h1>
    <p class="lede">Every feature, performance improvement, translation, and bug fix shipped in Vulcan — generated directly from the release changelogs.</p>
    <div class="actions">
      <a class="pill go" href="download">Download v{escape(latest['version'])}</a>
    </div>
    <p class="meta-line">Latest release: <strong>v{escape(latest['version'])}</strong> on <time datetime="{escape(latest['date'])}">{escape(latest['date'])}</time>.</p>
  </div>

  <section class="well">
    <div class="wrap prose">
{chr(10).join(cards)}
    </div>
  </section>

  <section>
    <div class="wrap">
      <h2>Keep reading</h2>
      <div class="related-grid">
        <a class="related-card" href="download">
          <b>Download &amp; verify APK</b>
          <span>Install v{escape(latest['version'])} via F-Droid, Obtainium, or GitHub Releases.</span>
        </a>
        <a class="related-card" href="guide">
          <b>Complete feature guide</b>
          <span>Explore smart search, gestures, widget stacking, and AI-assisted JSON backups.</span>
        </a>
      </div>
    </div>
  </section>
</main>

<footer class="site-footer">
  <div class="wrap">
    <div class="footer-grid">
      <div class="footer-col">
        <h3>Vulcan</h3>
        <p style="margin:0;max-width:34ch;">Open-source Android home screen under 1&nbsp;MB. Zero third-party libraries, zero network permissions, MIT license.</p>
      </div>
      <div class="footer-col">
        <h3>Nova &amp; Guides</h3>
        <ul>
          <li><a href="nova-alternative">Vulcan vs Nova Launcher</a></li>
          <li><a href="nova-launcher-privacy">Nova 8.9.4 privacy analysis</a></li>
          <li><a href="migrate">Import from Nova, Lawnchair &amp; Octopi</a></li>
          <li><a href="degoogled-android-launcher">De-Googled Android launcher</a></li>
          <li><a href="guide">Complete feature guide</a></li>
        </ul>
      </div>
      <div class="footer-col">
        <h3>Privacy &amp; Tools</h3>
        <ul>
          <li><a href="permissions">Permissions explained</a></li>
          <li><a href="privacy">Privacy policy</a></li>
          <li><a href="design/">Vulcan Designer</a></li>
          <li><a href="wallpapers">Free Android wallpapers</a></li>
          <li><a href="https://addon.vulcanlauncher.dev/">Offline Cards gallery</a></li>
          <li><a href="https://alloy.vulcanlauncher.dev/">Alloy native widgets</a></li>
        </ul>
      </div>
      <div class="footer-col">
        <h3>Download &amp; Source</h3>
        <ul>
          <li><a href="download">Download &amp; APK verification</a></li>
          <li><a href="changelog">Release changelog</a></li>
          <li><a href="feed.xml">Atom release feed</a></li>
          <li><a href="https://github.com/krishnanunnir/vulcan-launcher">Source on GitHub</a></li>
          <li><a href="https://f-droid.org/packages/dev.vulcanlauncher/">F-Droid package</a></li>
          <li><a href="https://discord.gg/SH4R7ERCVK">Discord</a></li>
        </ul>
      </div>
    </div>
    <div class="footer-bottom">
      <span>Vulcan · MIT license. Not affiliated with Nova Launcher.</span>
      <span><a href="./">Home</a> · <a href="privacy">Privacy policy</a> · <a href="changelog">Changelog</a> · <a href="sitemap.xml">Sitemap</a></span>
    </div>
  </div>
</footer>
</body>
</html>
"""
    OUT.write_text(html, encoding="utf-8")

    feed_entries = []
    for r in releases[:20]:
        summary_html = "<ul>" + "".join(f"<li>{escape(b)}</li>" for b in r["bullets"]) + "</ul>"
        feed_entries.append(
            f"""  <entry>
    <title>Vulcan {escape(r['version'])}</title>
    <id>https://vulcanlauncher.dev/changelog#{escape(r['tag'])}</id>
    <link href="https://vulcanlauncher.dev/changelog#{escape(r['tag'])}"/>
    <updated>{escape(r['date'])}T00:00:00Z</updated>
    <content type="html">{escape(summary_html)}</content>
  </entry>"""
        )
    feed_xml = f"""<?xml version="1.0" encoding="utf-8"?>
<feed xmlns="http://www.w3.org/2005/Atom">
  <title>Vulcan Launcher Releases</title>
  <subtitle>Release notes for Vulcan, an offline open-source Android launcher under 1 MB.</subtitle>
  <id>https://vulcanlauncher.dev/feed.xml</id>
  <link href="https://vulcanlauncher.dev/feed.xml" rel="self" type="application/atom+xml"/>
  <link href="https://vulcanlauncher.dev/changelog" rel="alternate" type="text/html"/>
  <updated>{escape(latest['date'])}T00:00:00Z</updated>
  <author>
    <name>Krishnanunni R</name>
    <uri>https://github.com/krishnanunnir</uri>
  </author>
{chr(10).join(feed_entries)}
</feed>
"""
    FEED_OUT.write_text(feed_xml, encoding="utf-8")
    print(f"ok: generated {OUT.relative_to(ROOT)} ({len(releases)} releases, latest v{latest['version']} on {latest['date']})")


if __name__ == "__main__":
    main()
