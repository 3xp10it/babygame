# 宝宝乐园

给 2-5 岁的小朋友做的认知小游戏。一个 APK，打开就能玩，没有广告、没有内购、
不联网、不收集任何数据。

画面全部用 Canvas 现画（除了拼图和认知题用的图片素材），语音是预合成的 mp3，
所以断网也能用，也不会因为 TTS 引擎不同而变调。

## 八种玩法

| 模式 | 内容 |
|---|---|
| 认一认 | 一轮 10 题混合四种小题型：听名字找图、认形状、听叫声猜动物、看表情 |
| 找颜色 | 按语音提示找出指定颜色 |
| 数一数 | 找出对应数量的苹果（练数量匹配） |
| 认数字 | 听数字找数字 1~10 |
| 比一比 | 大/小、高/低、胖/瘦、多/少、长/短、粗/细 |
| 拼图 | 把打散的碎片拖回原位，2×2 起步，连对两次升 3×3 |
| 翻翻牌 | 两两配对找一样的图，6 张起步，逐步升到 12 张 |
| 分一分 | 把小动物拖进对应的家，2 类起步，逐步升到 3 类 |

认一认的四种题型在一轮里的顺序是固定的：名字 → 表情 → 形状 → 叫声 →
名字 → 表情 → 形状 → 叫声 → 名字 → 叫声，选项数仍是 2/2/3/3/4/4/6/6/9/9。
听叫声那两题右上角有「再听一遍」，点一下只重放叫声。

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

台词表（GameView 里的常量）
  └─ gen_voice.py        用 edge-tts 批量合成 mp3，输出 assets/*.mp3
```

`gen_voice.py` 需要 `edge-tts`（`pip install edge-tts`），跑之前要联网。
`prepare_images.py` 需要 `Pillow`。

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
  GameView.java       所有画面和玩法逻辑（约 3000 行 Canvas 绘制）
tools/                调试用的小工具（模板匹配、按键检测等，非运行必需）
build.py              免 Gradle 编译脚本
```

## License

MIT
