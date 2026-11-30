# -*- coding: utf-8 -*-
"""把桌面“情绪表情”里的图裁掉标题和水印，做成 assets/face0..face5.png。

顺序必须和 GameView.java / gen_voice.py 的 FACE_NAMES 一致。
用户要求删掉「高兴」（和「喜欢」太像），把「喜欢」那张图改名为「开心」，
所以它排到 face0；其余生气..困了依次 face1..face5。
"""
import os

from PIL import Image, ImageOps

BASE = r"C:\Users\Administrator\Desktop\情绪表情"
OUT = r"C:\Android\dev\babygame\assets"

FILES = [
    "喜欢.png",   # 用户要求：原「喜欢」改叫「开心」，放到 face0
    "生气.png",
    "难过.png",
    "害怕.png",
    "讨厌.png",
    "困了.png",
]
NAMES = ["开心", "生气", "难过", "害怕", "讨厌", "困了"]

for i, fname in enumerate(FILES):
    path = os.path.join(BASE, fname)
    im = Image.open(path).convert("RGB")
    w, h = im.size
    # 原图顶部有情绪文字，右下角有生成水印，都裁掉，只保留人物表情。
    im = im.crop((0, int(h * 0.24), w, int(h * 0.95)))
    im = ImageOps.fit(im, (480, 480), method=Image.LANCZOS, centering=(0.5, 0.55))
    out = os.path.join(OUT, "face%d.png" % i)
    im.save(out, optimize=True)
    print("face%d.png <- %s (%s)" % (i, fname, im.size))
