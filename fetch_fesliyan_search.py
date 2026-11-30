# -*- coding: utf-8 -*-
"""搜索 FesliyanStudios 音效页面，输出可继续解析下载 ID 的页面链接。"""
import html
import re
import urllib.parse
import urllib.request

TERMS = ["duck", "sheep", "elephant", "peacock", "dolphin", "whale", "owl", "bear"]


def clean(s):
    return html.unescape(re.sub(r"<[^>]+>", "", s)).strip()


for term in TERMS:
    url = "https://www.fesliyanstudios.com/sound-effects-search.php?" + urllib.parse.urlencode({"q": term})
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
    print("\n[%s]" % term)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            page = r.read().decode("utf-8", "replace")
    except Exception as exc:
        print("  失败: %s" % exc)
        continue
    seen = set()
    for href, text in re.findall(r'<a[^>]+href=["\']([^"\']+)["\'][^>]*>(.*?)</a>', page, re.S | re.I):
        if "royalty-free-sound-effects-download" not in href:
            continue
        title = clean(text)
        if not title or href in seen:
            continue
        seen.add(href)
        print("  %-55s %s" % (title[:55], href))
        if len(seen) >= 8:
            break
