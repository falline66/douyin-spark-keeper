"""Generate crisp rounded coral-flame Android launcher icons for all mipmap densities."""
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent / "res"
DENSITIES = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}


def render_base(size: int = 512) -> Image.Image:
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)

    # Deep liquid obsidian squircle with luminous coral rim
    pad = int(size * 0.04)
    rad = int(size * 0.24)
    draw.rounded_rectangle(
        [pad, pad, size - pad, size - pad],
        radius=rad,
        fill=(14, 17, 30, 255),
        outline=(255, 58, 102, 255),
        width=max(6, size // 36),
    )

    # Outer coral flame
    def pt(x: float, y: float) -> tuple[int, int]:
        return (int(x * size), int(y * size))

    outer = [
        pt(0.50, 0.14), pt(0.58, 0.26), pt(0.69, 0.37), pt(0.76, 0.50),
        pt(0.77, 0.63), pt(0.71, 0.75), pt(0.61, 0.83), pt(0.50, 0.85),
        pt(0.39, 0.83), pt(0.29, 0.75), pt(0.23, 0.63), pt(0.25, 0.49),
        pt(0.32, 0.39), pt(0.38, 0.46), pt(0.40, 0.34), pt(0.45, 0.22),
    ]
    draw.polygon(outer, fill=(255, 44, 85, 255))

    mid = [
        pt(0.50, 0.34), pt(0.58, 0.46), pt(0.64, 0.56), pt(0.63, 0.69),
        pt(0.57, 0.77), pt(0.50, 0.80), pt(0.43, 0.77), pt(0.37, 0.69),
        pt(0.36, 0.56), pt(0.42, 0.46),
    ]
    draw.polygon(mid, fill=(255, 138, 43, 255))

    inner = [
        pt(0.50, 0.54), pt(0.56, 0.63), pt(0.56, 0.71),
        pt(0.50, 0.76), pt(0.44, 0.71), pt(0.44, 0.63),
    ]
    draw.polygon(inner, fill=(255, 230, 120, 255))

    # Douyin cyan accent spark droplet
    draw.ellipse([pt(0.69, 0.21), pt(0.79, 0.31)], fill=(37, 244, 238, 255))
    return img


def main() -> None:
    base = render_base(512)
    for folder, px in DENSITIES.items():
        d = ROOT / folder
        d.mkdir(parents=True, exist_ok=True)
        resized = base.resize((px, px), Image.Resampling.LANCZOS)
        resized.save(d / "ic_launcher.png", format="PNG")
    print("Android icons generated.")


if __name__ == "__main__":
    main()
