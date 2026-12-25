"""Generate a crisp multi-resolution flame icon (assets/spark.ico) for the Windows EXE."""
from pathlib import Path
from PIL import Image, ImageDraw

OUT_PATH = Path(__file__).resolve().parent / "assets" / "spark.ico"


def make_icon() -> None:
    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    size = 256
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)

    # Rounded dark-navy squircle background (#161823) with subtle coral ring
    draw.rounded_rectangle([12, 12, 244, 244], radius=56, fill=(22, 24, 35, 255), outline=(254, 44, 85, 255), width=8)

    # Outer Douyin coral-red flame polygon (smooth curve points)
    outer_flame = [
        (128, 38),
        (148, 66),
        (174, 92),
        (192, 126),
        (194, 158),
        (182, 188),
        (158, 208),
        (128, 214),
        (98, 208),
        (74, 188),
        (62, 158),
        (66, 124),
        (84, 98),
        (96, 114),
        (100, 86),
        (114, 58),
    ]
    draw.polygon(outer_flame, fill=(254, 44, 85, 255))

    # Middle warm orange flame
    mid_flame = [
        (128, 86),
        (148, 114),
        (164, 140),
        (162, 172),
        (146, 194),
        (128, 200),
        (110, 194),
        (94, 172),
        (92, 140),
        (108, 114),
    ]
    draw.polygon(mid_flame, fill=(255, 145, 36, 255))

    # Inner bright yellow-gold spark core
    inner_flame = [
        (128, 134),
        (144, 156),
        (144, 178),
        (128, 192),
        (112, 178),
        (112, 156),
    ]
    draw.polygon(inner_flame, fill=(255, 224, 102, 255))

    # Small cyan accent spark dot (Douyin cyan)
    draw.ellipse([178, 56, 200, 78], fill=(37, 244, 238, 255))

    img.save(
        OUT_PATH,
        format="ICO",
        sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)],
    )
    print(f"Icon created: {OUT_PATH}")


if __name__ == "__main__":
    make_icon()
