"""Screenshots job only: starts Rex on an emulator in "Start on this phone" mode from the settings file
blogs.py wrote, lets it fetch the five blogs, and saves screenshots of its main screens in light and dark
with a fixed, clean status bar. Notes go to <out>/report.txt.

Last, it signs Rex in to the job's own Miniflux with made-up blogs (icons/made_up_blogs.py) for the check of icons.

Usage: drive.py <apk> <settings file> <plan.json> <out dir> <miniflux.json>
"""
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

APK, SETTINGS, PLAN, OUT = sys.argv[1], sys.argv[2], json.load(open(sys.argv[3])), sys.argv[4]
os.makedirs(OUT, exist_ok=True)
PKG = "io.github.reosam.rex"
SETTINGS_NAME = "rex-screenshots-settings.json"
report = open(os.path.join(OUT, "report.txt"), "w")
taken = []
MINIFLUX = json.load(open(sys.argv[5])) if len(sys.argv) > 5 else None


def note(msg):
    print(msg, flush=True)
    report.write(msg + "\n")
    report.flush()


def adb(*args, check=False, timeout=120):
    r = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=timeout)
    if check and r.returncode != 0:
        raise RuntimeError("adb %s: %s" % (" ".join(args), r.stderr))
    return r.stdout


def shell(cmd, timeout=120):
    return adb("shell", cmd, timeout=timeout)


class Node:
    def __init__(self, e):
        self.text = e.get("text", "")
        self.desc = e.get("content-desc", "")
        self.cls = e.get("class", "")
        # A radio button or segment that is the chosen one
        self.on = e.get("checked") == "true" or e.get("selected") == "true"
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", e.get("bounds", "[0,0][0,0]")))
        self.box = (x1, y1, x2, y2)
        self.cx, self.cy = (x1 + x2) // 2, (y1 + y2) // 2

    def label(self):
        return self.text or self.desc

    def tap(self):
        shell("input tap %d %d" % (self.cx, self.cy))


def nodes():
    for _ in range(3):
        # Remove the old dump first: when uiautomator can't dump (the screen is still moving),
        # it leaves the previous file, and a tap would land where things used to be
        shell("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml >/dev/null 2>&1")
        xml = shell("cat /sdcard/ui.xml 2>/dev/null")
        try:
            return [Node(e) for e in ET.fromstring(xml).iter("node")]
        except ET.ParseError:
            time.sleep(2)
    return []


def labels():
    return [n.label() for n in nodes() if n.label()]


def find(pred, timeout=30):
    end = time.time() + timeout
    while True:
        found = nodes()
        # The emulator's own apps sometimes hang; wait for them rather than closing anything
        if any("isn't responding" in n.label() for n in found):
            for n in found:
                if n.label() == "Wait":
                    n.tap(); time.sleep(2)
        else:
            for n in found:
                if pred(n):
                    return n
        if time.time() > end:
            return None
        time.sleep(1.5)


def by_text(t, exact=True):
    return lambda n: (n.label() == t) if exact else (t.lower() in n.label().lower())


def tap_text(t, exact=True, timeout=20):
    n = find(by_text(t, exact), timeout=timeout)
    if n is None:
        note("could not find %r; on screen: %s" % (t, labels()[:25]))
        return False
    n.tap()
    time.sleep(2)
    return True


def swipe_up(times=1, ms=400):
    for _ in range(times):
        shell("input swipe 540 1700 540 900 %d" % ms)
        time.sleep(1)


def to_top(times=6):
    for _ in range(times):
        shell("input swipe 540 700 540 1900 150")
    time.sleep(1.5)


def scroll_to(t, exact=True, tries=8):
    for _ in range(tries):
        n = find(by_text(t, exact), timeout=3)
        if n is not None and n.cy < 2050:
            return n
        swipe_up()
    return None


def shot_to(name):
    """The screen as it is, saved under [name] beside the tour's pictures."""
    subprocess.run(["sh", "-c", "adb exec-out screencap -p > '%s/%s.png'" % (OUT, name)], timeout=60)


def near(t, up=False, tries=10):
    """The text's node once it is well inside the screen, scrolling a little at a time, [up] or down."""
    for _ in range(tries):
        n = find(by_text(t), timeout=3)
        if n is not None and 300 < n.cy < 1700:
            return n
        shell("input swipe 540 900 540 1300 400" if up else "input swipe 540 1300 540 900 400"); time.sleep(1)
    return None


def settings_end():
    """Opens Settings, waits until its rows show, and goes to its end."""
    home()
    tap_text("Settings")
    find(by_text("Posts per blog on Home"), timeout=20)
    for _ in range(5):
        shell("input swipe 540 1900 540 400 150"); time.sleep(0.4)
    time.sleep(1.5)


def back():
    shell("input keyevent 4")
    time.sleep(2)


def keyboard_shown():
    return "mInputShown=true" in shell("dumpsys input_method")


def hide_keyboard():
    if keyboard_shown():
        back()


def shot(name, theme):
    """Waits for the screen to settle (two identical captures), then saves it as NN-name-theme.png."""
    time.sleep(2)
    prev = None
    for _ in range(6):
        png = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout
        if png == prev:
            break
        prev = png
        time.sleep(1.5)
    file = "%s-%s.png" % (name, theme)
    with open(os.path.join(OUT, file), "wb") as f:
        f.write(prev)
    taken.append(file)
    # What the picture holds, for checking the run from its log: the screen's text, the keyboard, and
    # how bright it is (0 black to 255 white), which tells light from dark
    raw = subprocess.run(["adb", "exec-out", "screencap"], capture_output=True, timeout=60).stdout[16:]
    px = raw[:len(raw) // 4 * 4]
    brightness = sum(px[i] + px[i + 1] + px[i + 2] for i in range(0, len(px), 4 * 97)) / (3 * len(range(0, len(px), 4 * 97))) if px else -1
    note("saved %s: brightness %.0f, keyboard %s, text %s" % (file, brightness, keyboard_shown(), labels()[:18]))


def at_home():
    # Home's top bar has Search; the Levels screen, which also shows the word Digest, doesn't
    found = nodes()
    return any(n.desc == "Search" for n in found) and any(n.label() == "Home" for n in found)


def home():
    for _ in range(6):
        if at_home():
            tap_text("Home", timeout=3)
            return True
        back()
    shell("am start -n %s/.android.MainActivity" % PKG)
    time.sleep(5)
    return at_home()


def demo_status_bar():
    """A fixed clock, full battery and Wi-Fi, no notifications, and gesture navigation."""
    shell("cmd overlay enable com.android.internal.systemui.navbar.gestural")
    shell("settings put global sysui_demo_allowed 1")
    demo = "am broadcast -a com.android.systemui.demo -e command "
    shell(demo + "enter")
    shell(demo + "clock -e hhmm 0941")
    shell(demo + "battery -e level 100 -e plugged false")
    shell(demo + "network -e wifi show -e level 4 -e fully true")
    shell(demo + "network -e mobile hide")
    shell(demo + "notifications -e visible false")


def short(title, n=28):
    return title[:n]


def pick_file(name):
    """Android's file picker: the file may be in Recent; otherwise open the roots drawer and choose Downloads."""
    time.sleep(4)
    n = find(by_text(name), timeout=8)
    if n is None:
        roots = find(lambda x: x.desc in ("Show roots", "Show root", "Navigate up"), timeout=5)
        if roots:
            roots.tap(); time.sleep(2)
        d = find(lambda x: x.label() in ("Downloads", "Download"), timeout=8)
        if d:
            d.tap(); time.sleep(3)
        n = find(by_text(name), timeout=10)
    if n is None:
        note("file picker: %r not found; on screen %s" % (name, labels()[:20]))
        return False
    n.tap()
    time.sleep(4)
    return True


def start_rex():
    adb("install", "-r", APK, check=True, timeout=300)
    adb("push", SETTINGS, "/sdcard/Download/" + SETTINGS_NAME)
    shell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/" + SETTINGS_NAME)
    shell("cmd uimode night no")
    adb("logcat", "-c")
    shell("am start -n %s/.android.MainActivity" % PKG)
    if not tap_text("Start on this phone", timeout=60):
        raise RuntimeError("no first screen")
    tap_text("Shelf")
    tap_text("Next")
    # The emulator's file picker sometimes fails on its first opening; try it three times
    for attempt in range(3):
        if tap_text("Import Rex settings") and pick_file(SETTINGS_NAME):
            break
        note("file picker attempt %d failed" % (attempt + 1))
        for _ in range(3):
            if find(by_text("Import Rex settings"), timeout=3):
                break
            back()
        time.sleep(5)
    else:
        raise RuntimeError("couldn't import the settings file")
    # The blogs fetch now; wait for the newest post of each Home blog to show, up to three minutes
    want = [b["newest"] for b in PLAN["blogs"] if b["level"] in ("front", "shelf")]
    end = time.time() + 180
    while time.time() < end:
        seen = " | ".join(labels())
        if all(short(t) in seen for t in want[:2]):
            break
        time.sleep(5)
    time.sleep(20)  # images
    note("Home after the first fetch shows: %s" % [l for l in labels() if len(l) > 3][:30])


def marks(titles):
    """What stands before each blog's name on the list on screen, measured: {name: {...}}. The square there is 16 dp
    in from the edge and as wide as 16 sp. "ink" is the share of it that isn't the background, "apart" how far its
    strongest dot is from the background (0 to 255), "tint" how far the colours are from grey, and "colour" the mean."""
    raw = subprocess.run(["adb", "exec-out", "screencap"], capture_output=True, timeout=60).stdout
    width, height = int.from_bytes(raw[0:4], "little"), int.from_bytes(raw[4:8], "little")
    px = raw[len(raw) - width * height * 4:]
    dp = int(re.findall(r"\d+", shell("wm density"))[-1]) / 160

    def dot(x, y):
        at = (int(y) * width + int(x)) * 4
        return px[at], px[at + 1], px[at + 2]

    found, seen = {}, nodes()
    for title in titles:
        same = [n for n in seen if n.label() == title]
        if not same:
            continue
        n = min(same, key=lambda n: (n.box[2] - n.box[0]) * (n.box[3] - n.box[1]))
        # The middle of the name's line, 20 sp high, from its top: the post's row under it takes taps a little
        # above itself, and Android then reports the name's box as cut short there
        cy = int(n.box[1] + 10 * dp)
        ground = dot(6 * dp, cy)
        dots = [dot(x, y) for y in range(int(cy - 8 * dp), int(cy + 8 * dp)) for x in range(int(16 * dp), int(32 * dp))]
        off = [d for d in dots if max(abs(a - b) for a, b in zip(d, ground)) > 6]
        # Where the mark really is: the dots around there that aren't the background, from the name's middle
        near = [(x, y - cy) for y in range(int(cy - 12 * dp), int(cy + 12 * dp)) for x in range(int(8 * dp), int(38 * dp))
                if max(abs(a - b) for a, b in zip(dot(x, y), ground)) > 6] or [(0, 0)]
        mean = [sum(d[i] for d in off) // max(len(off), 1) for i in range(3)]
        found[title] = {
            "ink": round(len(off) / len(dots), 2),
            "apart": max([max(abs(a - b) for a, b in zip(d, ground)) for d in off] or [0]),
            "tint": max([max(d) - min(d) for d in off] or [0]),
            "colour": "#%02x%02x%02x" % tuple(mean),
            "nameLeft": n.box[0],
            "box": (min(x for x, _ in near), min(y for _, y in near), max(x for x, _ in near) + 1, max(y for _, y in near) + 1),
        }
    return found


def tour(theme):
    p = PLAN
    home(); to_top()
    shot("01-home", theme)
    # From the blogs' own sites, in the background, so one may still be missing the first time
    note("icons on Home (%s): %s" % (theme, marks([b["title"] for b in p["blogs"]])))

    # A blog's page, from Levels (a quiet blog may sit folded under Older on Home)
    if tap_text("Levels"):
        time.sleep(2)
        shot("04-levels", theme)
        b = find(by_text(p["readerBlog"]), timeout=10)
        if b:
            # The title opens the blog; the rest of the row opens the level menu
            sm = min((n for n in nodes() if n.label() == p["readerBlog"]),
                     key=lambda n: (n.box[2] - n.box[0]) * (n.box[3] - n.box[1]))
            sm.tap(); time.sleep(4)
            to_top()
            shot("02-blog-page", theme)
            post = find(by_text(short(p["readerPost"], 24), exact=False), timeout=15)
            if post:
                post.tap(); time.sleep(8)
                shot("03-reader", theme)
            else:
                note("the blog page doesn't list %r: %s" % (p["readerPost"], labels()[:20]))
        else:
            note("Levels doesn't list %r: %s" % (p["readerBlog"], labels()[:25]))

    home()
    if tap_text("Digest"):
        time.sleep(3)
        shot("05-digest", theme)

    home()
    s = find(lambda n: n.desc == "Search", timeout=10)
    if s:
        s.tap(); time.sleep(2)
        shell("input text '%s'" % p["search"].replace(" ", "%s"))
        time.sleep(6)
        hide_keyboard()
        shot("06-search", theme)

    home()
    if tap_text("Settings"):
        time.sleep(2)
        shot("07-settings", theme)
        t = scroll_to("Theme")
        if t:
            shell("input swipe 540 %d 540 500 600" % t.cy)
            time.sleep(2)
            shot("08-settings-theme", theme)
        # Filters: from the Theme view, pull the list down a little so the Filters button
        # (just above Theme) is in the middle of the screen, then tap it once the list is still
        shell("input swipe 540 900 540 1400 1200")
        time.sleep(3)
        buttons = [n for n in nodes() if n.label() == "Filters" and 300 < n.cy < 2050]
        note("Filters labels on screen: %s" % [(n.cx, n.cy) for n in buttons])
        if buttons:
            max(buttons, key=lambda n: n.cy).tap()  # the button sits under the section's heading
            time.sleep(3)
            if find(by_text("Rules that hide posts", exact=False), timeout=2) or find(by_text("Add a blog"), timeout=1):
                note("the Filters button didn't open Filters: %s" % labels()[:20])
            shot("09-filters", theme)
        else:
            note("no Filters button in Settings: %s" % labels()[:25])


def share(text):
    """Shares text to Rex as a browser does, from outside the app."""
    shell("am start -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '%s' -n %s/.android.ShareActivity"
          % (text, PKG))
    time.sleep(1)


def place_check():
    """Home stays where it was behind a blog's page and a post. Its lines start with "place:"; no pictures. The five
    blogs don't fill a phone's Home, so the screen is made short for it."""
    def check(what, ok):
        note("place: %s: %s%s" % (what, "ok" if ok else "FAILED", "" if ok else "; on screen %s" % labels()[:20]))

    blog = next((b for b in PLAN["blogs"] if b["level"] == "shelf"), None)
    if blog is None:
        return note("place: no Shelf blog in this run")
    shell("wm size 1080x1300")
    time.sleep(6)
    home()
    n = find(by_text(blog["title"]), timeout=3)
    for _ in range(6):
        if n is not None and n.cy < 1000:
            break
        shell("input swipe 540 1000 540 700 600"); time.sleep(1.5)
        n = find(by_text(blog["title"]), timeout=3)
    first = next(b["title"] for b in PLAN["blogs"] if b["level"] == "front")
    check("Home is scrolled", n is not None and find(by_text(first), timeout=1) is None)
    if n is not None:
        before = n.cy
        n.tap()
        check("the blog's page opens", find(by_text("Always load full article"), timeout=15) is not None)
        back()
        n = find(by_text(blog["title"]), timeout=10)
        check("back from it, Home is where it was (%s, %s)" % (before, n and n.cy), n is not None and abs(n.cy - before) < 4)
        # The post under the name, a little lower
        shell("input tap 400 %d" % (before + 90)); time.sleep(5)
        check("a post opens", not at_home())
        back()
        n = find(by_text(blog["title"]), timeout=10)
        check("back from it too (%s, %s)" % (before, n and n.cy), n is not None and abs(n.cy - before) < 4)
    shell("wm size reset")
    time.sleep(6)


def share_check():
    """Subscribing by sharing (M8), with the five blogs only. Its lines start with "share:"; no pictures."""
    def check(what, ok):
        note("share: %s: %s%s" % (what, "ok" if ok else "FAILED", "" if ok else "; on screen %s" % labels()[:20]))

    sheet = shell("cmd package query-activities --brief -a android.intent.action.SEND -t text/plain")
    check("Rex is in the share sheet for text", PKG in sheet)
    home()
    tap_text("Settings")
    blog = PLAN["share"]
    share("A page %s and more words" % blog["site"])
    check("a followed blog's site says so", find(by_text("You follow this blog"), timeout=60) is not None)
    back()
    check("Back returns to Settings", find(by_text("Posts per blog on Home"), timeout=10) is not None)
    # Unsubscribed from, the same site is found and subscribed to again. Its page says when it was followed.
    share(blog["site"])
    tap_text("Open its page", timeout=60)
    if tap_text("Unsubscribe"):
        time.sleep(3)
        share(blog["site"])
        n = find(by_text("Subscribe"), timeout=60)
        check("the site's feed is found", n is not None)
        if n is not None:
            n.tap()
            check("subscribing opens the blog's page", find(by_text("Unsubscribe"), timeout=60) is not None)
    share("only words")
    check("words without an address say so", find(by_text("no web address", exact=False), timeout=10) is not None)
    check("and go to Home", at_home())
    tasks = shell("dumpsys activity activities")
    check("one Rex, not two", len(set(re.findall(r"ActivityRecord\{\w+ u\d+ %s/\.android\.MainActivity" % re.escape(PKG), tasks))) == 1)


def copy_check():
    """The weekly copy of the settings (M8), last: it ends by emptying Rex and restoring from the copy, as on a new
    phone. Its lines start with "copy:"; no pictures. The files hold only the five public blogs."""
    def check(what, ok):
        note("copy: %s: %s%s" % (what, "ok" if ok else "FAILED", "" if ok else "; on screen %s" % labels()[:25]))
        return ok

    folder = "/sdcard/Documents/Rex"
    current, previous = folder + "/rex-settings.json", folder + "/rex-settings-previous.json"

    def read(path):
        return shell("cat %s 2>/dev/null" % path)

    def feeds(text):
        try:
            return sorted(s["feedUrl"] for s in json.loads(text)["subscriptions"])
        except (ValueError, KeyError):
            return None

    def to_switch():
        """The weekly copy's switch, near the end of Settings. Tried again when Settings was slow to open."""
        for _ in range(3):
            settings_end()
            n = near("Keep a weekly copy", up=True)
            if n:
                return n
            note("copy: the switch wasn't found; on screen %s" % labels()[:12])
        return None

    def use_folder():
        """Android's folder picker, opened in Documents: into Rex, Use this folder, Allow."""
        if find(by_text("Use this folder", exact=False), timeout=15) is None:
            return check("the folder picker opens", False)
        tap_text("Rex", timeout=10)
        ok = tap_text("Use this folder", exact=False)
        # The button, not the question above it, which starts with the same word
        allow = find(lambda n: n.label().lower() == "allow", timeout=10)
        if allow is None:
            note("copy: Android didn't ask to allow the folder: %s" % labels()[:15])
            return False
        allow.tap()
        time.sleep(4)
        return ok

    shell("mkdir -p %s" % folder)
    n = to_switch()
    if not check("the switch is in Settings", n is not None):
        return
    n.tap(); time.sleep(3)
    use_folder()
    check("the line says the first copy was made", find(by_text("Last copy: today"), timeout=15) is not None)
    first = read(current)
    check("the copy lists the blogs", len(feeds(first) or []) == len(PLAN["blogs"]))
    check("no copy before it yet", read(previous) == "")
    jobs = shell("dumpsys jobscheduler %s" % PKG)
    check("a job waits for the phone to be idle", "IDLE" in jobs)

    # Restarted, Rex still has the folder. Switched off it forgets it, so switching on asks again
    shell("am force-stop %s" % PKG)
    shell("am start -n %s/.android.MainActivity" % PKG)
    time.sleep(8)
    n = to_switch()
    check("still on after a restart", find(by_text("Last copy: today"), timeout=5) is not None)
    if n is not None:
        n.tap(); time.sleep(2)
        check("switched off, the line goes", find(by_text("Last copy", exact=False), timeout=3) is None)
        held = shell("dumpsys activity permissions | grep -i 'documents/tree' | grep -c %s" % PKG).strip()
        note("copy: folder permissions still listed after switching off: %s" % held)
        n = find(by_text("Keep a weekly copy"), timeout=5) or n  # the list may have moved up
        n.tap(); time.sleep(3)
        use_folder()
        check("on again, the copy before is kept", read(previous) == first and read(current) not in ("", first))

    # A new phone: Rex emptied, then set up from the copy
    wanted = feeds(read(current))
    shell("pm clear %s" % PKG)
    shell("am start -n %s/.android.MainActivity" % PKG)
    if not tap_text("Start on this phone", timeout=60):
        return check("the first screen", False)
    tap_text("Shelf"); tap_text("Next")
    if tap_text("Import Rex settings"):
        time.sleep(4)
        # The picker opens in Recent or where it was last; the copy is in Documents/Rex
        if find(by_text("rex-settings.json"), timeout=8) is None:
            roots = find(lambda x: x.desc in ("Show roots", "Show root"), timeout=5)
            if roots:
                roots.tap(); time.sleep(2)
            d = find(lambda x: x.label().startswith("sdk_gphone") or x.label() in ("Documents", "Internal storage"), timeout=8)
            if d:
                d.tap(); time.sleep(3)
            for step in ("Documents", "Rex"):
                d = find(by_text(step), timeout=4)
                if d:
                    d.tap(); time.sleep(3)
        check("the picker lists the copy", tap_text("rex-settings.json"))
    # "Added 5 blogs" passes in a few seconds, sooner than a slow emulator may look: Home with the blogs on it counts too
    added, titles = "Added %d blogs" % len(PLAN["blogs"]), [b["title"].lower() for b in PLAN["blogs"]]
    check("the blogs are back", find(lambda n: added in n.label() or n.label().lower() in titles, timeout=40) is not None)
    n = to_switch()
    check("and the weekly copy is off on the new phone", n is not None and find(by_text("Last copy", exact=False), timeout=3) is None)
    if n is not None:
        n.tap(); time.sleep(3)
        use_folder()
        time.sleep(2)
        check("a copy of the restored Rex lists the same blogs", wanted is not None and feeds(read(current)) == wanted)
        sharing_check(current, read)


def sharing_check(current, read):
    """Levels and rules shared through the copy's folder (M8 Part 3), with the copy just switched on. Another device
    is played by this script: it changes the file as a sync tool would bring it. Lines start with "sharing:"."""
    def check(what, ok):
        note("sharing: %s: %s%s" % (what, "ok" if ok else "FAILED", "" if ok else "; on screen %s" % labels()[:25]))
        return ok

    def data():
        try:
            return json.loads(read(current))
        except ValueError:
            return {}

    def level(title):
        return next((b["level"] for b in data().get("blogs", []) if b["title"] == title), None)

    n = near("Share levels and rules through this folder")
    if not check("the switch is under the weekly copy", n is not None):
        return
    n.tap()
    check("it says it shared", find(by_text("Shared ", exact=False), timeout=20) is not None)
    shell("input swipe 540 1500 540 1100 400"); time.sleep(1)
    shot_to("10-sharing")

    # A level changed here is in the file about 30 seconds later
    mine, theirs = PLAN["readerBlog"], next(b["title"] for b in PLAN["blogs"] if b["title"] != PLAN["readerBlog"])
    before = {t: level(t) for t in (mine, theirs)}
    home()
    tap_text("Levels"); time.sleep(2)
    b = find(by_text(mine), timeout=10)
    if not check("the blog is on Levels", b is not None):
        return
    min((x for x in nodes() if x.label() == mine), key=lambda x: (x.box[2] - x.box[0]) * (x.box[3] - x.box[1])).tap()
    time.sleep(3); to_top()
    tap_text("Level"); tap_text("Quiet" if before[mine] != "quiet" else "Shelf")
    want = "quiet" if before[mine] != "quiet" else "shelf"
    end = time.time() + 60
    while time.time() < end and level(mine) != want:
        time.sleep(3)
    check("a level changed here reaches the file (%s, from %s)" % (level(mine), before[mine]), level(mine) == want)

    # Left with a change just made, Rex writes it on the way out
    tap_text("Always load full article")
    shell("input keyevent 3"); time.sleep(6)
    full = next((x for x in data().get("blogs", []) if x["title"] == mine), {})
    check("leaving Rex writes what changed a moment ago", full.get("fullAt") is not None)

    # The theme, tapped in Settings, goes the same way
    shell("am start -n %s/.android.MainActivity" % PKG); time.sleep(5)
    settings_end()
    n = near("Sepia", up=True, tries=16)
    if n is not None:
        n.tap(); time.sleep(2)
    shell("input keyevent 3"); time.sleep(6)
    display = data().get("display", {})
    check("a theme chosen here is in the file (%s)" % display.get("theme"),
          display.get("theme") == "sepia" and "theme" in display.get("changed", {}))

    # Another device moves the other blog, adds a rule and chooses a theme and three posts per blog
    d = data()
    now = int(shell("date +%s").strip() or 0) * 1000
    moved = "digest" if before[theirs] != "digest" else "quiet"
    for x in d["blogs"]:
        if x["title"] == theirs:
            x.update(level=moved, setByHand=True, levelAt=now, levelBy="f" * 16)
    d["rules"].append({"kind": "title", "value": "zzz from another device", "createdAt": now, "at": now, "by": "f" * 16})
    d["display"].update(theme="gruvbox-dark", postsPerBlog=3)
    d["display"].setdefault("changed", {}).update({k: {"at": now, "by": "f" * 16} for k in ("theme", "postsPerBlog")})
    d["device"] = "f" * 16
    changed = os.path.join(OUT, "changed.json")
    with open(changed, "w") as f:
        json.dump(d, f)
    adb("push", changed, current)
    os.remove(changed)
    shell("am start -n %s/.android.MainActivity" % PKG); time.sleep(8)
    home(); time.sleep(3)
    shot_to("11-shared-home")
    tap_text("Settings"); time.sleep(1)
    three = near("3", tries=6)
    check("its three posts per blog are here", three is not None and
          any(x.on and x.box[0] <= three.cx <= x.box[2] and x.box[1] <= three.cy <= x.box[3] for x in nodes()))
    theme = near("Gruvbox Dark", tries=16)
    check("its theme is here", theme is not None and
          any(x.on and x.box[0] <= theme.cx <= x.box[2] and x.box[1] <= theme.cy <= x.box[3] for x in nodes()))
    shot_to("12-shared-theme")
    to_top()
    if scroll_to("Filters"):
        max((x for x in nodes() if x.label() == "Filters"), key=lambda x: x.cy).tap(); time.sleep(3)
    check("its rule is here", find(by_text("zzz from another device", exact=False), timeout=10) is not None)
    home()
    tap_text("Levels"); time.sleep(2)
    row = [x.label() for x in nodes() if x.label()]
    note("sharing: Levels shows %s" % row[:30])
    b = find(by_text(theirs), timeout=10)
    if b is not None:
        min((x for x in nodes() if x.label() == theirs), key=lambda x: (x.box[2] - x.box[0]) * (x.box[3] - x.box[1])).tap()
        time.sleep(3); to_top()
    check("its level is here (%s)" % moved, find(by_text(moved.capitalize()), timeout=10) is not None)
    n = find(by_text("Unsubscribe"), timeout=5)
    check("on the right blog's page", n is not None and any(x.label() == theirs for x in nodes()))
    settings_end()
    near("Share levels and rules through this folder", up=True)
    check("and Settings says changes were taken", find(by_text("Changes from another device taken", exact=False), timeout=10) is not None)
    check("the file holds no key", "apiKey" not in read(current))


def icons_check():
    """Rex emptied and signed in to a Miniflux with made-up blogs: each has its own icon before its name, or its
    letter when it has none or shares one with another site, in light and dark. Lines start with "icons:"."""
    def check(what, ok):
        note("icons: %s: %s%s" % (what, "ok" if ok else "FAILED", "" if ok else "; on screen %s" % labels()[:25]))
        return ok

    if MINIFLUX is None:
        return note("icons: no Miniflux in this run")
    shell("cmd uimode night no")
    shell("pm clear %s" % PKG)
    shell("am start -n %s/.android.MainActivity" % PKG)
    if not check("the first screen", tap_text("Use my Miniflux", timeout=60)):
        return
    for field, text in (("Server address", MINIFLUX["server"]), ("API key", MINIFLUX["key"])):
        tap_text(field)
        shell("input text '%s'" % text)
        time.sleep(1); hide_keyboard()
    tap_text("Sign in")
    own, none = ["The Lantern Post", "Ink and Iron", "Green Star"], ["3 Rivers Review", "On a platform", "Another on it"]
    if not check("signed in, Home shows the blogs", find(by_text(own[0]), timeout=60) is not None):
        return
    time.sleep(10)
    for theme in ("light", "dark"):
        if theme == "dark":
            shell("cmd uimode night yes")
            shell("am force-stop %s" % PKG)
            shell("am start -n %s/.android.MainActivity" % PKG)
            find(by_text(own[0]), timeout=30); time.sleep(5)
            demo_status_bar()
        shot_to("13-icons-%s" % theme)
        seen = marks(own + none)
        for title, m in seen.items():
            note("icons: %s, %s: %s" % (theme, title, m))
        if not check("%s: all six are on screen" % theme, len(seen) == 6):
            continue
        check("%s: the names start at one edge" % theme, len({m["nameLeft"] for m in seen.values()}) == 1)
        check("%s: each mark is level with its name, and square" % theme, all(
            abs(m["box"][1] + m["box"][3]) <= 4 and abs((m["box"][2] - m["box"][0]) - (m["box"][3] - m["box"][1])) <= 2
            for m in seen.values()))
        for title in ("The Lantern Post", "Green Star"):
            check("%s: %s has its coloured icon" % (theme, title), seen[title]["tint"] > 90 and seen[title]["ink"] > 0.8)
        # A black drawing on nothing: seen on the dark theme too, and with nothing put behind it
        check("%s: Ink and Iron's ring shows, on no ground" % theme, seen["Ink and Iron"]["apart"] > 60 and seen["Ink and Iron"]["ink"] < 0.8)
        for title in none:
            check("%s: %s has its letter" % (theme, title), seen[title]["tint"] < 60 and seen[title]["ink"] > 0.8)


def main():
    shell("settings put global hide_error_dialogs 1")
    demo_status_bar()
    start_rex()
    tour("light")
    shell("cmd uimode night yes")
    shell("am force-stop %s" % PKG)
    time.sleep(3)
    shell("am start -n %s/.android.MainActivity" % PKG)
    time.sleep(10)
    demo_status_bar()
    tour("dark")
    place_check()
    share_check()
    copy_check()
    icons_check()


try:
    main()
except Exception as e:  # report what was reached, and keep the screenshots
    note("stopped: %r" % e)
    subprocess.run(["sh", "-c", "adb exec-out screencap -p > '%s/99-stopped.png'" % OUT], timeout=60)
finally:
    note("screenshots: %d (%s)" % (len(taken), ", ".join(taken)))
    crashes = adb("logcat", "-d", "-s", "AndroidRuntime:E").strip()
    note("crashes: %s" % (crashes[-1500:] or "none"))
    report.close()

if len(taken) < 18:  # 9 screens in light and dark; fail the run so a short set is not missed
    sys.exit("only %d of 18 screenshots were taken" % len(taken))
