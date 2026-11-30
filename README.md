# 宝宝乐园

给 2-5 岁的小朋友做的认知小游戏。一个 APK，打开就能玩，没有广告、没有内购、
不联网、不收集任何数据。

画面全部用 Canvas 现画（除了拼图和认知题用的图片素材），语音是预合成的 mp3，
所以断网也能用，也不会因为 TTS 引擎不同而变调。

## 八种玩法

| 模式 | 内容 |
|---|---|
| 认一认 | 一轮 10 题混合四种小题型：听名字找图、认形状、听真实动物叫声猜动物、看表情 |
| 认颜色 | 按语音提示找出指定颜色 |
| 数一数 | 找出对应数量的苹果（练数量匹配） |
| 比一比 | 大/小、高/低、胖/瘦、多/少、长/短、粗/细 |
| 拼图 | 把打散的碎片拖回原位，2×2 起步，连对两次升 3×3；专注模式第 10 题换成滑块拼图（挪一步拼回原图） |
| 翻翻牌 | 两两配对找一样的图，6 张起步，逐步升到 12 张 |
| 喂小动物 | 凭常识把食物拖给爱吃它的动物（狗啃骨头、猫吃鱼、兔爱胡萝卜、熊猫吃竹子、小鸡吃谷子、猴子吃香蕉、小羊吃青草、鸽子吃玉米粒）。动物几只就配几个食物，一一对应没有多余；2 只起步，连对升到 3 只、4 只。没有任何文字或气泡提示，喂对有咀嚼、打勾和常识播报 |
| 捉迷藏 | 小动物藏在草丛里，根据语音提示找出是谁 |

认一认的四种题型在一轮里的顺序是固定的：名字 → 表情 → 形状 → 叫声 →
名字 → 表情 → 形状 → 叫声 → 名字 → 叫声，选项数仍是 2/2/3/3/4/4/6/6/9/9。
声音题用的是真实动物音效，不是 TTS 念「汪汪」；右上角有「再听一遍」，点一下只重放叫声。
表情题用“高兴 / 生气 / 难过 / 害怕 / 讨厌 / 困了 / 喜欢”七张清晰儿童表情图，图和答案一一对应。

## 针对 2-5 岁的设计

- **答错不惩罚**：只是抖一下 + 说「再试一次」，不扣分、不结束、不弹出失败页
- **难度曲线**：其他玩法选项从 2 个起步，连对 2 个后升到 3 个；
  认一认一轮固定 10 题，选项数依次 2/2/3/3/4/4/6/6/9/9，
  答完一轮放庆祝动画，第 11 题回到 2 选一
- **干扰项越来越像**：认一认从同一类里挑干扰项（小狗配小猫、苹果配香蕉、
  大象配熊猫），不是随便抓一个差异巨大的来凑数
- **手指友好**：所有可点区域不小于 120dp
- **即时反馈**：每次点击都有缩放弹跳 + 彩纸 + 语音
- **拼图判定严格**：碎片必须拖到自己那个格子（重叠 > 35% 才吸附），
  随手丢进底板不算数；底板下面垫一张半透明原图当提示

## 编译

不用 Gradle，`build.py` 直接调 aapt2 → javac → d8 → zipalign → apksigner：

```bash
python build.py
```

路径可以用环境变量覆盖，和 [lanvideo](https://github.com/3xp10it/lanvideo)、
[kidscreen](https://github.com/3xp10it/kidscreen) 是同一套：

| 变量 | 默认值 |
|---|---|
| `ANDROID_DEV` | `C:\Android\dev` |
| `ANDROID_BUILD_TOOLS` | `<DEV>\android-14` |
| `ANDROID_JAR` | `<DEV>\android-13\android.jar` |
| `JAVA_BIN` | `<DEV>\jdk-17.0.21.1+2\bin` |

## 素材是怎么来的

`assets/` 里的东西都是脚本生成的，不是手工做的：

```
gen_images/          AI 生成的原始图片（16 张）
  └─ prepare_images.py   缩放优化到 480px，输出 assets/sh1..sh10.png、col0..col5.png

桌面/情绪表情/      用户提供的 7 张儿童表情图
  └─ prepare_faces.py    裁掉标题和水印，输出 assets/face0..face6.png

Mixkit / Wikimedia Commons / FesliyanStudios 的真实动物音效
  └─ prepare_sounds.py   裁成短音效，和提示语拼成 assets/v{i}q / v{i}f

台词表（GameView 里的常量）
  └─ gen_voice.py        用 edge-tts 批量合成 mp3，输出 assets/*.mp3

Noto Emoji 矢量 SVG（CDN）
  └─ render_hd_emoji.py  渲染成 512×512 PNG，覆盖 assets/e<code>.png
  └─ gen_emoji_png.py    早期 128px 版本（已被 512px 替代）

单只青蛙叫声
  └─ fix_frog_sound.py   裁剪 + loudnorm，输出 assets/v7f.mp3 / v7q.mp3
```

`gen_voice.py` 需要 `edge-tts`（`pip install edge-tts`），跑之前要联网。
`prepare_images.py` / `prepare_faces.py` 需要 `Pillow`；`prepare_sounds.py` 需要
`imageio-ffmpeg`。声音素材来源见 `prepare_sounds.py` 里的 `SOURCES` 列表。

命名全部 ASCII：Android 的 assets 对非 ASCII 文件名不友好。

```
a{i}q / a{i}c / a{i}f    第 i 个认知题的题目 / 答对 / 自由玩
c{i}q / c{i}c            颜色题
n{k}q / n{k}c            数量题
w0..w2                   答错提示
```

## 代码结构

```
src/com/wb/babygame/
  MainActivity.java   入口：全屏、常亮、语音播放（SoundPool/MediaPlayer）
  GameView.java       所有画面和玩法逻辑（约 5700 行 Canvas 绘制）
tools/                调试用的小工具（模板匹配、按键检测等，非运行必需）
build.py              免 Gradle 编译脚本
```

## License

MIT
