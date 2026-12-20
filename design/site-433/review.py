from pathlib import Path
import sys

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent
OUT = ROOT.parents[1] / "site-432-review" / "445"
prefix, width, height, columns = sys.argv[1], *map(int, sys.argv[2:])
files = sorted(OUT.glob(f"{prefix}*.png"))
if not files:
    raise SystemExit(f"no screenshots match {prefix!r} in {OUT}")
rows = (len(files) + columns - 1) // columns
sheet = Image.new("RGB", (width * columns, (height + 24) * rows), "#dedbd5")
draw = ImageDraw.Draw(sheet)
for index, path in enumerate(files):
    image = Image.open(path).convert("RGB")
    image.thumbnail((width - 8, height - 8))
    x, y = index % columns * width, index // columns * (height + 24)
    sheet.paste(image, (x + (width - image.width) // 2, y))
    draw.text((x + 4, y + height), path.stem, fill="#302318")
sheet.save(OUT / "review.jpg", quality=90)
