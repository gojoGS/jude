#!/usr/bin/env python3
"""Wave-J icon variations: the tall middle waveform bar is a geometric j.

Constraints for every variant:
- The j is a monoline geometric lowercase j with a true semicircular hook.
- The j stroke thickness equals the waveform bar thickness within that icon.
"""
import subprocess
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

OUT = Path(__file__).parent / "wave-j-variations"
SVG = OUT / "svg"
PNG = OUT / "png"
SVG.mkdir(parents=True, exist_ok=True)
PNG.mkdir(parents=True, exist_ok=True)

CREAM = "#F1E7D4"
SURFACE = "#FFF7E7"
DENIM = "#3F607D"
INK = "#2E251D"
MARIGOLD = "#F2C868"
GOLD_DARK = "#D99A33"
RIM = "#B07D2D"
TERRACOTTA = "#A24E2E"

HEAD = (
    '<svg xmlns="http://www.w3.org/2000/svg" width="512" height="512" '
    'viewBox="0 0 512 512">\n'
)


def bars_svg(bars, color=DENIM):
    return "".join(
        f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{w / 2}" fill="{color}"/>'
        for x, y, w, h in bars
    )


def icon(
    *,
    bg=CREAM,
    fg=DENIM,
    dot=(MARIGOLD, RIM),
    thickness,
    stem_x,
    stem_top,
    hook_cy,
    hook_r,
    bars,
    dot_cx,
    dot_cy,
    dot_r,
    sun_dot=False,
    sun_rays=10,
):
    # All bars must share the j thickness.
    for x, y, w, h in bars:
        assert w == thickness, f"bar width {w} != j thickness {thickness}"
    if sun_dot:
        rays = []
        for i in range(sun_rays):
            angle = i * (360 / sun_rays)
            rays.append(
                f'<rect x="{dot_cx - dot_r * 0.17:.1f}" y="{dot_cy - dot_r * 1.62:.1f}" '
                f'width="{dot_r * 0.34:.1f}" height="{dot_r * 0.52:.1f}" '
                f'rx="{dot_r * 0.17:.1f}" fill="{dot[0]}" '
                f'transform="rotate({angle:.1f} {dot_cx} {dot_cy})"/>'
            )
        dot_svg = (
            "".join(rays)
            + f'<circle cx="{dot_cx}" cy="{dot_cy}" r="{dot_r}" fill="{dot[0]}" '
            f'stroke="{dot[1]}" stroke-width="6"/>'
            + f'<circle cx="{dot_cx}" cy="{dot_cy}" r="{dot_r * 0.42:.1f}" fill="{bg}"/>'
        )
    else:
        dot_svg = (
            f'<circle cx="{dot_cx}" cy="{dot_cy}" r="{dot_r}" fill="{dot[0]}" '
            f'stroke="{dot[1]}" stroke-width="6"/>'
        )
    # Monoline geometric j: vertical stem tangent to a semicircular bottom hook.
    end_x = stem_x - 2 * hook_r
    path = (
        f"M{stem_x} {stem_top} V {hook_cy} "
        f"A {hook_r} {hook_r} 0 0 1 {end_x} {hook_cy}"
    )
    return f'''{HEAD}
  <rect width="512" height="512" fill="{bg}"/>
  <g>{bars_svg(bars, fg)}</g>
  <path d="{path}" fill="none" stroke="{fg}" stroke-width="{thickness}" stroke-linecap="round"/>
  {dot_svg}
</svg>
'''


VARIANTS = {
    # Final: dense designed waveform around the j in the night colorway.
    # The bars immediately left and right of the j are mirrored (same x-offset,
    # y and height). The second bar from the left is taller than the third.
    "v6-dense-night": dict(
        bg=DENIM, fg=SURFACE, dot=(MARIGOLD, RIM),
        thickness=22, stem_x=256, stem_top=172, hook_cy=326, hook_r=28,
        bars=[
            (100, 203, 22, 58), (146, 160, 22, 144), (190, 173, 22, 118),
            (300, 173, 22, 118), (346, 134, 22, 196), (391, 191, 22, 82),
        ],
        dot_cx=256, dot_cy=130, dot_r=28,
    ),
}

for name, spec in VARIANTS.items():
    svg = icon(**spec)
    (SVG / f"{name}.svg").write_text(svg)
    subprocess.run(
        ["rsvg-convert", "-w", "512", "-h", "512", str(SVG / f"{name}.svg"),
         "-o", str(PNG / f"{name}.png")],
        check=True,
    )

# Monochrome previews.
for name in VARIANTS:
    im = Image.open(PNG / f"{name}.png").convert("RGB")
    bg = im.getpixel((2, 2))
    mono = Image.new("RGBA", im.size, (255, 255, 255, 0))
    px, mpx = im.load(), mono.load()
    for y in range(im.height):
        for x in range(im.width):
            r, g, b = px[x, y]
            if abs(r - bg[0]) + abs(g - bg[1]) + abs(b - bg[2]) > 60:
                mpx[x, y] = (255, 255, 255, 235)
    mono.save(PNG / f"{name}-mono.png")

# Single comparison panel.
names = list(VARIANTS)
W, H = 640, 560
sheet = Image.new("RGB", (W, H), "#E7DFD0")
draw = ImageDraw.Draw(sheet)
font = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 24)
small = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 16)

for name in names:
    label = name.replace("-", " ")
    draw.text((36, 24), label, fill=INK, font=font)

    big = Image.open(PNG / f"{name}.png").convert("RGB").resize((300, 300), Image.LANCZOS)
    mask = Image.new("L", (300, 300), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, 299, 299), radius=68, fill=255)
    sheet.paste(big, (36, 76), mask)

    circ = Image.new("L", (144, 144), 0)
    ImageDraw.Draw(circ).ellipse((0, 0, 143, 143), fill=255)
    cimg = Image.open(PNG / f"{name}.png").convert("RGB").resize((144, 144), Image.LANCZOS)
    sheet.paste(cimg, (392, 76), circ)
    draw.text((392, 224), "circle", fill="#5A4E40", font=small)

    p96 = Image.open(PNG / f"{name}.png").convert("RGB").resize((96, 96), Image.LANCZOS)
    p48 = Image.open(PNG / f"{name}.png").convert("RGB").resize((48, 48), Image.LANCZOS)
    draw.rounded_rectangle((392, 266, 488, 362), radius=18, fill="#D9CFBC")
    sheet.paste(p96, (392, 266))
    draw.text((392, 366), "96", fill="#5A4E40", font=small)
    draw.rounded_rectangle((514, 290, 562, 338), radius=10, fill="#D9CFBC")
    sheet.paste(p48, (514, 290))
    draw.text((514, 342), "48", fill="#5A4E40", font=small)

    mono = Image.open(PNG / f"{name}-mono.png").convert("RGBA").resize((96, 96), Image.LANCZOS)
    dark = Image.new("RGBA", mono.size, (0, 0, 0, 0))
    dpx, mpx = dark.load(), mono.load()
    for y in range(mono.height):
        for x in range(mono.width):
            a = mpx[x, y][3]
            if a:
                dpx[x, y] = (43, 74, 100, a)
    draw.rounded_rectangle((130, 426, 262, 530), radius=22, fill="#2B3A45")
    sheet.paste(mono, (148, 438), mono)
    draw.rounded_rectangle((296, 426, 428, 530), radius=22, fill="#D8E4EA")
    sheet.paste(dark, (314, 438), dark)
    draw.text((130, 534), "themed mono (dark / light)", fill="#5A4E40", font=small)

sheet.save(OUT / "preview-sheet.png")
print("wrote", OUT / "preview-sheet.png")
