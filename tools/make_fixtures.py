#!/usr/bin/env python3
"""Pick the rendering and curation test posts out of a Rex fixture export.

Usage:
    python3 tools/make_fixtures.py rex-fixtures.json.gz fixtures/

For each selected post writes <nn>-<slug>.html (the post body exactly as
Miniflux serves it) and <nn>-<slug>.json (metadata plus what it tests), and a
README.md table. Picks are deterministic, so re-running gives the same set.
"""

import argparse
import json
import os
import re

import os as _os, sys as _sys
_sys.path.insert(0, _os.path.dirname(_os.path.abspath(__file__)))
from common import load_export, slugify, word_count

FOOTNOTE_JEKYLL = re.compile(r'id="fnref:|href="#fn:')
FOOTNOTE_SUBSTACK = re.compile(r'footnote-anchor-\d|href="#footnote-\d')
MATHS = re.compile(r"<math|\\\(|\\\[|katex|mathjax", re.I)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("export")
    ap.add_argument("outdir")
    args = ap.parse_args()

    data = load_export(args.export)
    feeds = {f["id"]: f for f in data["feeds"]}
    title_of = {f["id"]: f["title"] for f in data["feeds"]}
    posts = sorted(data["entries"], key=lambda e: (e.get("published_at") or "", e["id"]),
                   reverse=True)

    def of(feed_title):
        return [e for e in posts if title_of[e["feed_id"]] == feed_title]

    def cells(e):
        return (e.get("content") or "").count("<td")

    def words(e):
        return word_count(e.get("content"))

    picks = []  # (entry, [tests])

    def add(entries, test, n):
        for e in entries[:n]:
            for p in picks:
                if p[0]["id"] == e["id"]:
                    if test not in p[1]:
                        p[1].append(test)
                    break
            else:
                picks.append((e, [test]))

    add([e for e in of("DYNOMIGHT") if FOOTNOTE_JEKYLL.search(e["content"] or "")],
        "footnotes: Jekyll style (#fn:1)", 3)
    add([e for e in posts if FOOTNOTE_SUBSTACK.search(e["content"] or "")
         and title_of[e["feed_id"]] == "Dwarkesh Podcast"], "footnotes: Substack style (#footnote-1)", 2)
    add([e for e in of("Cremieux") if FOOTNOTE_SUBSTACK.search(e["content"] or "")],
        "footnotes: Substack style (#footnote-1)", 1)
    add(sorted([e for e in of("DYNOMIGHT") if "<table" in (e["content"] or "")],
               key=cells, reverse=True), "tables", 2)
    add(sorted([e for e in of("A Mythical Strength") if "<table" in (e["content"] or "")],
               key=cells, reverse=True), "tables: workout logs", 2)
    add([e for e in posts if MATHS.search(e["content"] or "")], "maths", 1)
    add(sorted(posts, key=words, reverse=True), "very long post: reading position, performance", 2)
    add(sorted(of("Dwarkesh Podcast"), key=words, reverse=True), "very long post: reading position, performance", 1)
    add(of("Data-Driven Personal Finance — Armin Norouzi"), "truncated: summary only", 1)
    add(of("Matt Levine - Bloomberg Opinion Columnist"), "truncated and paywalled: mark, don't fix", 2)
    add(of("Derek Sivers"), "genuinely short: must NOT be flagged as truncated", 2)
    add([e for e in of("Schneier on Security") if (e["title"] or "").lower().startswith("friday squid")],
        "series: 'Friday Squid Blogging' (rule suggestion)", 3)
    add([e for e in of("Gold and Geopolitics") if (e["title"] or "").lower().startswith("weekend thoughts")],
        "series: 'Weekend thoughts' (rule suggestion)", 3)
    add(sorted([e for e in of("Gold and Geopolitics")], key=lambda e: (e["content"] or "").count("<img"),
               reverse=True), "image-heavy", 1)
    add([e for e in posts if (e["title"] or "").lower().startswith("the tim ferriss show")],
        "series: 'The Tim Ferriss Show' (rule suggestion)", 3)
    add([e for e in posts if (e["title"] or "").lower().startswith("daily digest")],
        "series: 'Daily digest' (high frequency, mostly read)", 2)

    os.makedirs(args.outdir, exist_ok=True)
    rows = []
    for n, (e, tests) in enumerate(picks, 1):
        stem = f"{n:02d}-{slugify(e['title'], 40)}"
        with open(os.path.join(args.outdir, stem + ".html"), "w", encoding="utf-8") as fh:
            fh.write(e.get("content") or "")
        meta = {"export_entry_id": e["id"], "feed": title_of[e["feed_id"]],
                "feed_url": feeds[e["feed_id"]].get("feed_url"), "title": e["title"],
                "url": e["url"], "author": e.get("author"),
                "published_at": e.get("published_at"), "words": words(e),
                "status": e.get("status"), "tests": tests}
        with open(os.path.join(args.outdir, stem + ".json"), "w", encoding="utf-8") as fh:
            json.dump(meta, fh, ensure_ascii=False, indent=1)
        rows.append(f"| {stem} | {title_of[e['feed_id']]} | "
                    f"{(e['title'] or '').replace('|', '/')} | {words(e)} | {'; '.join(tests)} |")

    readme = ["# Rex RSS test posts", "",
              f"{len(picks)} posts from the owner's Miniflux export of {data.get('exported_at', '')[:10]}. "
              "Each `.html` file is the post body exactly as Miniflux serves it; the `.json` "
              "beside it holds metadata and what the post tests. Regenerate with "
              "`python3 tools/make_fixtures.py rex-fixtures.json.gz fixtures/`.", "",
              "| File | Feed | Post | Words | Tests |", "| --- | --- | --- | --- | --- |"] + rows + [""]
    with open(os.path.join(args.outdir, "README.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(readme))
    print(f"Wrote {len(picks)} fixture posts to {args.outdir}")


if __name__ == "__main__":
    main()
