"""Screenshots job only: writes made-up sites with made-up icons, starts a Miniflux that follows them, and writes
what drive.py needs to sign Rex in to it. Two of the sites stand for blogs on one platform: different hosts, one icon.

Usage: made_up_blogs.py <sites folder> <miniflux.json>
"""
import base64
import json
import os
import struct
import subprocess
import sys
import time
import urllib.request
import zlib
from datetime import datetime, timedelta, timezone

SITES, OUT = os.path.abspath(sys.argv[1]), sys.argv[2]
HERE = os.path.dirname(os.path.abspath(__file__))
SIZE = 64


def png(dot):
    """A square picture whose dots are dot(distance from the middle) as (red, green, blue, alpha)."""
    rows = b""
    for y in range(SIZE):
        rows += b"\0" + b"".join(bytes(dot(((x - 31.5) ** 2 + (y - 31.5) ** 2) ** 0.5)) for x in range(SIZE))

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", SIZE, SIZE, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


def disc_on(*ink):
    return png(lambda d: (255, 255, 255, 255) if d < 14 else (*ink, 255))


BLACK_RING = png(lambda d: (0, 0, 0, 255) if 17 < d < 29 else (0, 0, 0, 0))
PLATFORM = disc_on(40, 80, 220)
# Host, name, icon, and whether its page names the icon (otherwise it is only at /favicon.ico)
BLOGS = [
    ("lantern.test", "The Lantern Post", disc_on(232, 121, 43), True),
    ("ink.test", "Ink and Iron", BLACK_RING, True),
    ("star.test", "Green Star", disc_on(30, 150, 80), False),
    ("rivers.test", "3 Rivers Review", None, False),
    ("one.platform.test", "On a platform", PLATFORM, True),
    ("two.platform.test", "Another on it", PLATFORM, True),
]


def write_sites():
    now = datetime.now(timezone.utc)
    for i, (host, name, icon, named) in enumerate(BLOGS):
        folder = os.path.join(SITES, host)
        os.makedirs(folder, exist_ok=True)
        if icon:
            with open(os.path.join(folder, "icon.png" if named else "favicon.ico"), "wb") as f:
                f.write(icon)
        link = '<link rel="icon" href="/icon.png">' if named else ""
        with open(os.path.join(folder, "index.html"), "w") as f:
            f.write("<html><head><title>%s</title>%s</head><body><p>Made up.</p></body></html>" % (name, link))
        at = (now - timedelta(hours=i + 1)).strftime("%Y-%m-%dT%H:%M:%SZ")
        with open(os.path.join(folder, "feed.xml"), "w") as f:
            f.write("""<?xml version="1.0" encoding="utf-8"?><feed xmlns="http://www.w3.org/2005/Atom">
<title>%s</title><id>http://%s/</id><link href="http://%s/"/><updated>%s</updated>
<entry><id>http://%s/1</id><title>What the tide left behind, part %d</title><link href="http://%s/1"/><updated>%s</updated>
<content type="html">&lt;p&gt;Made up.&lt;/p&gt;</content></entry></feed>""" % (name, host, host, at, host, i + 1, host, at))


def call(method, path, body=None):
    request = urllib.request.Request("http://localhost:8080" + path, method=method,
                                     data=None if body is None else json.dumps(body).encode())
    request.add_header("Authorization", "Basic " + base64.b64encode(b"admin:test123").decode())
    request.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(request, timeout=60) as answer:
        return json.loads(answer.read() or b"null")


def main():
    write_sites()
    subprocess.run(["docker", "compose", "-f", os.path.join(HERE, "compose.yml"), "up", "-d"], check=True,
                   env={**os.environ, "SITES": SITES})
    for attempt in range(60):
        try:
            call("GET", "/v1/me")
            break
        except OSError:
            if attempt == 59:
                raise
            time.sleep(2)
    category = call("GET", "/v1/categories")[0]["id"]
    for host, _, _, _ in BLOGS:
        call("POST", "/v1/feeds", {"feed_url": "http://%s/feed.xml" % host, "category_id": category})
    time.sleep(3)
    for feed in call("GET", "/v1/feeds"):
        print("%s: icon %s" % (feed["title"], (feed.get("icon") or {}).get("icon_id")))
    key = call("POST", "/v1/api-keys", {"description": "Rex on the emulator"})["token"]
    with open(OUT, "w") as f:
        json.dump({"server": "http://10.0.2.2:8080", "key": key}, f)


main()
