#!/usr/bin/env python3
"""Regenerate every Reader logo asset from the Universal Docs 4-sheet mark.

The geometry below is Karn's logo kit (Reader_Kit_24_05ot.zip): four fanned
sheets, red, yellow, green, and a blue front sheet with a folded corner and
four text lines, in a 512-unit space. This script bakes that one drawing into
every place the logo appears, so a redraw is one rerun, not a hunt:

- app/src/main/res/drawable/ic_brand.xml          white tile, light theme
- app/src/main/res/drawable-night/ic_brand.xml    dark tile, dark theme
- app/src/main/res/drawable/ic_launcher_foreground.xml   adaptive foreground
- app/src/main/res/drawable/ic_launcher_monochrome.xml   themed icon, one tone
- app/src/main/res/drawable/ic_notification.xml          status bar, one tone
- app/src/debug/res/drawable/ic_launcher_foreground.xml  debug wireframe
- app/src/main/res/mipmap-*/ic_launcher*.png             legacy densities
- icon/reader-logo-*.png                                 repo / README art
- screenshots/icon-*.png                                 size and mask proofs

The adaptive background colour lives in values/colors.xml (white) and
values-night/colors.xml (dark slate), so the launcher tile follows the theme
where the launcher re-resolves icon resources at night, and the in-app brand
row always does through drawable-night.

Needs Pillow for the PNGs. The vectors are plain text.
"""

import math
import os

from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# Kit palette.
RED = "#EA4335"
YELLOW = "#FBBC04"
GREEN = "#34A853"
BLUE = "#4285F4"
FOLD = "#1967D2"
LINES = "#F4F8FE"
SHADOW_ALPHA = 0.14


# --- affine transforms: uniform scale, rotation, translation only -----------
# Every kit transform is of that shape, which keeps arcs circular: a baked
# arc only needs its radius scaled and its x-axis rotation turned.

class Affine:
    def __init__(self, a=1.0, b=0.0, c=0.0, d=1.0, e=0.0, f=0.0):
        self.a, self.b, self.c, self.d, self.e, self.f = a, b, c, d, e, f

    def __mul__(self, other):
        """self after other: apply other first, then self."""
        return Affine(
            self.a * other.a + self.b * other.c,
            self.a * other.b + self.b * other.d,
            self.c * other.a + self.d * other.c,
            self.c * other.b + self.d * other.d,
            self.a * other.e + self.b * other.f + self.e,
            self.c * other.e + self.d * other.f + self.f,
        )

    def point(self, x, y):
        return (self.a * x + self.b * y + self.e,
                self.c * x + self.d * y + self.f)

    @property
    def scale(self):
        return math.hypot(self.a, self.c)

    @property
    def rotation(self):
        return math.degrees(math.atan2(self.c, self.a))


def translate(tx, ty):
    return Affine(e=tx, f=ty)


def scale_about(s, cx, cy):
    return translate(cx, cy) * Affine(a=s, d=s) * translate(-cx, -cy)


def rotate(deg):
    r = math.radians(deg)
    return Affine(a=math.cos(r), b=-math.sin(r), c=math.sin(r), d=math.cos(r))


# --- shapes ------------------------------------------------------------------
# A shape is (segments, fill, alpha). Segments are M/L/A/Z tuples in sheet
# space; A is (radius, large-arc, sweep, x, y), circular arcs only.

def rounded_rect(x, y, w, h, r):
    return [
        ("M", x + r, y), ("L", x + w - r, y), ("A", r, 0, 1, x + w, y + r),
        ("L", x + w, y + h - r), ("A", r, 0, 1, x + w - r, y + h),
        ("L", x + r, y + h), ("A", r, 0, 1, x, y + h - r),
        ("L", x, y + r), ("A", r, 0, 1, x + r, y), ("Z",),
    ]


BLUE_SHEET = [
    ("M", 24, 0), ("L", 164, 0), ("L", 226, 62), ("L", 226, 270),
    ("A", 24, 0, 1, 202, 294), ("L", 24, 294), ("A", 24, 0, 1, 0, 270),
    ("L", 0, 24), ("A", 24, 0, 1, 24, 0), ("Z",),
]
BLUE_FOLD = [
    ("M", 164, 0), ("L", 164, 40), ("A", 22, 0, 0, 186, 62),
    ("L", 226, 62), ("Z",),
]

# (sheet transform, [(segments, fill, alpha, local offset), ...]) in kit order.
SHEETS = [
    (translate(76, 102) * rotate(-14), [
        (rounded_rect(0, 0, 214, 292, 24), RED, 1.0, (0, 0)),
    ]),
    (translate(132, 102) * rotate(-2), [
        (rounded_rect(0, 0, 214, 288, 24), "#000000", SHADOW_ALPHA, (-8, 4)),
        (rounded_rect(0, 0, 214, 288, 24), YELLOW, 1.0, (0, 0)),
    ]),
    (translate(174, 104), [
        (rounded_rect(0, 0, 216, 288, 24), "#000000", SHADOW_ALPHA, (-7, 4)),
        (rounded_rect(0, 0, 216, 288, 24), GREEN, 1.0, (0, 0)),
    ]),
    (translate(216, 114) * rotate(13), [
        (BLUE_SHEET, "#000000", SHADOW_ALPHA, (-7, 6)),
        (BLUE_SHEET, BLUE, 1.0, (0, 0)),
        (BLUE_FOLD, FOLD, 1.0, (0, 0)),
        (rounded_rect(34, 138, 158, 15, 7.5), LINES, 1.0, (0, 0)),
        (rounded_rect(34, 171, 158, 15, 7.5), LINES, 1.0, (0, 0)),
        (rounded_rect(34, 204, 158, 15, 7.5), LINES, 1.0, (0, 0)),
        (rounded_rect(34, 237, 98, 15, 7.5), LINES, 1.0, (0, 0)),
    ]),
]

# The kit's inner mark transform, shared by every variant.
MARK = scale_about(1.02, 256, 256)


def kit_variant(scale, centre_y):
    """The kit's per-variant outer transform: translate(256 centre_y)
    scale(scale) translate(-256 -256)."""
    return translate(256, centre_y) * Affine(a=scale, d=scale) * translate(
        -256, -256)
# Mark bounding box after MARK, measured from the sheet corners: centre and
# the farthest corner, which is what the adaptive safe zone has to hold.
MARK_CENTRE = (256.1, 250.7)


def mark_shapes(variant):
    """All mark shapes under a variant transform, in drawing order."""
    out = []
    for sheet, shapes in SHEETS:
        for segments, fill, alpha, (ox, oy) in shapes:
            out.append((segments, fill, alpha,
                        variant * MARK * sheet * translate(ox, oy)))
    return out


# --- Android vector output ----------------------------------------------------

def fmt(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def path_data(segments, t):
    parts = []
    for seg in segments:
        if seg[0] in ("M", "L"):
            x, y = t.point(seg[1], seg[2])
            parts.append(f"{seg[0]}{fmt(x)},{fmt(y)}")
        elif seg[0] == "A":
            _, r, large, sweep, ex, ey = seg
            x, y = t.point(ex, ey)
            rr = fmt(r * t.scale)
            parts.append(f"A{rr},{rr} {fmt(t.rotation)} {large} {sweep} "
                         f"{fmt(x)},{fmt(y)}")
        else:
            parts.append("Z")
    return " ".join(parts)


def vector_xml(comment, size, paths):
    body = "\n".join(paths)
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- {comment} -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="{size}dp"
    android:height="{size}dp"
    android:viewportWidth="{size}"
    android:viewportHeight="{size}">
{body}
</vector>
"""


def fill_path(segments, fill, alpha, t, indent="    "):
    a = f'\n{indent}    android:fillAlpha="{fmt(alpha)}"' if alpha < 1 else ""
    return (f'{indent}<path\n{indent}    android:fillColor="{fill}"{a}\n'
            f'{indent}    android:pathData="{path_data(segments, t)}" />')


def brand_vector(dark):
    """The kit tile at full size for the in-app brand row, 512 -> 108."""
    to108 = Affine(a=108 / 512, d=108 / 512)
    tile = rounded_rect(36, 32, 440, 440, 108)
    if dark:
        tile_path = f"""    <path android:pathData="{path_data(tile, to108)}">
        <aapt:attr name="android:fillColor">
            <gradient
                android:startX="{fmt(36 * 108 / 512)}"
                android:startY="{fmt(32 * 108 / 512)}"
                android:endX="{fmt(476 * 108 / 512)}"
                android:endY="{fmt(472 * 108 / 512)}"
                android:type="linear">
                <item android:offset="0" android:color="#272B33" />
                <item android:offset="1" android:color="#15181E" />
            </gradient>
        </aapt:attr>
    </path>"""
        comment = ("Universal Docs 4-sheet logo on the dark tile, for the "
                   "in-app brand row in the dark theme. Generated by "
                   "scripts/make-logo-assets.py; edit that rather than this.")
    else:
        tile_path = (f'    <path\n        android:fillColor="#FFFFFF"\n'
                     f'        android:strokeColor="#E8ECF2"\n'
                     f'        android:strokeWidth="0.32"\n'
                     f'        android:pathData="{path_data(tile, to108)}" />')
        comment = ("Universal Docs 4-sheet logo on the rounded white tile, "
                   "for the in-app brand row in the light theme. Generated "
                   "by scripts/make-logo-assets.py; edit that rather than this.")
    variant = to108 * kit_variant(0.76, 258)
    paths = [tile_path] + [fill_path(s, f, a, t)
                           for s, f, a, t in mark_shapes(variant)]
    return vector_xml(comment, 108, paths)


# Adaptive foreground: the mark alone over the tile-colour background layer.
# Scale puts the farthest sheet corner at 32 of the 33-unit safe radius.
FOREGROUND = translate(54, 54) * Affine(a=0.135, d=0.135) * translate(
    -MARK_CENTRE[0], -MARK_CENTRE[1])


def foreground_vector():
    paths = [fill_path(s, f, a, t) for s, f, a, t in mark_shapes(FOREGROUND)]
    return vector_xml(
        "Universal Docs 4-sheet logo, adaptive icon foreground. The tile "
        "colour is the background layer (@color/ic_launcher_background, "
        "white in light, dark slate at night), so no mask can crop a sheet. "
        "Generated by scripts/make-logo-assets.py; edit that rather than this.",
        108, paths)


def sheet_outlines():
    """Each sheet's own outline, back to front, in sheet space."""
    return [
        (SHEETS[0][0], rounded_rect(0, 0, 214, 292, 24)),
        (SHEETS[1][0], rounded_rect(0, 0, 214, 288, 24)),
        (SHEETS[2][0], rounded_rect(0, 0, 216, 288, 24)),
        (SHEETS[3][0], BLUE_SHEET),
    ]


def monochrome_paths(variant, colour, stroke_width):
    """One tone: back sheets as outlines, front sheet solid with its text
    lines cut out. Solid back sheets would merge into one
    blob under a single tint; outlines keep the fan readable at drawer size.
    """
    paths = []
    for sheet, outline in sheet_outlines()[:3]:
        t = variant * MARK * sheet
        paths.append(
            f'    <path\n        android:strokeColor="{colour}"\n'
            f'        android:strokeWidth="{fmt(stroke_width)}"\n'
            f'        android:strokeLineJoin="round"\n'
            f'        android:pathData="{path_data(outline, t)}" />')
    # Front sheet with holes: one even-odd path, sheet + fold + lines.
    sheet = SHEETS[3][0]
    t = variant * MARK * sheet
    # The folded corner stays solid: cut out, it bites a notch in the
    # sheet's edge instead of reading as a fold.
    holes = [BLUE_SHEET] + [
        rounded_rect(34, y, w, 15, 7.5)
        for y, w in ((138, 158), (171, 158), (204, 158), (237, 98))]
    data = " ".join(path_data(h, t) for h in holes)
    paths.append(
        f'    <path\n        android:fillColor="{colour}"\n'
        f'        android:fillType="evenOdd"\n'
        f'        android:pathData="{data}" />')
    return paths


def monochrome_vector():
    return vector_xml(
        "Universal Docs 4-sheet logo in one colour for themed icons: back "
        "sheets outlined, front sheet solid with its lines cut out. "
        "Generated by scripts/make-logo-assets.py; edit that rather than this.",
        108, monochrome_paths(FOREGROUND, "#000000", 1.6))


def notification_vector():
    variant = translate(12, 12) * Affine(a=0.049, d=0.049) * translate(
        -MARK_CENTRE[0], -MARK_CENTRE[1])
    return vector_xml(
        "Universal Docs 4-sheet logo in one colour for the status bar while "
        "a track plays with the screen off. Generated by "
        "scripts/make-logo-assets.py; edit that rather than this.",
        24, monochrome_paths(variant, "#FFFFFF", 0.9))


def debug_vector():
    """The debug wireframe: same outlines in cyan over the grid background,
    with the dashed safe-zone ring. Debug builds only."""
    paths = []
    for sheet, outline in sheet_outlines():
        t = FOREGROUND * MARK * sheet
        paths.append(
            f'    <path android:strokeColor="#FF7FD3FF"\n'
            f'          android:strokeWidth="1.1"\n'
            f'          android:strokeLineJoin="round"\n'
            f'          android:pathData="{path_data(outline, t)}" />')
    # Text lines on the front sheet, so the wireframe reads as the logo.
    t = FOREGROUND * MARK * SHEETS[3][0]
    for y, w in ((138, 158), (171, 158), (204, 158), (237, 98)):
        paths.append(
            f'    <path android:strokeColor="#FF7FD3FF"\n'
            f'          android:strokeWidth="1.1"\n'
            f'          android:pathData="'
            f'{path_data(rounded_rect(34, y, w, 15, 7.5), t)}" />')
    dashes = []
    for i in range(36):
        a0 = math.radians(i * 10)
        a1 = math.radians(i * 10 + 5)
        dashes.append(
            f"M{54 + 35 * math.cos(a0):.2f},{54 + 35 * math.sin(a0):.2f} "
            f"A35.0,35.0 0 0 1 {54 + 35 * math.cos(a1):.2f},"
            f"{54 + 35 * math.sin(a1):.2f}")
    paths.append(
        '    <!-- The dashed ring. VectorDrawable has no stroke-dasharray, '
        'so the dashes are\n         36 discrete arcs at a 50% duty cycle, '
        'generated rather than typed. -->\n'
        '    <path android:strokeColor="#B37FD3FF"\n'
        '          android:strokeWidth="0.6"\n'
        f'          android:pathData="{" ".join(dashes)}" />')
    return vector_xml(
        "Debug builds only. The Universal Docs mark as a wireframe over the "
        "grid, so a debug install never looks like the release icon. "
        "Generated by scripts/make-logo-assets.py; edit that rather than this.",
        108, paths)


# --- PNG rendering -------------------------------------------------------------
# Shapes are flattened to polygons (arcs sampled) and drawn supersampled.

def flatten(segments, t, arc_steps=24):
    pts = []
    cur = None
    for seg in segments:
        if seg[0] in ("M", "L"):
            cur = t.point(seg[1], seg[2])
            pts.append(cur)
        elif seg[0] == "A":
            _, r, _large, sweep, ex, ey = seg
            end = t.point(ex, ey)
            # Circular arc: centre is r from both ends, on the sweep side.
            mx, my = (cur[0] + end[0]) / 2, (cur[1] + end[1]) / 2
            dx, dy = end[0] - cur[0], end[1] - cur[1]
            chord = math.hypot(dx, dy)
            rr = r * t.scale
            h = math.sqrt(max(rr * rr - (chord / 2) ** 2, 0.0))
            sign = 1 if sweep else -1
            cx = mx - sign * h * dy / chord
            cy = my + sign * h * dx / chord
            a0 = math.atan2(cur[1] - cy, cur[0] - cx)
            a1 = math.atan2(end[1] - cy, end[0] - cx)
            if sweep and a1 < a0:
                a1 += 2 * math.pi
            if not sweep and a1 > a0:
                a1 -= 2 * math.pi
            for i in range(1, arc_steps + 1):
                a = a0 + (a1 - a0) * i / arc_steps
                pts.append((cx + rr * math.cos(a), cy + rr * math.sin(a)))
            cur = end
    return pts


def hex_rgba(colour, alpha=1.0):
    colour = colour.lstrip("#")
    return tuple(int(colour[i:i + 2], 16) for i in (0, 2, 4)) + (
        round(alpha * 255),)


def draw_shapes(img, shapes):
    for segments, fill, alpha, t in shapes:
        layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
        ImageDraw.Draw(layer).polygon(
            flatten(segments, t), fill=hex_rgba(fill, alpha))
        img.alpha_composite(layer)


def render_tile(size, dark=False, fullbleed=False, transparent=False):
    """The kit tile (or bare mark) at size px, supersampled 4x."""
    ss = 4
    img = Image.new("RGBA", (size * ss, size * ss), (0, 0, 0, 0))
    k = size * ss / 512
    to_px = Affine(a=k, d=k)
    if transparent:
        variant = to_px * kit_variant(0.96, 266)
        draw_shapes(img, mark_shapes(variant))
    elif fullbleed:
        ImageDraw.Draw(img).rectangle(
            [0, 0, size * ss, size * ss], fill=(255, 255, 255, 255))
        variant = to_px * kit_variant(0.84, 264)
        draw_shapes(img, mark_shapes(variant))
    else:
        tile = rounded_rect(36, 32, 440, 440, 108)
        if dark:
            # Vertical blend of the kit gradient, masked to the tile.
            grad = Image.linear_gradient("L").resize((size * ss, size * ss))
            top = Image.new("RGBA", img.size, hex_rgba("#272B33"))
            bottom = Image.new("RGBA", img.size, hex_rgba("#15181E"))
            tile_img = Image.composite(bottom, top, grad)
            mask = Image.new("L", img.size, 0)
            ImageDraw.Draw(mask).polygon(flatten(tile, to_px), fill=255)
            img.paste(tile_img, (0, 0), mask)
            ImageDraw.Draw(img).line(
                flatten(tile, to_px) + [flatten(tile, to_px)[0]],
                fill=hex_rgba("#3A404D"), width=max(1, ss))
        else:
            draw_shapes(img, [(tile, "#FFFFFF", 1.0, to_px)])
            ImageDraw.Draw(img).line(
                flatten(tile, to_px) + [flatten(tile, to_px)[0]],
                fill=hex_rgba("#E8ECF2"), width=max(1, ss))
        variant = to_px * kit_variant(0.76, 258)
        draw_shapes(img, mark_shapes(variant))
    return img.resize((size, size), Image.LANCZOS)


def render_adaptive(size, dark=False):
    """What a launcher shows: background colour plus foreground, unmasked."""
    bg = "#1D2129" if dark else "#FFFFFF"
    ss = 4
    img = Image.new("RGBA", (size * ss, size * ss), hex_rgba(bg))
    k = size * ss / 108
    variant = Affine(a=k, d=k) * FOREGROUND
    draw_shapes(img, mark_shapes(variant))
    return img.resize((size, size), Image.LANCZOS)


def circle_crop(img):
    mask = Image.new("L", (img.width * 4, img.height * 4), 0)
    ImageDraw.Draw(mask).ellipse([0, 0, mask.width, mask.height], fill=255)
    mask = mask.resize(img.size, Image.LANCZOS)
    out = Image.new("RGBA", img.size, (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    return out


def font(size, bold=False):
    name = "DejaVuSans-Bold.ttf" if bold else "DejaVuSans.ttf"
    for base in ("/usr/share/fonts/truetype/dejavu/",
                 "/usr/share/fonts/truetype/noto/"):
        path = base + name
        if os.path.exists(path):
            return ImageFont.truetype(path, size)
    return ImageFont.load_default()


def proof_circle():
    """Circle drawer proof: adaptive icon under circle, squircle and rounded
    masks on light and dark grounds, plus the safe-zone ring."""
    W, H = 1080, 1240
    img = Image.new("RGB", (W, H), (242, 239, 229))
    d = ImageDraw.Draw(img)
    icon_light = render_adaptive(432, dark=False)
    icon_dark = render_adaptive(432, dark=True)
    # Top: light ground, circle mask. Bottom left: dark ground circle.
    # Bottom right: squircle. Safe zone ring on the top icon.
    img.paste(circle_crop(icon_light), (60, 60), circle_crop(icon_light))
    cx, cy = 60 + 216, 60 + 216
    r_safe = 216 * 66 / 72
    d.ellipse([cx - r_safe, cy - r_safe, cx + r_safe, cy + r_safe],
              outline=(52, 168, 83), width=4)
    d.ellipse([60, 60, 492, 492], outline=(234, 67, 53), width=4)
    # Unmasked adaptive canvas, small, so the margin is visible.
    img.paste(icon_light.resize((216, 216), Image.LANCZOS), (620, 60))
    d.rectangle([620, 60, 836, 276], outline=(120, 130, 145), width=3)
    d.text((620, 292), "Adaptive canvas\n(unmasked)", fill=(23, 33, 46),
           font=font(30))
    d.text((620, 380), "Circle mask (red),\nsafe zone (green).\n"
           "Every sheet inside.", fill=(23, 33, 46), font=font(30))
    # Dark ground row.
    d.rectangle([0, 560, W, 1060], fill=(16, 21, 27))
    img.paste(circle_crop(icon_dark), (60, 600), circle_crop(icon_dark))
    squircle = icon_dark.copy()
    mask = Image.new("L", (432 * 4, 432 * 4), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [0, 0, mask.width, mask.height], radius=mask.width * 0.30, fill=255)
    squircle.putalpha(mask.resize((432, 432), Image.LANCZOS))
    img.paste(squircle, (588, 600), squircle)
    d.text((60, 1084), "Dark tile in dark, white tile in light.",
           fill=(23, 33, 46), font=font(30))
    d.text((60, 1132), "Circle drawer left, squircle right. "
           "Layout proof, not a device capture.",
           fill=(69, 88, 107), font=font(28))
    return img


def proof_sizes(dark):
    """The tile at large, medium and small sizes on its theme ground."""
    W, H = 1024, 512
    ground = (16, 21, 27) if dark else (242, 239, 229)
    img = Image.new("RGB", (W, H), ground)
    for size, x in ((320, 70), (160, 500), (96, 720), (64, 860), (48, 950)):
        tile = render_tile(size, dark=dark)
        img.paste(tile, (x, (H - size) // 2), tile)
    return img


def proof_small():
    """Actual-pixel small sizes, enlarged with nearest neighbour so the
    pixels Karn's drawer would show are the pixels judged here."""
    sizes = (96, 72, 48, 36, 24, 16)
    W = 1080
    H = 760
    img = Image.new("RGB", (W, H), (255, 255, 255))
    d = ImageDraw.Draw(img)
    d.text((48, 36), "Small sizes, actual pixels enlarged x4 (nearest).",
           fill=(23, 33, 46), font=font(32, bold=True))
    for row, dark in enumerate((False, True)):
        y = 120 + row * 320
        if dark:
            d.rectangle([0, y - 24, W, y + 300], fill=(16, 21, 27))
        x = 48
        for size in sizes:
            tile = render_tile(size, dark=dark)
            big = tile.resize((size * 4, size * 4), Image.NEAREST) \
                if size <= 48 else tile
            img.paste(big, (x, y), big)
            label = f"{size}px"
            d.text((x, y + 210), label,
                   fill=(237, 243, 250) if dark else (23, 33, 46),
                   font=font(28))
            x += max(big.width, 90) + 36
    return img


def write(path, content):
    full = os.path.join(ROOT, path)
    os.makedirs(os.path.dirname(full), exist_ok=True)
    if isinstance(content, Image.Image):
        content.save(full)
    else:
        with open(full, "w", encoding="utf-8") as f:
            f.write(content)
    print("wrote", path)


def main():
    write("app/src/main/res/drawable/ic_brand.xml", brand_vector(dark=False))
    write("app/src/main/res/drawable-night/ic_brand.xml",
          brand_vector(dark=True))
    write("app/src/main/res/drawable/ic_launcher_foreground.xml",
          foreground_vector())
    write("app/src/main/res/drawable/ic_launcher_monochrome.xml",
          monochrome_vector())
    write("app/src/main/res/drawable/ic_notification.xml",
          notification_vector())
    write("app/src/debug/res/drawable/ic_launcher_foreground.xml",
          debug_vector())

    # Legacy launcher PNGs: rounded white tile, and the round variant as a
    # circle of the full-bleed tile. Adaptive icons cover Android 8+; these
    # serve launchers and surfaces that still ask for a bitmap.
    for density, size in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96),
                          ("xxhdpi", 144), ("xxxhdpi", 192)):
        write(f"app/src/main/res/mipmap-{density}/ic_launcher.png",
              render_tile(size))
        write(f"app/src/main/res/mipmap-{density}/ic_launcher_round.png",
              circle_crop(render_tile(size, fullbleed=True)))

    # Repo art. New filenames, so GitHub and browsers drop the old cached
    # logo instead of serving it under the same name.
    write("icon/reader-logo-light.png", render_tile(512))
    write("icon/reader-logo-dark.png", render_tile(512, dark=True))
    write("icon/reader-logo-transparent.png",
          render_tile(512, transparent=True))
    write("icon/reader-logo-fullbleed.png", render_tile(512, fullbleed=True))

    write("screenshots/icon-circle-proof.png", proof_circle())
    write("screenshots/icon-light.png", proof_sizes(dark=False))
    write("screenshots/icon-dark.png", proof_sizes(dark=True))
    write("screenshots/icon-small-sizes.png", proof_small())


if __name__ == "__main__":
    main()
