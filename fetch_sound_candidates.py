# -*- coding: utf-8 -*-
"""列出 Mixkit 上各动物分类的可用音效候选，便于挑选真实叫声。"""
import html
import re
import urllib.request

TAGS = [
    "dog", "cat", "chicken", "duck", "cow", "sheep", "pig", "frog",
    "elephant", "lion", "tiger", "monkey", "bird", "snake", "bee",
    "bear", "crab", "horse", "pigeon", "peacock", "dolphin", "whale", "owl",
]

PAT = re.compile(
    r"<h2[^>]*>(.*?)</h2>.*?(https://assets\.mixkit\.co/active_storage/sfx/\d+/\d+-preview\.mp3)",
    re.S,
)


def clean(s):
    return html.unescape(re.sub(r"<[^>]+>", "", s)).strip()


def fetch(tag):
    url = "https://mixkit.co/free-sound-effects/%s/" % tag
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
    with urllib.request.urlopen(req, timeout=20) as r:
        return r.read().decode("utf-8", "replace")


for tag in TAGS:
    try:
        page = fetch(tag)
    except Exception as exc:
        print("\n[%s] 获取失败: %s" % (tag, exc))
        continue
    pairs = [(clean(t), u) for t, u in PAT.findall(page)]
    print("\n[%s] %d 条" % (tag, len(pairs)))
    for title, url in pairs[:10]:
        print("  %-55s %s" % (title[:55], url))

KEYWORDS = [
    "sheep", "elephant", "tiger", "snake", "hiss", "bear", "crab",
    "peacock", "dolphin", "whale", "duck", "quack", "roar", "growl", "forest",
]
try:
    page = fetch("animals")
except Exception as exc:
    print("\n[animals] 获取失败: %s" % exc)
else:
    pairs = [(clean(t), u) for t, u in PAT.findall(page)]
    print("\n[animals 关键词] %d 条" % len(pairs))
    for title, url in pairs:
        low = title.lower()
        if any(k in low for k in KEYWORDS):
            print("  %-55s %s" % (title[:55], url))
