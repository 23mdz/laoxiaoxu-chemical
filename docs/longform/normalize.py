# -*- coding: utf-8 -*-
"""统一引号风格，并输出每节字数分布，便于发现过薄的段落。"""
import re

PATH = r"F:\mod\Chemical\docs\机械动力与坍毁化合-万字解析.md"
CJK = re.compile(r"[\u4e00-\u9fff]")

with open(PATH, encoding="utf-8-sig") as f:
    doc = f.read()

before = {c: doc.count(c) for c in "“”‘’"}
doc = doc.replace("“", '"').replace("”", '"').replace("‘", "'").replace("’", "'")

with open(PATH, "w", encoding="utf-8", newline="\n") as f:
    f.write(doc)

print("替换前后弯引号计数:", before)
print("总汉字数:", len(CJK.findall(doc)))

# 每节字数
sections = []
for line in doc.splitlines():
    if line.startswith("### "):
        sections.append([line[4:], 0])
    elif sections and not line.startswith(("#", "---", "|", ">")):
        sections[-1][1] += len(CJK.findall(line))

short = [(t, n) for t, n in sections if n < 700]
print("小节数:", len(sections), " 低于700汉字的节:", short)
for t, n in sections:
    print(f"{n:5d}  {t}")
