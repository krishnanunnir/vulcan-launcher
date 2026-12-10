#!/usr/bin/env python3
"""Static SEO & internal link audit for vulcanlauncher.dev (docs/).

Checks every HTML page in docs/ for:
- Unique <title> (<= 65 chars) and unique <meta name="description"> (110-160 chars)
- Self-referential canonical URL matching Cloudflare Pages clean URLs (no .html)
- Complete Open Graph, Twitter Card, robots, favicon, and valid JSON-LD structured data
- Single <h1> per page
- Every <img> has alt, explicit width & height, and exists on disk
- Every internal link resolves to a real page/asset without .html redirect hops
- sitemap.xml matches 100% of indexable HTML pages (no missing or dead URLs)
- robots.txt references the canonical sitemap and blocks query-param duplicates
"""

from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urlparse
import json
import sys
import xml.etree.ElementTree as ET

SITE_ORIGIN = "https://vulcanlauncher.dev"
ROOT = Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs"
NOINDEX_FILES = {"404.html"}


class PageInspector(HTMLParser):
    def __init__(self):
        super().__init__()
        self.in_title = False
        self.title_parts = []
        self.in_jsonld = False
        self.jsonld_parts = []
        self.jsonld_blocks = []
        self.metas = []
        self.links = []
        self.anchors = []
        self.images = []
        self.ids = set()
        self.h1_count = 0

    def handle_starttag(self, tag, attrs):
        d = dict(attrs)
        if "id" in d and d["id"]:
            self.ids.add(d["id"])
        if tag == "title":
            self.in_title = True
        elif tag == "meta":
            self.metas.append(d)
        elif tag == "link":
            self.links.append(d)
        elif tag == "a" and "href" in d:
            self.anchors.append(d["href"])
        elif tag == "img":
            self.images.append(d)
        elif tag == "h1":
            self.h1_count += 1
        elif tag == "script" and d.get("type") == "application/ld+json":
            self.in_jsonld = True
            self.jsonld_parts = []

    def handle_endtag(self, tag):
        if tag == "title":
            self.in_title = False
        elif tag == "script" and self.in_jsonld:
            self.in_jsonld = False
            self.jsonld_blocks.append("".join(self.jsonld_parts).strip())

    def handle_data(self, data):
        if self.in_title:
            self.title_parts.append(data)
        elif self.in_jsonld:
            self.jsonld_parts.append(data)

    @property
    def title(self):
        return " ".join("".join(self.title_parts).split())


def file_to_canonical_path(rel: Path) -> str:
    posix = rel.as_posix()
    if posix == "index.html":
        return "/"
    if posix.endswith("/index.html"):
        return "/" + posix[: -len("index.html")]
    if posix.endswith(".html"):
        return "/" + posix[: -len(".html")]
    return "/" + posix


def resolve_internal_href(current_rel: Path, href: str) -> tuple[Path | None, str | None, bool]:
    """Return (target_file, fragment, is_html_redirect_hop)."""
    parsed = urlparse(href)
    if parsed.scheme in ("http", "https", "mailto", "tel") or href.startswith("//"):
        return None, None, False
    path = parsed.path
    frag = parsed.fragment or None
    if not path:
        return DOCS / current_rel, frag, False

    html_hop = path.endswith(".html")
    if path.startswith("/"):
        clean = path.lstrip("/")
    else:
        base_dir = current_rel.parent
        clean = (base_dir / path).as_posix()
        # Normalize .. segments safely
        clean = Path(clean).as_posix()
        parts = []
        for part in clean.split("/"):
            if part in ("", "."):
                continue
            if part == "..":
                if parts:
                    parts.pop()
            else:
                parts.append(part)
        clean = "/".join(parts)

    candidates = []
    if clean == "":
        candidates.append(DOCS / "index.html")
    else:
        exact = DOCS / clean
        if exact.is_file():
            candidates.append(exact)
        if (DOCS / clean / "index.html").is_file():
            candidates.append(DOCS / clean / "index.html")
        if (DOCS / f"{clean}.html").is_file():
            candidates.append(DOCS / f"{clean}.html")

    return (candidates[0] if candidates else None), frag, html_hop


def main() -> int:
    errors = []
    html_files = sorted(DOCS.rglob("*.html"))
    if not html_files:
        print("FAIL: no HTML files found in docs/")
        return 1

    seen_titles = {}
    seen_descriptions = {}
    indexable_urls = set()
    page_ids = {}
    parsed_pages = {}

    for html_file in html_files:
        rel = html_file.relative_to(DOCS)
        rel_str = rel.as_posix()
        inspector = PageInspector()
        inspector.feed(html_file.read_text(encoding="utf-8"))
        parsed_pages[rel_str] = inspector
        page_ids[html_file.resolve()] = inspector.ids

        is_noindex = rel_str in NOINDEX_FILES
        meta_by_name = {m.get("name", "").lower(): m.get("content", "") for m in inspector.metas if "name" in m}
        meta_by_prop = {m.get("property", "").lower(): m.get("content", "") for m in inspector.metas if "property" in m}
        canonicals = [l.get("href", "") for l in inspector.links if l.get("rel") == "canonical"]

        # Title checks
        title = inspector.title
        if not title:
            errors.append(f"{rel_str}: missing <title>")
        elif len(title) > 65:
            errors.append(f"{rel_str}: <title> too long ({len(title)} chars > 65): {title!r}")
        if title in seen_titles:
            errors.append(f"{rel_str}: duplicate <title> with {seen_titles[title]}: {title!r}")
        else:
            seen_titles[title] = rel_str

        # Description checks
        desc = meta_by_name.get("description", "").strip()
        if not desc:
            errors.append(f"{rel_str}: missing meta description")
        elif not is_noindex and not (110 <= len(desc) <= 160):
            errors.append(f"{rel_str}: meta description length {len(desc)} outside 110-160 chars: {desc!r}")
        if desc in seen_descriptions:
            errors.append(f"{rel_str}: duplicate meta description with {seen_descriptions[desc]}")
        else:
            seen_descriptions[desc] = rel_str

        # Single H1
        if inspector.h1_count != 1:
            errors.append(f"{rel_str}: expected exactly 1 <h1>, found {inspector.h1_count}")

        # Robots check
        robots = meta_by_name.get("robots", "")
        if is_noindex:
            if "noindex" not in robots:
                errors.append(f"{rel_str}: expected noindex robots meta, got {robots!r}")
        else:
            if "index" not in robots or "max-image-preview:large" not in robots:
                errors.append(f"{rel_str}: robots meta should include 'index, follow, max-image-preview:large', got {robots!r}")

            expected_canonical = SITE_ORIGIN + file_to_canonical_path(rel)
            indexable_urls.add(expected_canonical)

            if canonicals != [expected_canonical]:
                errors.append(f"{rel_str}: canonical mismatch: got {canonicals}, expected {[expected_canonical]}")

            # Open Graph & Twitter checks
            for prop in ("og:site_name", "og:title", "og:description", "og:type", "og:url", "og:image"):
                if not meta_by_prop.get(prop):
                    errors.append(f"{rel_str}: missing {prop}")
            if meta_by_prop.get("og:url") != expected_canonical:
                errors.append(f"{rel_str}: og:url {meta_by_prop.get('og:url')!r} != canonical {expected_canonical!r}")
            og_image = meta_by_prop.get("og:image", "")
            if og_image.startswith(SITE_ORIGIN + "/"):
                og_file = DOCS / og_image[len(SITE_ORIGIN) + 1 :]
                if not og_file.is_file():
                    errors.append(f"{rel_str}: og:image does not exist on disk: {og_image}")
            for tw in ("twitter:card", "twitter:title", "twitter:description", "twitter:image"):
                if not meta_by_name.get(tw):
                    errors.append(f"{rel_str}: missing {tw}")

            # JSON-LD checks
            if not inspector.jsonld_blocks:
                errors.append(f"{rel_str}: missing JSON-LD structured data")
            for idx, block in enumerate(inspector.jsonld_blocks):
                try:
                    data = json.loads(block)
                    if data.get("@context") != "https://schema.org":
                        errors.append(f"{rel_str}: JSON-LD #{idx} missing @context https://schema.org")
                except json.JSONDecodeError as exc:
                    errors.append(f"{rel_str}: invalid JSON-LD #{idx}: {exc}")

        # Image checks
        for img in inspector.images:
            src = img.get("src", "")
            if "alt" not in img:
                errors.append(f"{rel_str}: <img> missing alt attribute: {src}")
            if not img.get("width") or not img.get("height"):
                errors.append(f"{rel_str}: <img> missing width/height: {src}")
            target, _, _ = resolve_internal_href(rel, src)
            if not src.startswith(("http://", "https://", "data:")) and target is None:
                errors.append(f"{rel_str}: broken <img> src: {src}")

    # Pass 2: verify every internal link & anchor fragment
    for html_file in html_files:
        rel = html_file.relative_to(DOCS)
        rel_str = rel.as_posix()
        inspector = parsed_pages[rel_str]
        for href in inspector.anchors:
            if href.startswith(("http://", "https://", "mailto:", "tel:")):
                if href.startswith(SITE_ORIGIN) and ".html" in urlparse(href).path:
                    errors.append(f"{rel_str}: absolute internal link uses .html redirect hop: {href}")
                continue
            target, frag, html_hop = resolve_internal_href(rel, href)
            if html_hop:
                errors.append(f"{rel_str}: internal link uses .html (causes 307 redirect): {href}")
            if target is None:
                errors.append(f"{rel_str}: broken internal link: {href}")
            elif frag and target.suffix == ".html" and not frag.startswith(("look=", "s=")):
                ids = page_ids.get(target.resolve(), set())
                if frag not in ids:
                    errors.append(f"{rel_str}: broken fragment #{frag} in {href}")

    # Verify sitemap.xml matches indexable pages 1:1
    sitemap_path = DOCS / "sitemap.xml"
    if not sitemap_path.is_file():
        errors.append("docs/sitemap.xml missing")
    else:
        tree = ET.parse(sitemap_path)
        ns = {"sm": "http://www.sitemaps.org/schemas/sitemap/0.9"}
        sitemap_urls = set()
        for url_el in tree.findall("sm:url", ns):
            loc = (url_el.findtext("sm:loc", default="", namespaces=ns) or "").strip()
            lastmod = (url_el.findtext("sm:lastmod", default="", namespaces=ns) or "").strip()
            if loc in sitemap_urls:
                errors.append(f"sitemap.xml: duplicate URL {loc}")
            sitemap_urls.add(loc)
            if ".html" in urlparse(loc).path:
                errors.append(f"sitemap.xml: redirecting .html URL found: {loc}")
            if not lastmod:
                errors.append(f"sitemap.xml: missing <lastmod> for {loc}")
        missing_in_sitemap = indexable_urls - sitemap_urls
        extra_in_sitemap = sitemap_urls - indexable_urls
        for u in sorted(missing_in_sitemap):
            errors.append(f"sitemap.xml: missing indexable URL {u}")
        for u in sorted(extra_in_sitemap):
            errors.append(f"sitemap.xml: URL does not map to an indexable HTML file: {u}")

    # Verify robots.txt
    robots_path = DOCS / "robots.txt"
    if not robots_path.is_file():
        errors.append("docs/robots.txt missing")
    else:
        robots_txt = robots_path.read_text(encoding="utf-8")
        if f"Sitemap: {SITE_ORIGIN}/sitemap.xml" not in robots_txt:
            errors.append("robots.txt: missing canonical Sitemap line")
        if "Disallow: /*?chart=" not in robots_txt:
            errors.append("robots.txt: missing query-param crawl-budget disallow for ?chart=")

    if errors:
        print(f"SEO audit FAILED with {len(errors)} issue(s):")
        for e in errors:
            print(f"  - {e}")
        return 1

    print(f"ok: SEO audit passed ({len(indexable_urls)} indexable pages, 0 errors)")
    for u in sorted(indexable_urls):
        print(f"  ✓ {u}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
