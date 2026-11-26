import asyncio
import os
import subprocess

import edge_tts
import imageio_ffmpeg

BASE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(BASE, "tts")
os.makedirs(OUT, exist_ok=True)
FF = imageio_ffmpeg.get_ffmpeg_exe()

# 与 GameView.TALK_WORDS 顺序一致；第二个是宝宝常见的近似发音
WORDS = [
    ("小狗", "小够"),
    ("小猫", "小毛"),
    ("小鸭", "小牙"),
    ("苹果", "赢我"),
    ("香蕉", "香交"),
    ("汽车", "汽扯"),
    ("飞机", "飞鸡"),
    ("鸡蛋", "鸡旦"),
    ("牛奶", "牛耐"),
    ("葡萄", "葡桃"),
    ("西瓜", "西刮"),
    ("消防员", "消防元"),
]
# 说一说进阶：短句（词表下标接着 12 往下排，和 GameView.TALK_PHRASES 一致）
PHRASES = [
    "猴子吃香蕉",
    "小猫喝牛奶",
    "宝宝吃苹果",
    "宝宝坐汽车",
    "宝宝吃鸡蛋",
    "小鸭吃西瓜",
]
VOICES = [
    "zh-CN-XiaoxiaoNeural",
    "zh-CN-YunxiNeural",
    "zh-CN-XiaoyiNeural",
]
PITCHES = ["normal", "child"]


async def synth_one(text, voice, mp3):
    if os.path.exists(mp3) and os.path.getsize(mp3) > 1000:
        return
    await edge_tts.Communicate(text, voice).save(mp3)


async def main():
    jobs = []
    manifest = []
    items = [(wi, variants) for wi, variants in enumerate(WORDS)]
    for pi, phrase in enumerate(PHRASES):
        items.append((len(WORDS) + pi, [phrase]))

    for wi, variants in items:
        for vi, text in enumerate(variants):
            for si, voice in enumerate(VOICES):
                for pi, pitch in enumerate(PITCHES):
                    stem = "w%02d_v%d_s%d_%s" % (wi, vi, si, pitch)
                    mp3 = os.path.join(OUT, stem + ".mp3")
                    wav = os.path.join(OUT, stem + ".wav")
                    jobs.append((text, voice, mp3))
                    manifest.append((wi, text, voice, pitch, wav))
    sem = asyncio.Semaphore(4)

    async def run(text, voice, mp3):
        async with sem:
            try:
                await synth_one(text, voice, mp3)
            except Exception as e:
                print("TTS FAIL", text, voice, e)

    await asyncio.gather(*(run(t, v, m) for t, v, m in jobs))

    for wi, text, voice, pitch, wav in manifest:
        stem = os.path.splitext(os.path.basename(wav))[0]
        mp3 = os.path.join(OUT, stem + ".mp3")
        if not os.path.exists(mp3):
            continue
        if not os.path.exists(wav):
            af = "asetrate=19200,aresample=16000,atempo=0.833333" if pitch == "child" else "anull"
            subprocess.run([FF, "-y", "-loglevel", "error", "-i", mp3,
                            "-af", af, "-ac", "1", "-ar", "16000", wav], check=True)

    manifest_path = os.path.join(BASE, "templates_manifest.txt")
    with open(manifest_path, "w", encoding="utf-8") as f:
        for wi, text, voice, pitch, wav in manifest:
            if os.path.exists(wav):
                f.write("%d|%s|%s|%s|%s\n" % (wi, text, voice, pitch, wav.replace("\\", "/")))
    print("manifest", manifest_path, "templates", sum(1 for x in manifest if os.path.exists(x[4])))


asyncio.run(main())
