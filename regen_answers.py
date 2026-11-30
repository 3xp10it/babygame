# -*- coding: utf-8 -*-
"""强制重新生成所有「答对语音」，统一「答对了，【名字】」格式，
并用包络分析精确裁掉尾部静音（保留句间停顿，避免把名字段切掉）。

背景：旧脚本批量 silenceremove 把部分语音的名字段误裁；且文本里
「答对了！」感叹号后 TTS 停顿含糊。这里统一改成「答对了，」并从
源头重新生成，保证每条都完整说出「答对了，名字」。
"""
import asyncio
import os
import sys
import wave
import tempfile

import numpy as np
import edge_tts
import imageio_ffmpeg

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_voice as G

OUT = G.OUT
FFMPEG = imageio_ffmpeg.get_ffmpeg_exe()
VOICE = G.VOICE
RATE = G.RATE


def is_answer_key(name):
    """答对语音：aNc / cNc / gNc / fNc / dNc / pNc / [nebls]Ndc / faN"""
    if name.startswith("fa"):
        return True
    if not name.endswith("c"):
        return False
    # 排除 aNq/fNq 等（以 q/f 结尾，已排除）；c 结尾都是答对
    return True


def last_voice_sec(path):
    """用包络找最后一段有效声音的结束时间（秒）。"""
    wav = tempfile.mktemp(suffix=".wav")
    try:
        import subprocess
        subprocess.run([FFMPEG, "-y", "-i", path, "-ar", "16000", "-ac", "1", wav],
                       capture_output=True)
        w = wave.open(wav)
        n = w.getnframes()
        x = np.frombuffer(w.readframes(n), dtype=np.int16).astype(float) / 32768.0
        w.close()
    finally:
        if os.path.exists(wav):
            os.remove(wav)
    if len(x) == 0:
        return 0.0
    hop = 160  # 10ms
    frames = [np.sqrt(np.mean(x[i:i + hop] ** 2)) for i in range(0, len(x) - hop, hop)]
    if not frames:
        return 0.0
    peak = max(frames)
    th = peak * 0.06
    last = 0
    for i in range(len(frames) - 1, -1, -1):
        if frames[i] > th:
            last = (i + 1) * hop / 16000.0
            break
    return last


async def gen_one(name, text):
    raw = tempfile.mktemp(suffix=".mp3")
    for attempt in range(4):
        try:
            c = edge_tts.Communicate(text, VOICE, rate=RATE)
            await c.save(raw)
            if os.path.exists(raw) and os.path.getsize(raw) > 1000:
                break
        except Exception as exc:
            print("   重试 %d %s: %s" % (attempt + 1, name, exc))
            await asyncio.sleep(2)
    else:
        return name, 0, False

    end = last_voice_sec(raw) + 0.12  # 保留 120ms 收尾，不碰句间停顿
    import subprocess
    out = os.path.join(OUT, name + ".mp3")
    af = "atrim=start=0:end=%.3f,asetpts=PTS-STARTPTS" % end
    subprocess.run([FFMPEG, "-y", "-i", raw, "-af", af,
                    "-ar", "44100", "-ac", "1", "-b:a", "96k", out],
                   capture_output=True)
    os.remove(raw)
    return name, os.path.getsize(out), True


async def main():
    jobs = [(n, t) for n, t in G.JOBS if is_answer_key(n)]
    print("答对语音共 %d 条，全部强制重新生成" % len(jobs))
    fails = []
    for idx, (name, text) in enumerate(jobs):
        n, size, ok = await gen_one(name, text)
        if ok:
            print("  [%2d/%d] %-10s %6dB  %s" % (idx + 1, len(jobs), n, size, text))
        else:
            fails.append(name)
            print("  [%2d/%d] %-10s 失败 %s" % (idx + 1, len(jobs), n, text))
        await asyncio.sleep(0.12)
    print("\n完成，失败 %d 条 %s" % (len(fails), fails))


if __name__ == "__main__":
    asyncio.run(main())
