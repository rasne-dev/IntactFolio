"""Generate dark-theme IntactFolio app icons (mipmap densities + Play Store assets)."""

from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
RES_DIR = ROOT / "app" / "src" / "main" / "res"
STORE_DIR = ROOT / "store-assets"

BG_TOP = (15, 23, 42, 255)      # #0F172A
BG_BOTTOM = (23, 37, 66, 255)   # #172542
BACK_SHEET = (37, 99, 235, 255) # #2563EB
FRONT_SHEET = (248, 250, 252, 255)  # #F8FAFC
FOLD_COLOR = (147, 197, 253, 255)   # #93C5FD
BAR_PDF = (239, 68, 68, 255)        # #EF4444
BAR_WORD = (37, 99, 235, 255)       # #2563EB
BAR_EXCEL = (16, 185, 129, 255)     # #10B981


def make_gradient_bg(size: int) -> Image.Image:
    img = Image.new("RGBA", (size, size), BG_TOP)
    px = img.load()
    for y in range(size):
        t = y / max(1, size - 1)
        r = int(BG_TOP[0] + (BG_BOTTOM[0] - BG_TOP[0]) * t)
        g = int(BG_TOP[1] + (BG_BOTTOM[1] - BG_TOP[1]) * t)
        b = int(BG_TOP[2] + (BG_BOTTOM[2] - BG_TOP[2]) * t)
        for x in range(size):
            px[x, y] = (r, g, b, 255)
    return img


def draw_folio_mark(draw: ImageDraw.ImageDraw, ox: float, oy: float, scale: float) -> None:
    """Draw the centered folio mark using the same 108x108 coordinate system."""
    def sx(x: float) -> float:
        return ox + x * scale

    def sy(y: float) -> float:
        return oy + y * scale

    # Back sheet (32..66, 26..78)
    draw.rounded_rectangle(
        [sx(32), sy(26), sx(66), sy(78)],
        radius=3.2 * scale,
        fill=BACK_SHEET,
    )

    # Front sheet with chamfered top-right corner (38..76, 30..82) — additive geometry
    r = 3.0
    for cx, cy in [(38 + r, 30 + r), (38 + r, 82 - r), (76 - r, 82 - r)]:
        draw.ellipse([sx(cx - r), sy(cy - r), sx(cx + r), sy(cy + r)], fill=FRONT_SHEET)
    draw.polygon(
        [
            (sx(38 + r), sy(30)),
            (sx(65), sy(30)),
            (sx(76), sy(41)),
            (sx(76), sy(82 - r)),
            (sx(76 - r), sy(82)),
            (sx(38 + r), sy(82)),
            (sx(38), sy(82 - r)),
            (sx(38), sy(30 + r)),
        ],
        fill=FRONT_SHEET,
    )
    # Folded corner triangle
    draw.polygon(
        [(sx(65), sy(30)), (sx(76), sy(41)), (sx(65), sy(41))],
        fill=FOLD_COLOR,
    )

    # Three minimalist format bars
    draw.rounded_rectangle([sx(43), sy(48), sx(69), sy(52)], radius=2.0 * scale, fill=BAR_PDF)
    draw.rounded_rectangle([sx(43), sy(57), sx(71), sy(61)], radius=2.0 * scale, fill=BAR_WORD)
    draw.rounded_rectangle([sx(43), sy(66), sx(63), sy(70)], radius=2.0 * scale, fill=BAR_EXCEL)


def render_icon(size: int, round_mask: bool = False, mark_zoom: float = 1.0) -> Image.Image:
    ss = 4
    hi = size * ss
    img = make_gradient_bg(hi)
    draw = ImageDraw.Draw(img)

    # Scale from 108-unit grid; mark_zoom allows slightly bolder fill for 512x512 store icon
    base_scale = (hi / 108.0) * mark_zoom
    offset = (hi - 108.0 * base_scale) / 2.0
    draw_folio_mark(draw, offset, offset, base_scale)

    if round_mask:
        mask = Image.new("L", (hi, hi), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, hi - 1, hi - 1], fill=255)
        out = Image.new("RGBA", (hi, hi), (0, 0, 0, 0))
        out.paste(img, (0, 0), mask)
        img = out

    return img.resize((size, size), Image.Resampling.LANCZOS)


def load_font(bold: bool, size: int) -> ImageFont.FreeTypeFont | ImageFont.ImageFont:
    candidates = (
        ["C:/Windows/Fonts/segoeuib.ttf", "C:/Windows/Fonts/arialbd.ttf"]
        if bold
        else ["C:/Windows/Fonts/segoeui.ttf", "C:/Windows/Fonts/arial.ttf"]
    )
    for path in candidates:
        if Path(path).exists():
            return ImageFont.truetype(path, size)
    return ImageFont.load_default()


def render_feature_graphic() -> Image.Image:
    w, h = 1024, 500
    ss = 2
    hi_w, hi_h = w * ss, h * ss
    img = Image.new("RGBA", (hi_w, hi_h), BG_TOP)
    px = img.load()
    for y in range(hi_h):
        t = y / (hi_h - 1)
        r = int(12 + (24 - 12) * t)
        g = int(19 + (38 - 19) * t)
        b = int(36 + (68 - 36) * t)
        for x in range(hi_w):
            px[x, y] = (r, g, b, 255)

    draw = ImageDraw.Draw(img)

    # Subtle rounded icon tile on the left
    tile_size = 240 * ss
    tile_x = 96 * ss
    tile_y = (hi_h - tile_size) // 2
    draw.rounded_rectangle(
        [tile_x, tile_y, tile_x + tile_size, tile_y + tile_size],
        radius=48 * ss,
        fill=(22, 34, 62, 255),
        outline=(51, 65, 85, 255),
        width=2 * ss,
    )
    mark_scale = (tile_size / 108.0) * 1.12
    mark_off_x = tile_x + (tile_size - 108.0 * mark_scale) / 2.0
    mark_off_y = tile_y + (tile_size - 108.0 * mark_scale) / 2.0
    draw_folio_mark(draw, mark_off_x, mark_off_y, mark_scale)

    # Typography on the right
    title_font = load_font(bold=True, size=68 * ss)
    sub_font = load_font(bold=False, size=28 * ss)
    badge_font = load_font(bold=True, size=21 * ss)

    text_x = tile_x + tile_size + 56 * ss
    draw.text((text_x, 148 * ss), "IntactFolio", font=title_font, fill=(248, 250, 252, 255))
    draw.text(
        (text_x, 236 * ss),
        "PDF  •  Word (.docx)  •  Excel (.xlsx)",
        font=sub_font,
        fill=(148, 163, 184, 255),
    )

    badge_text = "100% Offline  •  Ad-Free  •  Private"
    bbox = draw.textbbox((0, 0), badge_text, font=badge_font)
    bw = (bbox[2] - bbox[0]) + 44 * ss
    bh = (bbox[3] - bbox[1]) + 24 * ss
    bx, by = text_x, 302 * ss
    draw.rounded_rectangle(
        [bx, by, bx + bw, by + bh],
        radius=bh / 2.0,
        fill=(30, 58, 138, 255),
        outline=(59, 130, 246, 255),
        width=2 * ss,
    )
    draw.text((bx + 22 * ss, by + 9 * ss), badge_text, font=badge_font, fill=(219, 234, 254, 255))

    return img.resize((w, h), Image.Resampling.LANCZOS)


def main() -> None:
    STORE_DIR.mkdir(parents=True, exist_ok=True)

    # 1. Play Store 512x512 icon (opaque square, dark theme)
    store_icon = render_icon(512, round_mask=False, mark_zoom=1.28)
    store_icon.convert("RGB").save(STORE_DIR / "icon-512x512.png", format="PNG", optimize=True)

    # 2. Play Store 1024x500 feature graphic
    feature = render_feature_graphic()
    feature.convert("RGB").save(STORE_DIR / "feature-graphic-1024x500.png", format="PNG", optimize=True)

    # 3. Android mipmap density PNGs
    densities = {
        "mipmap-mdpi": 48,
        "mipmap-hdpi": 72,
        "mipmap-xhdpi": 96,
        "mipmap-xxhdpi": 144,
        "mipmap-xxxhdpi": 192,
    }
    for folder, px in densities.items():
        out_dir = RES_DIR / folder
        out_dir.mkdir(parents=True, exist_ok=True)
        render_icon(px, round_mask=False, mark_zoom=1.18).save(
            out_dir / "ic_launcher.png", format="PNG", optimize=True
        )
        render_icon(px, round_mask=True, mark_zoom=1.18).save(
            out_dir / "ic_launcher_round.png", format="PNG", optimize=True
        )

    print("Generated dark-theme icons for Play Store and all mipmap densities.")


if __name__ == "__main__":
    main()
