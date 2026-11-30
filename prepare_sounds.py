# -*- coding: utf-8 -*-
"""把真实动物音效做成 assets/v{i}f.mp3 和 v{i}q.mp3。

v{i}f：只放叫声，供「再听一遍」使用。
v{i}q：「听一听，」+ 叫声 +「，是谁在叫？」无缝拼接，中间不插静音。
       宝宝说完「听一听」立刻能听到叫声，不会以为卡住了。

素材来自 Mixkit / Wikimedia Commons / FesliyanStudios 的公开音效。
"""
import os
import subprocess
import time
import urllib.parse
import urllib.request

from imageio_ffmpeg import get_ffmpeg_exe

OUT = r"C:\Android\dev\babygame\assets"
TMP = r"C:\Android\dev\babygame\sound_tmp"
FFMPEG = get_ffmpeg_exe()
CLIP_SECONDS = 3.2
START = int(os.environ.get("SOUND_START", "0"))
# 已缓存的原始素材/裁剪音效直接复用，只重拼 v{i}q，不必每次都重新下载。
REUSE_CACHE = os.environ.get("SOUND_REUSE_CACHE", "1") == "1"

# 鲸鱼已从叫声题库移除（真实鲸鸣离小朋友太远、辨识度低），不再生成 v20。
# 海豚之前也用 TTS（念「吱吱」完全不像），现改为真实海豚叫声录音。
OVERRIDE = {
}

# i = GameView.SOUND_IDX 中的下标；螃蟹没有稳定可辨认的叫声，已从这个题库移除。
#
# 重要：音效必须和标注的动物一一对应。之前用错位正则抓候选，导致 id=1751
# （其实是牛叫）被当成老虎、id=61（流水鸟叫）被当成狮子，孩子听到牛叫却在
# 选项里找不到牛。这次全部按 Mixkit 页面「按卡片块」正确解析后的 id 重新挑选。
SOURCES = [
    (0, "小狗 Dog barking twice",
     "https://assets.mixkit.co/active_storage/sfx/1/1-preview.mp3"),
    (1, "小猫 Sweet kitty meow",
     "https://assets.mixkit.co/active_storage/sfx/93/93-preview.mp3"),
    (2, "小鸡 Chickens clucking",
     "https://assets.mixkit.co/active_storage/sfx/1772/1772-preview.mp3"),
    (3, "小鸭 Mallard XC62258（旧 Domestic duck 是宽带噪音，不像鸭叫）",
     "LOCAL:duck_fixed.mp3"),
    (4, "奶牛 Cow single moo",
     "https://assets.mixkit.co/active_storage/sfx/1747/1747-preview.mp3"),
    (5, "小羊 Sheep bleat",
     "https://upload.wikimedia.org/wikipedia/commons/2/28/Sheep_bleat.ogg"),
    (6, "小猪 Pig grunting",
     "https://assets.mixkit.co/active_storage/sfx/3/3-preview.mp3"),
    # 原来用的 Mixkit 1241 标着 Frogs croaking，实际是夜间虫鸣+鸟叫环境音，
    # 截前 3.2 秒全是高频啾啾声，宝宝听着像鸟叫。改用 Wikimedia 真实蛙鸣录音，
    # 取 50s 起 3.2s 的单段合唱（主频约 330Hz）。
    # 来源：Rana temporaria croaking at Muhalnitsa, Bulgaria，作者 Dimitǎr Boevski，
    #       CC BY-SA 4.0（https://commons.wikimedia.org/wiki/File:Rana_temporaria_croaking_at_Muhalnitsa,_Botevgrad,_Bulgaria.ogg）
    (7, "青蛙 Rana temporaria croaking（真实蛙鸣）",
     "LOCAL:frog_fixed.mp3"),
    (8, "大象 Elephant trumpeting",
     "https://upload.wikimedia.org/wikipedia/commons/4/40/Elephant_voice_-_trumpeting.ogg"),
    (9, "狮子 Wild lion roar",
     "https://assets.mixkit.co/active_storage/sfx/6/6-preview.mp3"),
    (10, "老虎 Aggressive beast roar",
     "https://assets.mixkit.co/active_storage/sfx/13/13-preview.mp3"),
    (11, "猴子 Monkey excited screech",
     "https://assets.mixkit.co/active_storage/sfx/105/105-preview.mp3"),
    (12, "小鸟 Birds singing in the trees",
     "https://assets.mixkit.co/active_storage/sfx/17/17-preview.mp3"),
    (13, "蛇 Rattlesnake hissing",
     "https://www.fesliyanstudios.com/soundeffects-download.php?id=6921"),
    (14, "蜜蜂 Bee buzz",
     "https://assets.mixkit.co/active_storage/sfx/1926/1926-preview.mp3"),
    (15, "熊 Bear growl",
     "https://upload.wikimedia.org/wikipedia/commons/4/4e/Bear_growl.ogg"),
    (16, "马 Horse stallion neigh",
     "https://assets.mixkit.co/active_storage/sfx/76/76-preview.mp3"),
    (17, "鸽子 Pigeon coo",
     "https://assets.mixkit.co/active_storage/sfx/74/74-preview.mp3"),
    (18, "孔雀 Peacock squeak",
     "https://assets.mixkit.co/active_storage/sfx/1011/1011-preview.mp3"),
    (19, "海豚 Freesound Dolphins.wav by AugustSandberg（旧频段是水下噪音）",
     "LOCAL:dolphin_fixed.mp3"),
    # 鲸鱼 (20) 已移除，索引 21 猫头鹰保持不变，避免音效文件错位。
    (21, "猫头鹰 Owl shriek",
     "https://assets.mixkit.co/active_storage/sfx/2479/2479-preview.mp3"),
]


def run(args):
    r = subprocess.run(args, capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError("ffmpeg failed: %s\n%s" % (" ".join(args), r.stderr[-1200:]))


def trim_silence(src, dst, trim_end=True):
    """裁掉 edge-tts 生成的首尾静音。

    「听一听，」这条只有 0.55 秒语音，edge-tts 却在尾部补了 0.89 秒静音；
    不裁掉的话，即使拼接时不插 silence，宝宝听完「听一听」还是要等近一秒
    才听到叫声，正是反馈里说的「停了 1-2 秒」。

    trim_end 只对提示短句用：海豚/鲸鱼的音效本身由多声叫组成，中间有自然
    停顿，套用 stop_periods 会在第一处停顿把后半截全丢掉。
    """
    af = "silenceremove=start_periods=1:start_duration=0.05:start_threshold=-40dB"
    if trim_end:
        af += ":stop_periods=1:stop_duration=0.05:stop_threshold=-40dB"
    run([FFMPEG, "-y", "-i", src, "-af", af, "-ar", "44100", "-ac", "1",
         "-c:a", "libmp3lame", "-b:a", "96k", dst])
    return dst


def download(url, path):
    # Wikimedia 对 Python urllib 的连续请求会返回 429；同一台机器上的 curl 正常。
    args = ["curl", "-L", "-s", "-S", "--max-time", "60",
            "--retry", "8", "--retry-delay", "10", "--retry-all-errors",
            "-A", "Mozilla/5.0 (babygame sound builder)",
            "-e", urllib.parse.urljoin(url, "/"),
            "-o", path, "-w", "%{http_code} %{content_type}", url]
    r = subprocess.run(args, capture_output=True, text=True)
    info = r.stdout.strip().split()
    if r.returncode != 0 or not info or info[0] != "200" or "text/html" in " ".join(info[1:]):
        raise RuntimeError("curl failed: %s %s %s" % (url, info, r.stderr[-500:]))
    size = os.path.getsize(path)
    if size < 2000:
        raise RuntimeError("download too small: %d B" % size)
    return size


def main():
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(TMP, exist_ok=True)

    start_raw = os.path.join(OUT, "vstart.mp3")
    end_raw = os.path.join(OUT, "vend.mp3")
    for path in (start_raw, end_raw):
        if not os.path.exists(path):
            raise RuntimeError("先运行 gen_voice.py 生成 %s" % os.path.basename(path))
    start = trim_silence(start_raw, os.path.join(TMP, "vstart_tight.mp3"))
    end = trim_silence(end_raw, os.path.join(TMP, "vend_tight.mp3"))

    for path in OVERRIDE.values():
        if not os.path.exists(path):
            raise RuntimeError("缺少 TTS 音效 %s，不能回退成原始录音" % path)

    for i, label, url in SOURCES:
        if i < START:
            continue
        ext = os.path.splitext(urllib.parse.urlparse(url).path)[1].lower()
        if ext not in (".mp3", ".ogg", ".oga", ".wav", ".flac", ".m4a"):
            ext = ".mp3"       # FesliyanStudio 的 download.php 实际返回 mp3
        src = os.path.join(TMP, "src%02d%s" % (i, ext))
        clean = os.path.join(TMP, "clean%02d.mp3" % i)
        sound_out = os.path.join(OUT, "v%df.mp3" % i)
        question_out = os.path.join(OUT, "v%dq.mp3" % i)

        if i in OVERRIDE:
            raw = OVERRIDE[i]            # 海豚 / 鲸鱼：沿用已有 TTS 播报
            sound = trim_silence(raw, os.path.join(TMP, "tts%02d_tight.mp3" % i),
                                 trim_end=False)   # 只去开头静音，保留多声叫之间的停顿
            size = os.path.getsize(raw)
        else:
            sound = clean
            is_local = url.startswith("LOCAL:")
            # 本地候选（如手挑的鸭叫/海豚叫声段）：直接从 sound_tmp 取，不再下载
            local_src = os.path.join(TMP, url.split(":", 1)[1]) if is_local else src
            if not (REUSE_CACHE and os.path.exists(local_src) and os.path.getsize(local_src) > 2000):
                if not is_local and "upload.wikimedia.org" in url:
                    time.sleep(4.0)      # Wikimedia 对连续下载有 429 限流
                size = download(url, src)
            else:
                size = os.path.getsize(local_src)
            if not (REUSE_CACHE and os.path.exists(clean) and os.path.getsize(clean) > 2000):
                run([FFMPEG, "-y", "-i", local_src, "-t", str(CLIP_SECONDS),
                     "-af", "highpass=f=70,loudnorm=I=-16:TP=-2:LRA=11",
                     "-ar", "44100", "-ac", "1", "-b:a", "96k", clean])
        run([FFMPEG, "-y", "-i", sound, "-c", "copy", sound_out])
        # 「听一听，」→ 立刻是叫声 →「，是谁在叫？」；中间不插静音。
        run([FFMPEG, "-y", "-i", start, "-i", sound, "-i", end,
             "-filter_complex", "[0:a][1:a][2:a]concat=n=3:v=0:a=1[out]",
             "-map", "[out]", "-ar", "44100", "-ac", "1",
             "-c:a", "libmp3lame", "-b:a", "96k", question_out])
        print("[%2d] %-35s src=%7d B  f=%7d B  q=%7d B" % (
            i, label, size, os.path.getsize(sound_out), os.path.getsize(question_out)))
        time.sleep(0.5)

    patch_frog_answer()


def patch_frog_answer():
    """青蛙答对语音 a7c.mp3 = 纯 TTS「答对了，青蛙」，不带任何蛙鸣。

    用户明确要求：捉迷藏/认一认答对青蛙时只播「答对了，青蛙」，
    不要再播后面那段真实蛙鸣（之前为修「呱呱呱不像真叫声」拼进去的），
    否则点对了会听成两段声音。

    edge-tts 这条 2.71s 语音里：0.2-0.6s"答对了！"，0.6-1.2s 句间停顿，
    1.3-1.8s"青蛙"，1.8s 之后尾部静音。直接 silenceremove 会连停顿后的
    "青蛙"一起切掉，所以按包络精确截两段拼起来，只保留人声。
    """
    import asyncio
    import edge_tts

    raw = os.path.join(TMP, "a7c_prefix_raw.mp3")

    async def gen():
        c = edge_tts.Communicate("答对了，青蛙", "zh-CN-XiaoyiNeural", rate="-6%")
        await c.save(raw)

    asyncio.run(gen())
    out = os.path.join(OUT, "a7c.mp3")
    concat = ("[0:a]atrim=start=0.20:end=0.68,asetpts=PTS-STARTPTS[a];"
              "[0:a]atrim=start=1.28:end=1.84,asetpts=PTS-STARTPTS[b];"
              "[a][b]concat=n=2:v=0:a=1[out]")
    run([FFMPEG, "-y", "-i", raw, "-filter_complex", concat, "-map", "[out]",
         "-ar", "44100", "-ac", "1", "-b:a", "96k", out])
    print("[frog] a7c = 纯 TTS「答对了，青蛙」（无蛙鸣，%d B）" % os.path.getsize(out))


if __name__ == "__main__":
    main()
