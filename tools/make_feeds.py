#!/usr/bin/env python3
"""Turn a Rex fixture export into one Atom feed per blog, plus an OPML list.

Usage:
    python3 tools/make_feeds.py rex-fixtures.json.gz feeds/ [--base http://feeds]

Writes feeds/<slug>.xml for every feed (empty feeds included, so the test server
has the same 41 subscriptions as the real one), feeds/subscriptions.opml, and
feeds/manifest.json, which seed.py uses to map feeds and posts back to the export.
"""

import argparse
import json
import os
from datetime import datetime, timezone
from xml.sax.saxutils import escape, quoteattr

import os as _os, sys as _sys
_sys.path.insert(0, _os.path.dirname(_os.path.abspath(__file__)))
from common import feed_slug, load_export

ATOM_NS = "http://www.w3.org/2005/Atom"


def iso(ts):
    if not ts:
        return datetime(1970, 1, 1, tzinfo=timezone.utc).isoformat()
    return datetime.fromisoformat(ts.replace("Z", "+00:00")).isoformat()


def entry_xml(e):
    parts = [
        "  <entry>",
        f"    <id>tag:rex-fixtures,2026:entry-{e['id']}</id>",
        f"    <title type=\"text\">{escape(e.get('title') or '')}</title>",
        f"    <link rel=\"alternate\" href={quoteattr(e.get('url') or '')}/>",
        f"    <published>{iso(e.get('published_at'))}</published>",
        f"    <updated>{iso(e.get('published_at'))}</updated>",
    ]
    if e.get("author"):
        parts.append(f"    <author><name>{escape(e['author'])}</name></author>")
    for tag in e.get("tags") or []:
        parts.append(f"    <category term={quoteattr(tag)}/>")
    parts.append(f"    <content type=\"html\">{escape(e.get('content') or '')}</content>")
    parts.append("  </entry>")
    return "\n".join(parts)


def feed_xml(feed, entries, self_url):
    newest = max((iso(e.get("published_at")) for e in entries), default=iso(None))
    head = [
        '<?xml version="1.0" encoding="utf-8"?>',
        f'<feed xmlns="{ATOM_NS}">',
        f"  <id>tag:rex-fixtures,2026:feed-{feed['id']}</id>",
        f"  <title>{escape(feed['title'])}</title>",
        f"  <updated>{newest}</updated>",
        f"  <link rel=\"self\" href={quoteattr(self_url)}/>",
        f"  <link rel=\"alternate\" href={quoteattr(feed.get('site_url') or self_url)}/>",
    ]
    body = [entry_xml(e) for e in entries]
    return "\n".join(head + body + ["</feed>", ""])


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("export")
    ap.add_argument("outdir")
    ap.add_argument("--base", default="http://feeds",
                    help="URL the test Miniflux uses to reach these files")
    args = ap.parse_args()

    data = load_export(args.export)
    os.makedirs(args.outdir, exist_ok=True)
    by_feed = {}
    for e in data["entries"]:
        by_feed.setdefault(e["feed_id"], []).append(e)

    manifest = {"source_exported_at": data.get("exported_at"), "feeds": []}
    opml = ['<?xml version="1.0" encoding="utf-8"?>', '<opml version="2.0">',
            "  <head><title>Rex test feeds</title></head>", "  <body>"]
    for feed in data["feeds"]:
        slug = feed_slug(feed)
        url = f"{args.base.rstrip('/')}/{slug}.xml"
        entries = sorted(by_feed.get(feed["id"], []),
                         key=lambda e: e.get("published_at") or "", reverse=True)
        with open(os.path.join(args.outdir, f"{slug}.xml"), "w", encoding="utf-8") as fh:
            fh.write(feed_xml(feed, entries, url))
        manifest["feeds"].append({
            "export_feed_id": feed["id"],
            "title": feed["title"],
            "category": feed.get("category") or "All",
            "test_feed_url": url,
            "original_feed_url": feed.get("feed_url"),
            "entries": [{"export_entry_id": e["id"], "url": e.get("url"),
                         "title": e.get("title"), "status": e.get("status"),
                         "starred": bool(e.get("starred"))} for e in entries],
        })
        opml.append(f"    <outline type=\"rss\" text={quoteattr(feed['title'])} "
                    f"title={quoteattr(feed['title'])} xmlUrl={quoteattr(url)} "
                    f"category={quoteattr(feed.get('category') or 'All')}/>")
    opml += ["  </body>", "</opml>", ""]

    with open(os.path.join(args.outdir, "subscriptions.opml"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(opml))
    with open(os.path.join(args.outdir, "manifest.json"), "w", encoding="utf-8") as fh:
        json.dump(manifest, fh, ensure_ascii=False, indent=1)

    n_entries = sum(len(f["entries"]) for f in manifest["feeds"])
    print(f"Wrote {len(manifest['feeds'])} feeds and {n_entries} posts to {args.outdir}")


if __name__ == "__main__":
    main()
