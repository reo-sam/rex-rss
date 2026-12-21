"""Screenshots job only: starts Rex on an emulator in "Start on this phone" mode from the settings file
blogs.py wrote, lets it fetch the five blogs, and saves screenshots of its main screens in light and dark
with a fixed, clean status bar. Notes go to <out>/report.txt.

Usage: drive.py <apk> <settings file> <plan.json> <out dir>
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


def tour(theme):
    p = PLAN
    home(); to_top()
    shot("01-home", theme)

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


def listen_check():
    """M7 Part 3.1, not a screenshot for the listing: with the Listen button on, Listen pressed in the middle
    of the reader's post starts at the first paragraph on screen. Notes what the web view's find of the
    paragraph marks answered (the RexListen log line, numbers only) and saves the screen before and after."""
    home()
    if not tap_text("Settings"):
        return
    s = scroll_to("Listen button", exact=False)
    if s is None:
        note("listen check: no Listen button switch in Settings: %s" % labels()[:25])
        return
    s.tap()
    time.sleep(2)
    home()
    if not tap_text("Levels"):
        return
    b = find(by_text(PLAN["readerBlog"]), timeout=10)
    if b is None:
        note("listen check: Levels doesn't list %r" % PLAN["readerBlog"])
        return
    min((n for n in nodes() if n.label() == PLAN["readerBlog"]),
        key=lambda n: (n.box[2] - n.box[0]) * (n.box[3] - n.box[1])).tap()
    time.sleep(4)
    to_top()
    post = find(by_text(short(PLAN["readerPost"], 24), exact=False), timeout=15)
    if post is None:
        note("listen check: the blog page doesn't list %r" % PLAN["readerPost"])
        return
    post.tap()
    time.sleep(8)
    swipe_up(5)
    # A short pull back down brings the reader's bar up again
    shell("input swipe 540 1100 540 1250 400")
    time.sleep(3)
    shot("10-listen-before", "dark")
    button = find(lambda n: n.desc == "Listen", timeout=10)
    if button is None:
        note("listen check: no Listen button in the reader: %s" % labels()[:25])
        return
    button.tap()
    time.sleep(5)
    shot("11-listen-after", "dark")
    # Further down, from the button again (Listen, or Play when paused and scrolled), for a second answer
    swipe_up(8)
    shell("input swipe 540 1100 540 1250 400")
    time.sleep(3)
    again = find(lambda n: n.desc in ("Listen", "Play", "Pause"), timeout=10)
    if again is not None:
        if again.desc == "Pause":
            again.tap(); time.sleep(2)
            swipe_up(1); shell("input swipe 540 1100 540 1250 400"); time.sleep(3)
            again = find(lambda n: n.desc in ("Listen", "Play"), timeout=10)
        if again is not None:
            again.tap()
            time.sleep(5)
    note("listen check: %s" % (adb("logcat", "-d", "-s", "RexListen:I").strip()[-600:] or "no RexListen line"))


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
    try:
        listen_check()
    except Exception as e:  # the listing's screenshots are taken; this check only reports
        note("listen check stopped: %r" % e)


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
