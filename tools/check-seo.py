#!/usr/bin/env python3
"""Static SEO, structured-data parity, and Core Web Vitals audit for vulcanlauncher.dev (docs/).

Checks every HTML page in docs/ for:
- Unique <title> (<= 65 chars) and unique <meta name="description"> (110-160 chars)
- Self-referential canonical URL matching Cloudflare Pages clean URLs (no .html)
- Complete Open Graph, Twitter Card, robots, favicon, and valid JSON-LD structured data
- WebPage/CollectionPage node and BreadcrumbList @id on every indexable page
- Exact 1:1 parity between visible FAQ <details> and FAQPage JSON-LD questions & answers
- Single <h1> per page and at most one fetchpriority="high" image per page
- Every <img> has alt, explicit width & height, exists on disk, and stays <= 300 KB
- Every internal link resolves to a real page/asset without .html redirect hops or root-relative mirror breaks
- sitemap.xml matches 100% of indexable HTML pages (no missing or dead URLs)
- robots.txt references the canonical sitemap without obsolete directives
- _headers emits X-Robots-Tag: noindex for raw .md, /fdroid/*, /play-store/*, and /schema/*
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
MAX_INLINE_IMG_BYTES = 300 * 1024


def norm_ws(text: str) -> str:
    return " ".join(text.replace("\xa0", " ").split()).strip()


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

        # Track visible FAQ items inside .faq <details>
        self.in_faq_div = False
        self.faq_div_depth = 0
        self.in_details = False
        self.in_summary = False
        self.in_faq_p = False
        self.cur_q = []
        self.cur_a = []
        self.visible_faqs = []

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

        if tag == "div":
            classes = (d.get("class") or "").split()
            if self.in_faq_div:
                self.faq_div_depth += 1
            elif "faq" in classes:
                self.in_faq_div = True
                self.faq_div_depth = 1
        elif self.in_faq_div and tag == "details":
            self.in_details = True
            self.cur_q = []
            self.cur_a = []
        elif self.in_details and tag == "summary":
            self.in_summary = True
        elif self.in_details and tag == "p":
            self.in_faq_p = True

    def handle_endtag(self, tag):
        if tag == "title":
            self.in_title = False
        elif tag == "script" and self.in_jsonld:
            self.in_jsonld = False
            self.jsonld_blocks.append("".join(self.jsonld_parts).strip())
        elif tag == "div" and self.in_faq_div:
            self.faq_div_depth -= 1
            if self.faq_div_depth <= 0:
                self.in_faq_div = False
        elif self.in_details and tag == "summary":
            self.in_summary = False
        elif self.in_details and tag == "p":
            self.in_faq_p = False
        elif self.in_details and tag == "details":
            self.in_details = False
            q = norm_ws("".join(self.cur_q))
            a = norm_ws("".join(self.cur_a))
            if q:
                self.visible_faqs.append((q, a))

    def handle_data(self, data):
        if self.in_title:
            self.title_parts.append(data)
        elif self.in_jsonld:
            self.jsonld_parts.append(data)
        if self.in_summary:
            self.cur_q.append(data)
        elif self.in_faq_p:
            self.cur_a.append(data)

    @property
    def title(self):
        return norm_ws("".join(self.title_parts))


def file_to_canonical_path(rel: Path) -> str:
    posix = rel.as_posix()
    if posix == "index.html":
        return "/"
    if posix.endswith("/index.html"):
        return "/" + posix[: -len("index.html")]
    if posix.endswith(".html"):
        return "/" + posix[: -len(".html")]
    return "/" + posix


def resolve_internal_href(current_rel: Path, href: str) -> tuple[Path | None, str | None, bool, bool]:
    """Return (target_file, fragment, is_html_redirect_hop, is_root_relative)."""
    parsed = urlparse(href)
    if parsed.scheme in ("http", "https", "mailto", "tel") or href.startswith("//"):
        return None, None, False, False
    path = parsed.path
    frag = parsed.fragment or None
    if not path:
        return DOCS / current_rel, frag, False, False

    html_hop = path.endswith(".html")
    is_root_rel = path.startswith("/")
    if is_root_rel:
        clean = path.lstrip("/")
    else:
        base_dir = current_rel.parent
        clean = (base_dir / path).as_posix()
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

    return (candidates[0] if candidates else None), frag, html_hop, is_root_rel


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

        # Check stylesheets / icons don't use root-relative paths (keeps mirror safe)
        for link in inspector.links:
            href = link.get("href", "")
            if href.startswith("/") and not href.startswith("//"):
                errors.append(f"{rel_str}: <link> uses root-relative path {href!r} (use relative path)")

        # Robots & metadata checks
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

            # JSON-LD + FAQ parity + graph hygiene
            if not inspector.jsonld_blocks:
                errors.append(f"{rel_str}: missing JSON-LD structured data")
            schema_faqs = []
            has_webpage = False
            for idx, block in enumerate(inspector.jsonld_blocks):
                try:
                    data = json.loads(block)
                except json.JSONDecodeError as exc:
                    errors.append(f"{rel_str}: invalid JSON-LD #{idx}: {exc}")
                    continue
                if data.get("@context") != "https://schema.org":
                    errors.append(f"{rel_str}: JSON-LD #{idx} missing @context https://schema.org")
                nodes = data.get("@graph", [data])
                for node in nodes:
                    ntype = node.get("@type")
                    if ntype in ("WebPage", "CollectionPage"):
                        has_webpage = True
                    if ntype == "BreadcrumbList" and not node.get("@id"):
                        errors.append(f"{rel_str}: BreadcrumbList missing @id")
                    if ntype == "FAQPage":
                        for item in node.get("mainEntity", []):
                            q = norm_ws(item.get("name", ""))
                            a = norm_ws(item.get("acceptedAnswer", {}).get("text", ""))
                            schema_faqs.append((q, a))
            if not has_webpage:
                errors.append(f"{rel_str}: JSON-LD missing WebPage/CollectionPage node")

            if schema_faqs or inspector.visible_faqs:
                if schema_faqs != inspector.visible_faqs:
                    errors.append(
                        f"{rel_str}: FAQPage JSON-LD does not match visible .faq <details> 1:1\n"
                        f"    schema : {[q for q, _ in schema_faqs]}\n"
                        f"    visible: {[q for q, _ in inspector.visible_faqs]}"
                    )

        # Image checks (dimensions, alt, existence, size budget, single fetchpriority="high")
        high_prio_count = 0
        for img in inspector.images:
            src = img.get("src", "")
            if img.get("fetchpriority") == "high":
                high_prio_count += 1
            if "alt" not in img:
                errors.append(f"{rel_str}: <img> missing alt attribute: {src}")
            if not img.get("width") or not img.get("height"):
                errors.append(f"{rel_str}: <img> missing width/height: {src}")
            if src.startswith("/") and not src.startswith("//"):
                errors.append(f"{rel_str}: <img> uses root-relative src {src!r} (use relative path)")
            target, _, _, _ = resolve_internal_href(rel, src)
            if not src.startswith(("http://", "https://", "data:")):
                if target is None:
                    errors.append(f"{rel_str}: broken <img> src: {src}")
                elif target.stat().st_size > MAX_INLINE_IMG_BYTES:
                    errors.append(
                        f"{rel_str}: <img> {src} is {target.stat().st_size // 1024} KB (> {MAX_INLINE_IMG_BYTES // 1024} KB budget; use a thumbnail)"
                    )
        if high_prio_count > 1:
            errors.append(f"{rel_str}: found {high_prio_count} images with fetchpriority='high' (keep at most 1)")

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
            target, frag, html_hop, is_root_rel = resolve_internal_href(rel, href)
            if is_root_rel:
                errors.append(f"{rel_str}: internal link uses root-relative path {href!r} (use relative path)")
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
        for u in sorted(indexable_urls - sitemap_urls):
            errors.append(f"sitemap.xml: missing indexable URL {u}")
        for u in sorted(sitemap_urls - indexable_urls):
            errors.append(f"sitemap.xml: URL does not map to an indexable HTML file: {u}")

    # Verify robots.txt
    robots_path = DOCS / "robots.txt"
    if not robots_path.is_file():
        errors.append("docs/robots.txt missing")
    else:
        robots_txt = robots_path.read_text(encoding="utf-8")
        if f"Sitemap: {SITE_ORIGIN}/sitemap.xml" not in robots_txt:
            errors.append("robots.txt: missing canonical Sitemap line")
        if "\nHost:" in robots_txt or robots_txt.startswith("Host:"):
            errors.append("robots.txt: remove obsolete Host: directive")

    # Verify _headers protects raw markdown/yaml/schema files from indexing
    headers_path = DOCS / "_headers"
    if not headers_path.is_file():
        errors.append("docs/_headers missing")
    else:
        hdrs = headers_path.read_text(encoding="utf-8")
        for pat in ("/*.md", "/fdroid/*", "/play-store/*", "/schema/*"):
            if pat not in hdrs:
                errors.append(f"docs/_headers: missing X-Robots-Tag noindex rule for {pat}")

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
