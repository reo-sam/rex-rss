"""Screenshots job only: finds the feeds of the five public blogs chosen for Rex's screenshots, checks each
one answers with posts, and writes a Rex settings file that subscribes to the ones that work, with their
levels and one sample rule. Nothing here is committed: the feeds are read on the CI runner and the
settings file goes to the emulator.

Each blog's feed is taken from its own home page (<link rel="alternate">), falling back to the address
the site is known to use. Gwern.net has no feed of its own; its newsletter on Substack does.

Usage: blogs.py <out dir>   writes <out dir>/rex-screenshots-settings.json and plan.json
"""
import json
import os
import re
import sys
import time
import urllib.request
import xml.etree.ElementTree as ET
from html.parser import HTMLParser
from urllib.parse import urljoin

# (name, site, known feed, level). Levels are chosen so Home shows a few posts from each blog
# (Repository.home in shared/.../data/Repository.kt):
# - A Front card keeps every unopened post of the last 30 days, up to 10, so a busy blog there fills the
#   whole screen. Front therefore holds the two blogs that post rarely, Wait But Why and Gwern; on Front
#   they show their newest posts however old.
# - A Shelf blog with no post for 30 days drops into the collapsed Older section, which is why those two
#   can't go on Shelf. The busy blogs, Astral Codex Ten and Tim Ferriss, go on Shelf, which shows each
#   blog's newest few (Settings, "Posts per blog on Home").
# - Dynomight fills the Digest tab.
# The reader shot uses the first blog in READER_ORDER that answered: Dynomight first, whose posts show
# footnotes and expandable boxes.
BLOGS = [
    ("Wait But Why", "https://waitbutwhy.com/", "https://waitbutwhy.com/feed", "front"),
    ("Gwern", "https://gwern.substack.com/", "https://gwern.substack.com/feed", "front"),
    ("Astral Codex Ten", "https://www.astralcodexten.com/", "https://www.astralcodexten.com/feed", "shelf"),
    ("Tim Ferriss", "https://tim.blog/", "https://tim.blog/feed/", "shelf"),
    ("Dynomight", "https://dynomight.net/", "https://dynomight.net/feed.xml", "digest"),
]
READER_ORDER = ["Dynomight", "Wait But Why", "Astral Codex Ten", "Tim Ferriss", "Gwern"]
SEARCH_WORDS = ["AI", "China", "future", "book", "life", "money", "science"]
UA = "Rex screenshots (+https://github.com/reo-sam/rex-rss)"


def get(url, timeout=30, tries=3):
    """Some sites now and then refuse a runner (403, 429); a second or third try often gets through."""
    for i in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept": "*/*"})
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return r.geturl(), r.read(5_000_000)
        except Exception:
            if i == tries - 1:
                raise
            time.sleep(20 * (i + 1))


class FeedLinks(HTMLParser):
    def __init__(self):
        super().__init__()
        self.links = []

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if tag == "link" and "alternate" in (a.get("rel") or "").lower().split() and \
                (a.get("type") or "").lower() in ("application/rss+xml", "application/atom+xml") and a.get("href"):
            self.links.append((a.get("title") or "", a["href"]))


def local(tag):
    return tag.rsplit("}", 1)[-1]


def parse_feed(data):
    """(feed title, [item titles], newest first as the feed lists them)."""
    root = ET.fromstring(data)
    title, items = "", []
    if local(root.tag) == "rss":
        ch = next((c for c in root if local(c.tag) == "channel"), root)
        title = (ch.findtext("title") or "").strip()
        items = [(i.findtext("title") or "").strip() for i in ch if local(i.tag) == "item"]
    elif local(root.tag) == "feed":
        title = next(((c.text or "").strip() for c in root if local(c.tag) == "title"), "")
        for e in root:
            if local(e.tag) == "entry":
                items.append(next(((c.text or "").strip() for c in e if local(c.tag) == "title"), ""))
    else:
        raise ValueError("not RSS or Atom (root element %s)" % local(root.tag))
    return title, [t for t in items if t]


def find_feed(site, known):
    try:
        base, page = get(site)
        p = FeedLinks()
        p.feed(page.decode("utf-8", "replace"))
        links = [urljoin(base, h) for t, h in p.links if "comment" not in (t + h).lower()]
        if links:
            return links[0], "from the site's page"
        return known, "the site's page names no feed; using the known address"
    except Exception as e:
        return known, "couldn't read the site's page (%s); using the known address" % e


def main():
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    ok = []
    for name, site, known, level in BLOGS:
        feed, how = find_feed(site, known)
        try:
            final, data = get(feed)
            title, items = parse_feed(data)
            if not items:
                raise ValueError("no posts in the feed")
            print("OK      %-17s %s (%s); %d posts; newest: %s" % (name, feed, how, len(items), items[0]), flush=True)
            ok.append({"name": name, "feed": feed, "title": title or name, "level": level, "items": items})
        except Exception as e:
            print("FAILED  %-17s %s (%s): %s; carrying on without it" % (name, feed, how, e), flush=True)
    if not ok:
        sys.exit("No feed answered; nothing to show")

    now = int(time.time() * 1000)
    by_name = {b["name"]: b for b in ok}
    rules = []
    if "Astral Codex Ten" in by_name:
        acx = by_name["Astral Codex Ten"]
        rules.append({"feedUrl": acx["feed"], "blog": acx["title"], "kind": "title", "value": "Open Thread", "createdAt": now})
    settings = {
        "format": "rex-settings", "version": 1, "exportedAt": now, "mode": "phone",
        "subscriptions": [{"feedUrl": b["feed"], "title": b["title"]} for b in ok],
        "display": {"theme": "system", "postsPerBlog": 2, "newBlogLevel": "shelf", "digestPeriod": "weekly"},
        "blogs": [{"feedUrl": b["feed"], "title": b["title"], "level": b["level"], "setByHand": True,
                   "frontOrder": i + 1 if b["level"] == "front" else 0} for i, b in enumerate(ok)],
        "rules": rules,
    }
    with open(os.path.join(out, "rex-screenshots-settings.json"), "w") as f:
        json.dump(settings, f, indent=2)

    reader = next(by_name[n] for n in READER_ORDER + [b["name"] for b in ok] if n in by_name)
    post = next((t for t in reader["items"] if "open thread" not in t.lower()), reader["items"][0])
    titles = [t for b in ok if b["level"] != "digest" for t in b["items"]]
    word = max(SEARCH_WORDS, key=lambda w: sum(1 for t in titles if re.search(r"\b%s\b" % re.escape(w), t, re.I)))
    plan = {
        "blogs": [{"name": b["name"], "title": b["title"], "level": b["level"], "newest": b["items"][0]} for b in ok],
        "readerBlog": reader["title"], "readerPost": post, "search": word,
    }
    with open(os.path.join(out, "plan.json"), "w") as f:
        json.dump(plan, f, indent=2)
    print("Reader shot: %r from %s; search: %r" % (post, reader["title"], word))


main()
