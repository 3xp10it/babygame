"""把游戏里用到的 emoji 渲染成 PNG 放进 assets，供 MuMu 等缺 emoji 字体的设备显示。

用 Windows 的 Segoe UI Emoji 字体（彩色），每个 emoji 生成一张透明背景 PNG，
文件名 = 主码点十六进制（如 🦆 U+1F986 -> e1f986.png）。

做法：代码里 drawCenter 检测到 emoji 时，优先画 assets 里的 PNG，画不到才回退到文字。
这样真机和 MuMu 都显示一致的彩色 emoji，不再依赖系统字体。

依赖：Pillow（已装）。运行：C:/Python314/python.exe gen_emoji_png.py
"""
import os
import re
from PIL import Image, ImageDraw, ImageFont

SRC = r"C:\Android\dev\babygame\src\com\wb\babygame\GameView.java"
OUT = r"C:\Android\dev\babygame\assets"
FONT = r"C:\Windows\Fonts\seguiemj.ttf"

# 从 GameView.java 里自动收集所有用到的 emoji 序列
text = open(SRC, encoding="utf-8").read()
seqs = set()
pat = re.compile(
    r'[\U0001F000-\U0001FAFF\u2600-\u27BF\u2B00-\u2BFF]'
    r'(?:[\uFE0F\u2640\u2642\U0001F3FB-\U0001F3FF]'
    r'|[\u200D][\U0001F000-\U0001FAFF\u2600-\u27BF\u2B00-\u2BFF][\uFE0F]?)*'
)
for m in re.finditer(r'"((?:[^"\\]|\\.)*)"', text):
    literal = m.group(1)
    for em in pat.finditer(literal):
        seqs.add(em.group())
    # 代码里有几处用 \uD83C\uDFxx 转义写的 emoji，单独把 \uXXXX 代理对解码
    esc = re.findall(r"\\u([0-9A-Fa-f]{4})", literal)
    if esc:
        try:
            decoded = "".join(chr(int(h, 16)) for h in esc).encode("utf-16", "surrogatepass").decode("utf-16")
            for em in pat.finditer(decoded):
                seqs.add(em.group())
        except (UnicodeError, ValueError):
            pass

os.makedirs(OUT, exist_ok=True)
font = ImageFont.truetype(FONT, 180)
made, skipped = 0, 0
for em in sorted(seqs):
    cp = ord(em[0])
    # ZWJ 组合（👨‍🚒/👨‍⚕️/👨‍🍳）首码点都是 👨，按首码点命名会互相覆盖；
    # 必须和 GameView.emojiPngName 一致：含 200D 时用整串码点拼名。
    if "\u200d" in em:
        name = "e" + "_".join("%x" % ord(ch) for ch in em) + ".png"
    else:
        name = "e%x.png" % cp
    path = os.path.join(OUT, name)
    if os.path.exists(path) and os.path.getsize(path) > 200:
        skipped += 1
        continue
    # 多码点（带变体选择符/ZWJ）字号略小，避免溢出
    size = 180 if len(em) <= 2 else 140
    f = ImageFont.truetype(FONT, size)
    canvas = Image.new("RGBA", (256, 256), (0, 0, 0, 0))
    d = ImageDraw.Draw(canvas)
    try:
        d.text((128, 128), em, font=f, anchor="mm", embedded_color=True)
    except TypeError:
        d.text((128, 128), em, font=f, anchor="mm", fill=(0, 0, 0, 255))
    # 裁掉四周透明边，留出一点内边距
    bbox = canvas.getchannel("A").getbbox()
    if bbox is None:
        print("  空图跳过", repr(em), name)
        continue
    pad = 8
    canvas = canvas.crop((max(0, bbox[0] - pad), max(0, bbox[1] - pad),
                          min(256, bbox[2] + pad), min(256, bbox[3] + pad)))
    canvas.save(path)
    made += 1

print("生成 %d 张，跳过已存在 %d 张，共 %d 个 emoji" % (made, skipped, len(seqs)))
