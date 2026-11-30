# -*- coding: utf-8 -*-
"""把 assets/e*.png 从 128px 位图换成 Noto 矢量 SVG 渲染的 512px 高清图。
图源：jsDelivr 上的 nisses/noto-emoji 镜像（矢量、无黑边）。
用法：C:/Python314/python.exe render_hd_emoji.py
"""
import glob
import os
import sys
import time
import urllib.request

import resvg_py

BASE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "assets")
SVG_ROOT = "https://cdn.jsdelivr.net/gh/nisses/noto-emoji@master/svg/"
SIZE = 512


def fetch(url, tries=3):
    last = None
    for _ in range(tries):
        try:
            return urllib.request.urlopen(url, timeout=30).read()
        except Exception as e:
            last = e
            time.sleep(0.5)
    raise last


def render(name):
    cps = [c for c in name[1:].split("_") if c != "fe0f"]
    candidates = [cps, name[1:].split("_")]  # 先去 fe0f，再原样
    seen = set()
    errs = []
    for c in candidates:
        svgname = "emoji_u" + "_".join(c) + ".svg"
        if svgname in seen:
            continue
        seen.add(svgname)
        try:
            data = fetch(SVG_ROOT + svgname)
            svg = data.decode("utf-8")
            png = resvg_py.svg_to_bytes(svg_string=svg, width=SIZE, height=SIZE)
            if len(png) < 200:
                raise Exception("tiny")
            return png, svgname
        except Exception as e:
            errs.append(str(e)[:60])
    raise Exception(" | ".join(errs))


def main():
    names = sorted(os.path.basename(f)[:-4] for f in glob.glob(os.path.join(BASE, "e*.png")))
    ok = 0
    fail = []
    for i, n in enumerate(names):
        try:
            png, svgname = render(n)
            with open(os.path.join(BASE, n + ".png"), "wb") as f:
                f.write(png)
            ok += 1
            print("[%d/%d] OK  %-24s <- %s" % (i + 1, len(names), n, svgname), flush=True)
        except Exception as e:
            fail.append((n, str(e)))
            print("[%d/%d] FAIL %-24s %s" % (i + 1, len(names), n, e), flush=True)
    print("DONE ok=%d fail=%d" % (ok, len(fail)), flush=True)
    for f in fail:
        print("FAIL", f, flush=True)


if __name__ == "__main__":
    main()
