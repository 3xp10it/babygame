"""把 gen_images 里的 16 张图缩放优化后放进 assets，命名规范。
数字: sh1..sh10  颜色: col0..col5
"""
import os
import glob
from PIL import Image

SRC = r"C:\Android\dev\babygame\gen_images"
OUT = r"C:\Android\dev\babygame\assets"
SIZE = 480

# 生成时的文件名前缀 -> 目标名
MAP = {
    "A_cute_cartoon_yellow_pencil_s": "sh1",
    "A_cute_cartoon_yellow_duck_swi": "sh2",
    "A_cute_cartoon_human_ear_shape": "sh3",
    "A_cute_cartoon_red_flag_shaped": "sh4",
    "A_cute_cartoon_grey_metal_scal": "sh5",
    "A_cute_cartoon_blue_whistle_sh": "sh6",
    "A_cute_cartoon_silver_sickle_w": "sh7",
    "A_cute_cartoon_orange_gourd_sh": "sh8",
    "A_cute_cartoon_grey_metal_spoo": "sh9",
    "One_upright_wooden_chopstick_s": "sh10",
    "A_cute_cartoon_red_apple__roun": "col0",
    "A_cute_cartoon_yellow_banana___": "col1",
    "A_cute_cartoon_blue_sky_scene__": "col2",
    "A_cute_cartoon_green_leaf__ova": "col3",
    "A_cute_cartoon_bunch_of_purple": "col4",
    "A_cute_cartoon_orange_fruit__r": "col5",
}

done = {}
for f in glob.glob(os.path.join(SRC, "*.png")):
    base = os.path.basename(f)[:-4]
    prefix = base.rsplit("_2026", 1)[0]
    # 有些前缀以多个下划线结尾，rsplit 只吃了一个，逐个尝试补回
    if prefix not in MAP and prefix.endswith("_"):
        prefix2 = prefix + "_"
        if prefix2 in MAP:
            prefix = prefix2
    if prefix not in MAP:
        print("未映射:", base)
        continue
    name = MAP[prefix]
    im = Image.open(f).convert("RGBA")
    im.thumbnail((SIZE, SIZE), Image.LANCZOS)
    # 白底其实是不透明，转成 RGB 更省体积（避免透明边）
    bg = Image.new("RGB", im.size, (255, 255, 255))
    bg.paste(im, mask=im.split()[3])
    path = os.path.join(OUT, name + ".png")
    bg.save(path, "PNG", optimize=True)
    done[name] = os.path.getsize(path)
    print("%-6s %6d B  %s" % (name, done[name], im.size))

missing = [v for v in MAP.values() if v not in done]
print("\n完成 %d 张, 缺失: %s" % (len(done), missing))
print("合计 %.1f KB" % (sum(done.values()) / 1024.0))
