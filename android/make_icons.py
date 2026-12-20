"""Draws the launcher icon: a deep-blue disc with a red-to-violet band (dicyanin's passband)."""
import os
import sys
from PIL import Image, ImageDraw

SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
res = sys.argv[1]
big = 768
img = Image.new("RGBA", (big, big), (0, 0, 0, 0))
d = ImageDraw.Draw(img)
d.ellipse((16, 16, big - 16, big - 16), fill=(10, 15, 46, 255))
band = Image.new("RGBA", (big, big), (0, 0, 0, 0))
bd = ImageDraw.Draw(band)
stops = [(70, 40, 200), (120, 60, 230), (170, 40, 120), (200, 30, 40)]
for x in range(big):
    t = x / (big - 1) * (len(stops) - 1)
    i = min(int(t), len(stops) - 2)
    f = t - i
    c = tuple(int(stops[i][k] + (stops[i + 1][k] - stops[i][k]) * f) for k in range(3))
    bd.line([(x, big * 0.40), (x, big * 0.60)], fill=c + (255,))
mask = Image.new("L", (big, big), 0)
ImageDraw.Draw(mask).ellipse((16, 16, big - 16, big - 16), fill=255)
img.paste(band, (0, 0), Image.composite(band, Image.new("RGBA", (big, big)), mask).split()[3])
d.ellipse((big * 0.36, big * 0.36, big * 0.64, big * 0.64), outline=(233, 236, 255, 255), width=18)
for name, px in SIZES.items():
    out = os.path.join(res, "mipmap-" + name)
    os.makedirs(out, exist_ok=True)
    img.resize((px, px), Image.LANCZOS).save(os.path.join(out, "ic_launcher.png"))
