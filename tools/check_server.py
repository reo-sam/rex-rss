#!/usr/bin/env python3
"""Check that a seeded test Miniflux matches the export, and that every fixture post loaded.

Usage:
    python3 tools/check_server.py --manifest feeds/manifest.json \
        --fixtures testdata/fixtures [--expect-feeds 41 --expect-entries 443
        --expect-read 215 --expect-starred 37] [--base http://localhost:8080]

Run after seed.py. Read-only: it changes nothing on the server. Checks:
  - feed and entry counts equal the manifest (and the --expect-* numbers, if given)
  - every post's read and starred status equals the export
  - every fixture post in --fixtures is on the server with the same title, link
    and body (Miniflux trims whitespace at the ends of a body, so ends are ignored)
Prints each problem and exits non-zero if there is any.
"""

import argparse
import base64
import glob
import json
import os
import sys
import urllib.request
from collections import Counter, defaultdict


def fetch(base, user, password, path):
    token = base64.b64encode(f"{user}:{password}".encode()).decode()
    req = urllib.request.Request(base.rstrip("/") + path,
                                 headers={"Authorization": f"Basic {token}",
                                          "Accept": "application/json"})
    with urllib.request.urlopen(req, timeout=120) as resp:
        return json.loads(resp.read())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--manifest", default="feeds/manifest.json")
    ap.add_argument("--fixtures", required=True,
                    help="directory holding the NN-*.json and NN-*.html test posts")
    ap.add_argument("--base", default="http://localhost:8080")
    ap.add_argument("--user", default="admin")
    ap.add_argument("--password", default="test123")
    ap.add_argument("--expect-feeds", type=int)
    ap.add_argument("--expect-entries", type=int)
    ap.add_argument("--expect-read", type=int)
    ap.add_argument("--expect-starred", type=int)
    args = ap.parse_args()

    def get(path):
        return fetch(args.base, args.user, args.password, path)

    manifest = json.load(open(args.manifest, encoding="utf-8"))
    problems = []

    feeds = get("/v1/feeds")
    entries = []
    while True:  # Miniflux caps limit at 1000
        page = get(f"/v1/entries?limit=1000&order=id&direction=asc&offset={len(entries)}")["entries"]
        entries += page
        if len(page) < 1000:
            break

    # Counts
    want_feeds = len(manifest["feeds"])
    want_entries = sum(len(f["entries"]) for f in manifest["feeds"])
    want_read = sum(x["status"] == "read" for f in manifest["feeds"] for x in f["entries"])
    want_starred = sum(bool(x["starred"]) for f in manifest["feeds"] for x in f["entries"])
    got = {
        "feeds": len(feeds),
        "entries": len(entries),
        "read": sum(e["status"] == "read" for e in entries),
        "starred": sum(bool(e.get("starred")) for e in entries),
    }
    for name, want, fixed in (("feeds", want_feeds, args.expect_feeds),
                              ("entries", want_entries, args.expect_entries),
                              ("read", want_read, args.expect_read),
                              ("starred", want_starred, args.expect_starred)):
        if got[name] != want:
            problems.append(f"{name}: server has {got[name]}, export has {want}")
        if fixed is not None and got[name] != fixed:
            problems.append(f"{name}: server has {got[name]}, expected {fixed}")
    print(f"Server: {got['feeds']} feeds, {got['entries']} posts, "
          f"{got['read']} read, {got['starred']} starred")

    # Read and starred status per post. Posts are keyed by (feed, link, title);
    # a few keys repeat, so compare the statuses under each key as a multiset.
    server = defaultdict(Counter)
    for e in entries:
        server[(e["feed"]["feed_url"], e["url"], e["title"])][
            (e["status"], bool(e.get("starred")))] += 1
    export = defaultdict(Counter)
    for f in manifest["feeds"]:
        for x in f["entries"]:
            export[(f["test_feed_url"], x["url"], x["title"])][
                ("read" if x["status"] == "read" else "unread", bool(x["starred"]))] += 1
    mismatched = [k for k in export if export[k] != server.get(k)]
    for feed_url, _, title in mismatched[:20]:
        problems.append(f"status differs from export: {title} ({feed_url})")
    if len(mismatched) > 20:
        problems.append(f"... and {len(mismatched) - 20} more posts whose status differs")

    # Fixture posts
    by_post = defaultdict(list)
    for e in entries:
        by_post[(e["url"], e["title"])].append(e["content"].strip())
    paths = sorted(glob.glob(os.path.join(args.fixtures, "*.json")))
    if not paths:
        problems.append(f"no fixture posts found in {args.fixtures}")
    used = Counter()
    for path in paths:
        name = os.path.basename(path)[:-5]
        meta = json.load(open(path, encoding="utf-8"))
        html_path = path[:-5] + ".html"
        if not os.path.exists(html_path):
            problems.append(f"fixture {name}: {name}.html is missing")
            continue
        body = open(html_path, encoding="utf-8").read().strip()
        key = (meta["url"], meta["title"])
        bodies = by_post.get(key, [])
        if not bodies:
            problems.append(f"fixture {name}: not on the server")
        elif body not in bodies:
            problems.append(f"fixture {name}: on the server, but its body differs")
        else:
            used[key] += 1
            if used[key] > len(bodies):
                problems.append(f"fixture {name}: duplicate of another fixture, "
                                "but the server has only one copy")
    print(f"Fixtures: {len(paths)} checked")

    if problems:
        print("Problems:\n  " + "\n  ".join(problems))
        sys.exit(1)
    print("Server matches the export; every fixture post loaded.")


if __name__ == "__main__":
    main()
