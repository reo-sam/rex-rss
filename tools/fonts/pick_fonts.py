"""Pick the reader's bundled fonts from Fontsource packages: WOFF2, weight axis only, Latin, Latin Extended and Greek.

Usage: download and unpack the packages into one folder, then
    npm pack @fontsource-variable/literata @fontsource-variable/source-sans-3 \
             @fontsource-variable/atkinson-hyperlegible-next @fontsource-variable/source-code-pro
    (unpack each .tgz into a folder named as in FAMILIES below)
    python3 tools/fonts/pick_fonts.py <that folder> androidApp/src/main/assets/fonts
It copies the chosen files and writes faces.json beside the output folder; paste those entries into
FONT_FACES in shared/src/commonMain/kotlin/io/github/reosam/rex/ui/ReaderHtml.kt.
"""
import re, sys, os, shutil, json
SUBSETS = ["latin", "latin-ext", "greek"]
FAMILIES = [  # (package dir, css family name we use, file prefix, styles)
    ("fontsource-variable-literata-5.3.1", "Literata", "literata", ["normal", "italic"]),
    ("fontsource-variable-source-sans-3-5.3.2", "Source Sans 3", "source-sans-3", ["normal", "italic"]),
    ("fontsource-variable-atkinson-hyperlegible-next-5.3.1", "Atkinson Hyperlegible Next", "atkinson-hyperlegible-next", ["normal", "italic"]),
    ("fontsource-variable-source-code-pro-5.3.2", "Source Code Pro", "source-code-pro", ["normal"]),
]
src_root, out_dir = sys.argv[1], sys.argv[2]
os.makedirs(out_dir, exist_ok=True)
faces = []
total = 0
for pkg, family, prefix, styles in FAMILIES:
    for style in styles:
        css = open(os.path.join(src_root, pkg, "package", "wght.css" if style == "normal" else "wght-italic.css")).read()
        for block in re.findall(r"@font-face \{(.*?)\}", css, re.S):
            fname = re.search(r"files/([^)]+\.woff2)", block).group(1)
            sub = re.match(rf"{re.escape(prefix)}-(.+)-wght-{style}\.woff2", fname).group(1)
            if sub not in SUBSETS:
                continue
            weight = re.search(r"font-weight: ([^;]+);", block).group(1)
            rng = re.search(r"unicode-range: ([^;]+);", block).group(1)
            shutil.copy(os.path.join(src_root, pkg, "package", "files", fname), os.path.join(out_dir, fname))
            total += os.path.getsize(os.path.join(out_dir, fname))
            faces.append((family, fname, style, weight, rng))
print(json.dumps({"total_kb": total // 1024, "files": len(faces)}))
with open(os.path.join(out_dir, "..", "faces.json"), "w") as fh:
    json.dump(faces, fh)
