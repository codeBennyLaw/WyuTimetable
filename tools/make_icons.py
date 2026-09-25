"""One-off generator: convert wyu_favicon.ico into launcher icons.

Run: uv run --with pillow python tools/make_icons.py <project-root>
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw

root = Path(sys.argv[1]).resolve()
ico_path = root / "wyu_favicon.ico"
res = root / "app" / "src" / "main" / "res"

im = Image.open(ico_path)
frame_count = 0
while True:
    frame_count += 1
    try:
        im.seek(im.tell() + 1)
    except EOFError:
        break

best = None
best_area = 0
for index in range(frame_count):
    im.seek(index)
    frame = im.convert("RGBA")
    area = frame.size[0] * frame.size[1]
    if area > best_area:
        best_area = area
        best = frame.copy()
src = best

densities = [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]
for name, size in densities:
    folder = res / f"mipmap-{name}"
    folder.mkdir(parents=True, exist_ok=True)
    icon = src.resize((size, size), Image.LANCZOS)
    icon.save(folder / "ic_launcher.png")
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, size, size), fill=255)
    rounded = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    rounded.paste(icon, (0, 0), mask)
    rounded.save(folder / "ic_launcher_round.png")

nodpi = res / "drawable-nodpi"
nodpi.mkdir(parents=True, exist_ok=True)
canvas = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
inner = int(432 * 0.66)
canvas.paste(src.resize((inner, inner), Image.LANCZOS), ((432 - inner) // 2, (432 - inner) // 2))
canvas.save(nodpi / "ic_launcher_foreground.png")

(res / "mipmap-anydpi-v26").mkdir(parents=True, exist_ok=True)
adaptive = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
"""
(res / "mipmap-anydpi-v26" / "ic_launcher.xml").write_text(adaptive, encoding="utf-8")
(res / "mipmap-anydpi-v26" / "ic_launcher_round.xml").write_text(adaptive, encoding="utf-8")

(res / "values" / "ic_launcher_background.xml").write_text(
    """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_background">#176B87</color>
</resources>
""",
    encoding="utf-8",
)
print("icons generated from", ico_path, "frames:", frame_count, "source:", src.size)
