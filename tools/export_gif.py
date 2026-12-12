"""把一组拍好的帧导出成 GIF（不依赖 ffmpeg）。

用法：
    python tools/export_gif.py <照片文件夹>

输出：
    <照片文件夹>/live.gif          动图，手机相册/聊天软件都能直接看
    <照片文件夹>/cover.png         封面（快门那一帧），当静态图用

GIF 的每帧延迟按 meta.json 里的 fps 算；没有 meta.json 就默认 5 fps。
"""

import json
import sys
from pathlib import Path

from PIL import Image

DEFAULT_FPS = 5


def load_photo(folder: Path):
    frames = sorted(folder.glob("frame_*.png"))
    if not frames:
        raise SystemExit(f"{folder} 里没有 frame_*.png")

    meta = {}
    meta_file = folder / "meta.json"
    if meta_file.exists():
        meta = json.loads(meta_file.read_text(encoding="utf-8"))

    return frames, meta


def main() -> None:
    if len(sys.argv) < 2:
        raise SystemExit("用法: python tools/export_gif.py <照片文件夹>")

    folder = Path(sys.argv[1]).resolve()
    frames, meta = load_photo(folder)

    fps = int(meta.get("fps", DEFAULT_FPS))
    shutter = int(meta.get("shutterFrame", len(frames) // 2))
    delay_ms = int(round(1000 / max(1, fps)))

    images = [Image.open(f).convert("RGB") for f in frames]

    # GIF 是 256 色，用中位切分量化，配合"不覆盖上一帧"的处置方式，边缘不会糊
    paletted = [im.quantize(colors=256, method=Image.MEDIANCUT) for im in images]

    gif_path = folder / "live.gif"
    paletted[0].save(
        gif_path,
        save_all=True,
        append_images=paletted[1:],
        duration=delay_ms,
        loop=0,
        optimize=False,
        disposal=2,
    )

    cover_path = folder / "cover.png"
    images[min(shutter, len(images) - 1)].save(cover_path)

    size_kb = gif_path.stat().st_size / 1024
    print(f"GIF  : {gif_path}  ({len(images)} 帧, {fps} fps, {delay_ms}ms/帧, {size_kb:.0f} KB)")
    print(f"封面 : {cover_path}")


if __name__ == "__main__":
    main()
