# -*- coding: utf-8 -*-
"""从 Wikimedia Commons 搜索真实动物音效候选。"""
import json
import time
import urllib.parse
import urllib.request

TERMS = [
    "tiger growl",
    "Panthera tigris sound",
    "snake hissing",
    "rattlesnake hiss",
    "crab claw sound",
    "owl hoot",
    "chick chirp",
]

API = "https://commons.wikimedia.org/w/api.php"


def search(term):
    params = {
        "action": "query",
        "format": "json",
        "generator": "search",
        "gsrsearch": "filetype:audio %s" % term,
        "gsrnamespace": "6",
        "gsrlimit": "8",
        "prop": "imageinfo",
        "iiprop": "url|size|mime",
    }
    url = API + "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(url, headers={"User-Agent": "babygame-sound-picker/1.0"})
    with urllib.request.urlopen(req, timeout=25) as r:
        data = json.loads(r.read().decode("utf-8"))
    for page in data.get("query", {}).get("pages", {}).values():
        info = page.get("imageinfo", [{}])[0]
        print("  %-60s %8s B  %-12s %s" % (
            page.get("title", "")[:60],
            info.get("size", 0),
            info.get("mime", ""),
            info.get("url", ""),
        ))


for term in TERMS:
    print("\n[%s]" % term)
    try:
        search(term)
    except Exception as exc:
        print("  失败: %s" % exc)
    time.sleep(1.5)
