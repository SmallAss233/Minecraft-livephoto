"""把一组帧导成手机相册认的「动态照片」（Motion Photo）。

格式说明：Motion Photo 本质上就是
    [一张普通 JPEG] + [一段 MP4] + [XMP 元数据]
粘在一起。相册看到 XMP 里的 GCamera:MotionPhoto 标记，就知道"这照片后面还跟着段视频"，
点开时播那段视频。Google 相册、大部分安卓相册、三星/小米的相册都认这个格式。

用法：
    python tools/export_motion_photo.py <照片文件夹> [ffmpeg.exe 路径]

输出：
    <照片文件夹>/live.jpg       ← 拷到手机相册里的就是它
"""

import json
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

from PIL import Image

DEFAULT_FPS = 5


def find_ffmpeg(explicit: str | None) -> str:
    if explicit:
        return explicit

    root = Path(__file__).resolve().parent.parent
    for candidate in root.glob("_setup/ffmpeg/**/bin/ffmpeg.exe"):
        return str(candidate)

    found = shutil.which("ffmpeg")
    if found:
        return found

    raise SystemExit("找不到 ffmpeg，请把路径作为第二个参数传进来")


def build_mp4(ffmpeg: str, frames: list[Path], fps: int, out: Path) -> None:
    """把 PNG 序列压成 H.264 MP4（yuv420p 兼容性最好，faststart 让手机能边下边播）"""
    pattern = str(frames[0].parent / "frame_%03d.png")

    cmd = [
        ffmpeg,
        "-y",
        "-loglevel", "error",
        "-framerate", str(fps),
        "-i", pattern,
        "-c:v", "libx264",
        "-pix_fmt", "yuv420p",
        "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2",
        "-movflags", "+faststart",
        str(out),
    ]
    subprocess.run(cmd, check=True)


def build_xmp(jpeg_length: int, mp4_length: int) -> bytes:
    """Google Motion Photo 的 XMP。两套写法都写上（新旧解析器都认）"""
    xmp = f"""<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core 5.1.0-jc003">
 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
  <rdf:Description rdf:about=""
    xmlns:GCamera="http://ns.google.com/photos/1.0/camera/"
    xmlns:Container="http://ns.google.com/photos/1.0/container/"
    xmlns:Item="http://ns.google.com/photos/1.0/container/item/"
    GCamera:MotionPhoto="1"
    GCamera:MotionPhotoVersion="1"
    GCamera:MotionPhotoPresentationTimestampUs="0"
    GCamera:MicroVideo="1"
    GCamera:MicroVideoVersion="1"
    GCamera:MicroVideoOffset="{mp4_length}"
    GCamera:MicroVideoPresentationTimestampUs="0">
   <Container:Directory>
    <rdf:Seq>
     <rdf:li rdf:parseType="Resource">
      <Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary" Item:Length="{jpeg_length}" Item:Padding="0"/>
     </rdf:li>
     <rdf:li rdf:parseType="Resource">
      <Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="{mp4_length}" Item:Padding="0"/>
     </rdf:li>
    </rdf:Seq>
   </Container:Directory>
  </rdf:Description>
 </rdf:RDF>
</x:xmpmeta>"""
    return xmp.encode("utf-8")


def inject_xmp(jpeg: bytes, xmp: bytes) -> bytes:
    """把 XMP 作为 APP1 段插到 JPEG 的 SOI 后面"""
    assert jpeg[:2] == b"\xff\xd8", "这不是 JPEG"

    payload = b"http://ns.adobe.com/xap/1.0/\x00" + xmp
    segment = b"\xff\xe1" + (len(payload) + 2).to_bytes(2, "big") + payload

    return jpeg[:2] + segment + jpeg[2:]


def main() -> None:
    if len(sys.argv) < 2:
        raise SystemExit("用法: python tools/export_motion_photo.py <照片文件夹> [ffmpeg路径]")

    folder = Path(sys.argv[1]).resolve()
    ffmpeg = find_ffmpeg(sys.argv[2] if len(sys.argv) > 2 else None)

    frames = sorted(folder.glob("frame_*.png"))
    if not frames:
        raise SystemExit(f"{folder} 里没有 frame_*.png")

    meta = {}
    if (folder / "meta.json").exists():
        meta = json.loads((folder / "meta.json").read_text(encoding="utf-8"))

    fps = int(meta.get("fps", DEFAULT_FPS))
    shutter = int(meta.get("shutterFrame", len(frames) // 2))

    with tempfile.TemporaryDirectory() as tmp:
        mp4_path = Path(tmp) / "motion.mp4"
        build_mp4(ffmpeg, frames, fps, mp4_path)
        mp4 = mp4_path.read_bytes()

    # 封面就是快门那一帧，转成 JPEG
    cover = Image.open(frames[min(shutter, len(frames) - 1)]).convert("RGB")
    with tempfile.TemporaryDirectory() as tmp:
        jpg_path = Path(tmp) / "cover.jpg"
        cover.save(jpg_path, format="JPEG", quality=92)
        jpeg = jpg_path.read_bytes()

    xmp = build_xmp(len(jpeg), len(mp4))
    jpeg_with_xmp = inject_xmp(jpeg, xmp)

    out = folder / "live.jpg"
    out.write_bytes(jpeg_with_xmp + mp4)

    print(f"照片: {out}  ({out.stat().st_size / 1024:.0f} KB = JPEG {len(jpeg_with_xmp)/1024:.0f} KB + MP4 {len(mp4)/1024:.0f} KB)")
    print(f"       {len(frames)} 帧 @ {fps} fps，封面是第 {shutter} 帧")


if __name__ == "__main__":
    main()
