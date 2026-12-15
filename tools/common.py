"""Shared helpers for the Rex RSS fixture tools."""

import gzip
import json
import re
import unicodedata


def load_export(path):
    with gzip.open(path, "rt", encoding="utf-8") as fh:
        return json.load(fh)


def slugify(text, limit=48):
    text = unicodedata.normalize("NFKD", text or "").encode("ascii", "ignore").decode()
    text = re.sub(r"[^a-zA-Z0-9]+", "-", text).strip("-").lower()
    return text[:limit].strip("-") or "untitled"


def feed_slug(feed):
    """Unique per feed: two feeds can share a title (The Brooklyn Investor)."""
    return f"{slugify(feed['title'])}-{feed['id']}"


def word_count(html):
    return len(re.sub(r"<[^>]+>", " ", html or "").split())
