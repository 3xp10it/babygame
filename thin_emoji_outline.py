"""削薄 assets/e*.png 的外圈黑边。

Segoe UI Emoji 生成的 PNG 自带很粗的黑色外描边，拼图切块后特别明显。
这里只把靠近透明区域的外圈黑像素变透明，保留眼睛/花纹等内部黑色细节。

运行：C:/Python314/python.exe thin_emoji_outline.py
原图备份：emoji_outline_backup.zip
"""
import glob
import os
import zipfile

from PIL import Image, ImageFilter

ASSETS = r"C:\Android\dev\babygame\assets"
BACKUP = r"C:\Android\dev\babygame\emoji_outline_backup.zip"
RADIUS = 6          # 外圈削掉的像素宽度（原图约 219px 宽）
DARK = 110          # 认为“黑边”的 RGB 上限


def main():
    files = sorted(glob.glob(os.path.join(ASSETS, "e*.png")))
    if not files:
        print("没有找到 emoji PNG")
        return

    with zipfile.ZipFile(BACKUP, "w", zipfile.ZIP_DEFLATED) as z:
        for f in files:
            z.write(f, os.path.basename(f))
    print("已备份 %d 张原图 -> %s" % (len(files), BACKUP))

    size = RADIUS * 2 + 1
    changed = 0
    for path in files:
        im = Image.open(path).convert("RGBA")
        alpha = im.getchannel("A")
        transparent = alpha.point(lambda v: 255 if v < 40 else 0)
        near_edge = transparent.filter(ImageFilter.MaxFilter(size))
        px = im.load()
        edge = near_edge.load()
        w, h = im.size
        n = 0
        for y in range(h):
            for x in range(w):
                if not edge[x, y]:
                    continue
                r, g, b, a = px[x, y]
                if a > 40 and r < DARK and g < DARK and b < DARK:
                    px[x, y] = (r, g, b, 0)
                    n += 1
        if n:
            im.save(path)
            changed += 1
    print("处理 %d 张（有改动的）" % changed)


if __name__ == "__main__":
    main()
