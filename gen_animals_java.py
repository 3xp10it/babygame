"""从 gen_voice.py 的 ANIMALS 表生成 Java 数组代码，保证索引一一对应。"""
import io
import re

src = open(r"C:\Android\dev\babygame\gen_voice.py", encoding="utf-8").read()
block = re.search(r"ANIMALS = \[(.*?)\n\]", src, re.S).group(1)
rows = re.findall(r'\("([^"]+)",\s*"([^"]*)",\s*"[^"]+"\)', block)

EMOJI = [
    "🐕", "🐈", "🐓", "🦆", "🐄", "🐑", "🐖", "🐸", "🐘", "🦁",
    "🐯", "🐒", "🐰", "🐼", "🐟", "🐦", "🐢", "🦋",
    "🐍", "🐝", "🕷️", "🦂", "🐊", "🐻", "🦀",
    "@moth", "🐛",   # 飞蛾没有 emoji，用 @moth 标记走手绘分支
    "🐴", "🕊️", "🦚", "🐿️", "🦔", "🦊", "🦒", "🦓", "🐌", "🐜", "🐬", "🐳", "🦉",
    # --- 常见职业 ---
    "👮", "🚒", "👨‍⚕️", "📦", "💇", "👨‍🍳", "👩‍🏫",
    # --- 常见工具 / 物品 ---
    "🚗", "✈️", "🚜", "🔨", "🥚", "🥛", "🌀", "🖱️", "📱",
    # --- 常见蔬菜水果 ---
    "🍎", "🍌", "🍇", "🍉", "🍓", "🥕", "🍅", "🥬", "🌽",
]

assert len(rows) == len(EMOJI), "%d vs %d" % (len(rows), len(EMOJI))

out = io.StringIO()
out.write("    private static final String[][] ANIMALS = {\n")
for i, ((name, sound), emo) in enumerate(zip(rows, EMOJI)):
    out.write('            {"%s", "%s", "%s"},\n' % (emo, name, sound))
out.write("    };\n")

code = out.getvalue()
open(r"C:\Android\dev\babygame\animals_java.txt", "w", encoding="utf-8").write(code)
print("生成 %d 个动物" % len(rows))
for i, (name, emo) in enumerate(zip(rows, EMOJI)):
    print("  %2d %-6s %s" % (i, name, emo))
