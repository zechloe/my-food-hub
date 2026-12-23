"""Prints small copies of the test screenshots into the log."""
import base64, io, pathlib
from PIL import Image

for f in sorted(pathlib.Path("screens").glob("*.png")):
    im = Image.open(f).convert("RGB")
    im.thumbnail((2700, 700) if "open" in f.stem else (420, 1000))
    b = io.BytesIO()
    im.save(b, "JPEG", quality=70)
    print("SHOT", f.stem, base64.b64encode(b.getvalue()).decode())
