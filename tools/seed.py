#!/usr/bin/env python3
"""Load the generated test feeds into a disposable Miniflux and replay read state.

Usage:
    python3 tools/seed.py --manifest feeds/manifest.json \
        [--base http://localhost:8080] [--user admin] [--password test123]

Uses only the Miniflux REST API with HTTP Basic auth (the admin account that
docker-compose creates). Safe to run twice: existing categories and feeds are
reused. Exits non-zero if any feed or post from the export is missing.
Never point this at a real Miniflux: it changes read status.
"""

import argparse
import base64
import json
import sys
import time
import urllib.error
import urllib.request


class Miniflux:
    def __init__(self, base, user, password):
        self.base = base.rstrip("/")
        token = base64.b64encode(f"{user}:{password}".encode()).decode()
        self.headers = {"Authorization": f"Basic {token}",
                        "Content-Type": "application/json",
                        "Accept": "application/json"}

    def call(self, method, path, body=None):
        data = json.dumps(body).encode() if body is not None else None
        req = urllib.request.Request(self.base + path, data=data,
                                     headers=self.headers, method=method)
        with urllib.request.urlopen(req, timeout=120) as resp:
            raw = resp.read()
            return json.loads(raw) if raw else None

    def wait(self, seconds=120):
        deadline = time.time() + seconds
        while time.time() < deadline:
            try:
                with urllib.request.urlopen(self.base + "/healthcheck", timeout=5) as r:
                    if r.status == 200:
                        return
            except (urllib.error.URLError, ConnectionError):
                pass
            time.sleep(2)
        sys.exit(f"Miniflux at {self.base} did not become healthy in {seconds}s")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--manifest", default="feeds/manifest.json")
    ap.add_argument("--base", default="http://localhost:8080")
    ap.add_argument("--user", default="admin")
    ap.add_argument("--password", default="test123")
    args = ap.parse_args()

    manifest = json.load(open(args.manifest, encoding="utf-8"))
    mf = Miniflux(args.base, args.user, args.password)
    mf.wait()
    print(f"Connected as {mf.call('GET', '/v1/me')['username']}")

    # Categories
    cats = {c["title"]: c["id"] for c in mf.call("GET", "/v1/categories")}
    for title in sorted({f["category"] for f in manifest["feeds"]}):
        if title not in cats:
            cats[title] = mf.call("POST", "/v1/categories", {"title": title})["id"]

    # Feeds (Miniflux fetches each one when it is created)
    existing = {f["feed_url"]: f["id"] for f in mf.call("GET", "/v1/feeds")}
    feed_ids, failures = {}, []
    for f in manifest["feeds"]:
        url = f["test_feed_url"]
        if url in existing:
            feed_ids[url] = existing[url]
            continue
        try:
            res = mf.call("POST", "/v1/feeds",
                          {"feed_url": url, "category_id": cats[f["category"]]})
            feed_ids[url] = res["feed_id"]
        except urllib.error.HTTPError as e:
            failures.append(f"{f['title']}: HTTP {e.code} {e.read()[:200]!r}")
    if failures:
        print("Could not subscribe to:\n  " + "\n  ".join(failures))

    # Match imported posts to the export by (feed, link, title)
    # Miniflux caps limit at 1000, so page through with offset
    entries = []
    while True:
        page = mf.call("GET", "/v1/entries?limit=1000&order=id&direction=asc"
                              f"&offset={len(entries)}")["entries"]
        entries += page
        if len(page) < 1000:
            break
    index = {}
    for e in entries:
        index.setdefault((e["feed"]["feed_url"], e["url"], e["title"]), []).append(e)

    to_read, to_unread, to_star, missing = [], [], [], []
    for f in manifest["feeds"]:
        for x in f["entries"]:
            hits = index.get((f["test_feed_url"], x["url"], x["title"]))
            if not hits:
                missing.append(f"{f['title']}: {x['title']}")
                continue
            e = hits.pop(0)
            (to_read if x["status"] == "read" else to_unread).append(e["id"])
            if x["starred"] and not e.get("starred"):
                to_star.append(e["id"])

    for status, ids in (("read", to_read), ("unread", to_unread)):
        for i in range(0, len(ids), 500):
            mf.call("PUT", "/v1/entries", {"entry_ids": ids[i:i + 500], "status": status})
    for entry_id in to_star:
        mf.call("PUT", f"/v1/entries/{entry_id}/bookmark")

    expected_feeds = len(manifest["feeds"])
    expected_posts = sum(len(f["entries"]) for f in manifest["feeds"])
    print(f"Feeds: {len(feed_ids)}/{expected_feeds}  "
          f"Posts matched: {len(to_read) + len(to_unread)}/{expected_posts}  "
          f"(read {len(to_read)}, unread {len(to_unread)}, starred {len(to_star)} newly)")
    if missing:
        print("Posts not found in Miniflux:\n  " + "\n  ".join(missing[:20]))
    if failures or missing:
        sys.exit(1)
    print("Seed complete.")


if __name__ == "__main__":
    main()
