# -*- coding: utf-8 -*-
"""把青蛙叫声换成单只青蛙清晰的「呱—呱—呱—呱」（cand_single_frog.oga）。
原 frog_fixed.mp3 是欧洲林蛙合唱，听起来像低沉背景噪音，宝宝分辨不出。
生成：assets/v7f.mp3（纯叫声）、assets/v7q.mp3（听一听，+叫声+，是谁在叫？）
用法：C:/Python314/python.exe fix_frog_sound.py
"""
import os
import subprocess

FF = r"C:\Python314\Lib\site-packages\imageio_ffmpeg\binaries\ffmpeg-win-x86_64-v9.0.2.exe"
BASE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.join(BASE, "assets")
TMP = os.path.join(BASE, "sound_tmp")
SRC = os.path.join(TMP, "cand_single_frog.oga")   # 单只青蛙，4 声间隔清晰
CLEAN = os.path.join(TMP, "frog_single_clean.mp3")
START = os.path.join(TMP, "vstart_tight.mp3")
END = os.path.join(TMP, "vend_tight.mp3")


def run(args):
    r = subprocess.run(args, capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError("ffmpeg failed:\n%s" % r.stderr[-1200:])


def main():
    for p in (SRC, START, END):
        if not os.path.exists(p):
            raise RuntimeError("missing %s" % p)
    # 裁首尾静音、保留 4 声之间的自然停顿、提音量到和其他动物一致
    af = ("silenceremove=start_periods=1:start_duration=0.05:start_threshold=-40dB,"
          "highpass=f=70,loudnorm=I=-16:TP=-2:LRA=11")
    run([FF, "-y", "-i", SRC, "-af", af, "-ar", "44100", "-ac", "1",
         "-c:a", "libmp3lame", "-b:a", "96k", CLEAN])
    # 纯叫声
    run([FF, "-y", "-i", CLEAN, "-c", "copy", os.path.join(ASSETS, "v7f.mp3")])
    # 问题句：听一听， + 叫声 + ，是谁在叫？
    run([FF, "-y", "-i", START, "-i", CLEAN, "-i", END,
         "-filter_complex", "[0:a][1:a][2:a]concat=n=3:v=0:a=1[out]",
         "-map", "[out]", "-ar", "44100", "-ac", "1",
         "-c:a", "libmp3lame", "-b:a", "96k", os.path.join(ASSETS, "v7q.mp3")])
    for f in ("v7f.mp3", "v7q.mp3"):
        p = os.path.join(ASSETS, f)
        print("%s = %d B" % (f, os.path.getsize(p)))


if __name__ == "__main__":
    main()
