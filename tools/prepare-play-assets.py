#!/usr/bin/env python3
"""Export Play listing graphics from repository-owned sources.

Requires Pillow. Does not publish anything or read signing credentials.
"""
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
METADATA = ROOT / "fastlane/metadata/android/en-US"
IMAGES = METADATA / "images"


def main():
    # Store icons must be opaque; keep the approved artwork's colour and geometry.
    icon = Image.open(IMAGES / "icon.png").convert("RGBA")
    opaque = Image.new("RGB", icon.size, "#2A2A28")
    opaque.paste(icon, mask=icon.getchannel("A"))
    opaque.save(IMAGES / "play-icon.png")

    # Keep the committed 1024x500 featureGraphic.png intact instead of overwriting it with a placeholder.
    with Image.open(IMAGES / "featureGraphic.png") as fg:
        assert fg.size == (1024, 500) and fg.mode == "RGB", (
            f"featureGraphic.png must be 1024x500 RGB (no alpha), got {fg.size} {fg.mode}"
        )

    limits = {"title.txt": 30, "short_description.txt": 80, "full_description.txt": 4000}
    for locale_dir in sorted((ROOT / "fastlane/metadata/android").iterdir()):
        if not locale_dir.is_dir():
            continue
        for name, limit in limits.items():
            path = locale_dir / name
            if not path.exists():
                continue
            value = path.read_text(encoding="utf-8").strip()
            assert len(value) <= limit, f"{locale_dir.name}/{name}: {len(value)} > {limit}"
            assert "<ul>\n" not in value and "</li>\n" not in value, (
                f"{locale_dir.name}/{name}: newline inside <ul> causes fdroidserver to inject <br>"
            )
            if locale_dir.name == "en-US":
                print(f"{name}: {len(value)}/{limit} characters")
    assert opaque.size == (512, 512)
    for name, expected in (("play-icon.png", (512, 512)), ("featureGraphic.png", (1024, 500))):
        with Image.open(IMAGES / name) as image:
            assert image.size == expected and image.mode == "RGB", name
    screenshots = ROOT / "docs/play-store/phone-screenshots"
    screenshots.mkdir(parents=True, exist_ok=True)
    for image_path in (IMAGES / "phoneScreenshots").glob("*"):
        with Image.open(image_path) as image:
            # Preserve the original screenshot. Add neutral side margins for Play's 2:1 limit.
            image = image.convert("RGB")
            w, h = image.size
            if max(w, h) > 2 * min(w, h):
                size = (max(w, (h + 1) // 2), max(h, (w + 1) // 2))
                canvas = Image.new("RGB", size, "#2A2A28")
                canvas.paste(image, ((size[0] - w) // 2, (size[1] - h) // 2))
                image = canvas
            image.save(screenshots / image_path.name, quality=95)
            w, h = image.size
            assert min(w, h) >= 320 and max(w, h) <= 3840 and max(w, h) <= 2 * min(w, h), image_path
    print("Play graphics exported; metadata limits verified.")


if __name__ == "__main__":
    main()
