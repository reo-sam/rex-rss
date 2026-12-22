"""Writes every Rex icon from rex_icon.py's one geometry. Needs: pip install cairosvg pillow.
Run from the repository root: python3 tools/icon/make_icons.py"""
import io, os, sys
sys.path.insert(0, os.path.dirname(__file__))
import rex_icon as R
import cairosvg
from PIL import Image, ImageDraw

res = "androidApp/src/main/res"
def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    open(path, "w").write(text)

# Android adaptive icon (API 26+; Rex needs 29): cream background, the mark in front, and a one-colour
# version Android 13 tints for themed icons
write(f"{res}/drawable/ic_launcher_foreground.xml", R.vector(R.BLUE, R.ORANGE))
write(f"{res}/drawable/ic_launcher_monochrome.xml", R.vector("#FF000000", "#FF000000"))
write(f"{res}/values/ic_launcher_background.xml",
      f'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background">{R.CREAM}</color>\n</resources>\n')
adaptive = ('<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '    <background android:drawable="@color/ic_launcher_background" />\n'
            '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
            '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n</adaptive-icon>\n')
write(f"{res}/mipmap-anydpi-v26/ic_launcher.xml", adaptive)
write(f"{res}/mipmap-anydpi-v26/ic_launcher_round.xml", adaptive)

# Desktop: the visible 72 units of the canvas as a rounded square
def square_png(px):
    svg = R.svg().replace('viewBox="0 0 108 108"', 'viewBox="18 18 72 72"')
    return Image.open(io.BytesIO(cairosvg.svg2png(bytestring=svg.encode(), output_width=px * 4, output_height=px * 4)))

def desktop_png(px):
    img = square_png(px).convert("RGBA")
    mask = Image.new("L", img.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, img.size[0] - 1, img.size[1] - 1], radius=img.size[0] * 14 // 72, fill=255)
    img.putalpha(mask)
    return img.resize((px, px), Image.LANCZOS)

big = desktop_png(512)
big.save("desktopApp/icons/rex.png")
big.save("desktopApp/src/main/resources/rex.png")
desktop_png(256).save("desktopApp/icons/rex.ico", sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])

# iPhone: the same visible square, opaque and unrounded, since iOS draws its own rounded corners
os.makedirs("iosApp/iosApp/Assets.xcassets/AppIcon.appiconset", exist_ok=True)
square_png(1024).convert("RGB").resize((1024, 1024), Image.LANCZOS).save("iosApp/iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon.png")
# The same square on the lock screen while a post is read aloud
os.makedirs("iosApp/iosApp/Assets.xcassets/ListenArtwork.imageset", exist_ok=True)
square_png(512).convert("RGB").resize((512, 512), Image.LANCZOS).save("iosApp/iosApp/Assets.xcassets/ListenArtwork.imageset/ListenArtwork.png", optimize=True)
print("icons written")
