"""生成 16x16 的相机物品贴图。

用法：
    python tools/make_camera_icon.py variants   # 各配色并排预览
    python tools/make_camera_icon.py ice        # 写进游戏资源目录

设计原则（16x16 下最重要的事）：
    1. 亮机身 + 深勾边 —— 对比拉开，物品栏里一眼认出轮廓
    2. 镜头要够大，否则整块看着像"盒子"
    3. 高光只放 2~3 个像素，多了就糊
"""

import sys
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
TEX_OUT = ROOT / "src/main/resources/assets/livephoto/textures/item/camera.png"
PREVIEW_OUT = ROOT / "tools/camera_preview.png"
VARIANTS_OUT = ROOT / "tools/camera_variants.png"

CLEAR = (0, 0, 0, 0)

# ---------- 配色 ----------
PALETTES = {
    # 冰蓝：亮白偏蓝的机身，最"清新"
    "ice": {
        "body": (232, 244, 255, 255),
        "body_hi": (250, 253, 255, 255),
        "body_lo": (198, 218, 238, 255),
        "outline": (44, 62, 82, 255),
        "ring": (74, 92, 112, 255),
        "ring_hi": (170, 188, 206, 255),
        "glass": (56, 168, 232, 255),
        "glass_deep": (28, 110, 170, 255),
        "glass_hi": (240, 252, 255, 255),
        "accent": (255, 122, 140, 255),
        "accent_hi": (255, 178, 190, 255),
        "flash": (255, 248, 210, 255),
    },
    # 亮白：最干净，接近实物
    "white": {
        "body": (247, 249, 252, 255),
        "body_hi": (255, 255, 255, 255),
        "body_lo": (206, 214, 226, 255),
        "outline": (48, 56, 68, 255),
        "ring": (78, 88, 102, 255),
        "ring_hi": (176, 186, 200, 255),
        "glass": (74, 186, 240, 255),
        "glass_deep": (30, 120, 178, 255),
        "glass_hi": (245, 254, 255, 255),
        "accent": (232, 96, 108, 255),
        "accent_hi": (250, 158, 166, 255),
        "flash": (255, 250, 218, 255),
    },
    # 奶油柠檬：暖一点，配草地好看
    "lemon": {
        "body": (255, 247, 214, 255),
        "body_hi": (255, 253, 236, 255),
        "body_lo": (232, 216, 164, 255),
        "outline": (92, 74, 38, 255),
        "ring": (120, 100, 58, 255),
        "ring_hi": (210, 186, 126, 255),
        "glass": (90, 196, 232, 255),
        "glass_deep": (44, 132, 176, 255),
        "glass_hi": (246, 254, 255, 255),
        "accent": (236, 112, 120, 255),
        "accent_hi": (252, 168, 172, 255),
        "flash": (255, 255, 236, 255),
    },
}


def draw(p: dict) -> Image.Image:
    img = Image.new("RGBA", (16, 16), CLEAR)
    px = img.load()

    def put(x: int, y: int, c) -> None:
        if 0 <= x < 16 and 0 <= y < 16:
            px[x, y] = c

    # ---- 机身：1..14 x 5..14，切掉四角做圆角 ----
    for y in range(5, 15):
        for x in range(1, 15):
            put(x, y, p["body"])

    for x, y in ((1, 5), (14, 5), (1, 14), (14, 14)):
        put(x, y, CLEAR)

    # 顶部一条亮边，底边压暗一档
    for x in range(2, 14):
        put(x, 5, p["body_hi"])
        put(x, 14, p["body_lo"])

    # 右侧：一道浅接缝，暗示握把
    for y in range(6, 14):
        put(12, y, p["body_lo"])

    # ---- 取景器凸起 + 快门 ----
    for x in range(4, 9):
        put(x, 3, p["body_hi"])
        put(x, 4, p["body"])

    put(10, 3, p["accent_hi"])
    put(11, 3, p["accent"])
    put(10, 4, p["accent"])
    put(11, 4, p["accent"])

    # ---- 闪光灯（左上）----
    for y in range(6, 8):
        for x in range(2, 5):
            put(x, y, p["flash"])

    # ---- 镜头 ----
    cx, cy = 7.5, 9.9

    for y in range(16):
        for x in range(16):
            d = ((x - cx) ** 2 + (y - cy) ** 2) ** 0.5

            if d <= 3.0:
                put(x, y, p["glass"])
            elif d <= 3.8:
                put(x, y, p["ring"])

    # 玻璃：左上高光 + 右下暗部
    put(6, 9, p["glass_hi"])
    put(7, 8, p["glass_hi"])
    put(9, 11, p["glass_deep"])
    put(8, 11, p["glass_deep"])

    # ---- 勾边：只压机身，别动镜头/快门/闪光灯 ----
    body_like = {p["body"], p["body_hi"], p["body_lo"]}
    solid = [[px[x, y][3] != 0 for x in range(16)] for y in range(16)]

    for y in range(16):
        for x in range(16):
            if not solid[y][x]:
                continue

            edge = (
                x == 0 or x == 15 or y == 0 or y == 15
                or not solid[y][x - 1] or not solid[y][x + 1]
                or not solid[y - 1][x] or not solid[y + 1][x]
            )

            if edge and px[x, y] in body_like:
                put(x, y, p["outline"])

    return img


def sheet(images) -> Image.Image:
    size, gap = 256, 12
    out = Image.new("RGBA", (len(images) * size + (len(images) + 1) * gap, size + gap * 2), (32, 34, 38, 255))

    for i, im in enumerate(images):
        big = im.resize((size, size), Image.Resampling.NEAREST)
        out.paste(big, (gap + i * (size + gap), gap), big)

    return out


def main() -> None:
    arg = sys.argv[1] if len(sys.argv) > 1 else "variants"

    if arg == "variants":
        VARIANTS_OUT.parent.mkdir(parents=True, exist_ok=True)
        sheet([draw(p) for p in PALETTES.values()]).save(VARIANTS_OUT)
        print("variants:", VARIANTS_OUT, "order:", ", ".join(PALETTES))
        return

    if arg not in PALETTES:
        raise SystemExit("unknown palette: " + arg)

    image = draw(PALETTES[arg])
    TEX_OUT.parent.mkdir(parents=True, exist_ok=True)
    image.save(TEX_OUT)
    image.resize((256, 256), Image.Resampling.NEAREST).save(PREVIEW_OUT)
    print("written:", TEX_OUT, "palette:", arg)


if __name__ == "__main__":
    main()
