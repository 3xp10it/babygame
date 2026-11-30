"""在 Mac 上批量下载 Noto emoji PNG，用于替换带粗黑边的 Segoe UI 素材。"""
import glob
import os
import sys

sys.path.insert(0, r"C:\Users\Administrator\.workbuddy-ai\tools")
import zfile

ASSETS = r"C:\Android\dev\babygame\assets"
REMOTE_DIR = "~/news/noto_png"
SCRIPT_Z = r"Z:\download_noto.sh"


def main():
    names = [os.path.basename(f)[:-4]
             for f in sorted(glob.glob(os.path.join(ASSETS, "e*.png")))]
    lines = [
        "#!/bin/bash",
        "set -u",
        "mkdir -p %s" % REMOTE_DIR,
        "cd %s || exit 1" % REMOTE_DIR,
    ]
    for name in names:
        cp = name[1:]
        url = ("https://raw.githubusercontent.com/nisses/noto-emoji/master/"
               "png/128/emoji_u%s.png" % cp)
        lines.append('curl -L --max-time 30 -sS -o %s.png "%s"' % (name, url))
        lines.append(
            "sz=$(stat -f%%z %s.png 2>/dev/null || echo 0); "
            "if [ \"$sz\" -lt 100 ]; then echo FAIL_NAME %s SIZE $sz; fi" % (name, name)
        )
    lines.append('echo DONE_COUNT $(ls *.png | wc -l)')
    script = "\n".join(lines) + "\n"
    print("write:", zfile.write(SCRIPT_Z, script.encode("utf-8")))
    print("emoji count:", len(names))


if __name__ == "__main__":
    main()
