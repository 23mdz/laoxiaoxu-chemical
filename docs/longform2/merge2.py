# -*- coding: utf-8 -*-
"""合并第二篇（生存影响）长文，统计汉字并校验结构。"""
import re

BASE = r"F:\mod\Chemical\docs\longform2"
OUT = r"F:\mod\Chemical\docs\机械动力与坍毁化合-对生存的影响.md"
CJK = re.compile(r"[\u4e00-\u9fff]")


def read(name):
    with open(BASE + "\\" + name, encoding="utf-8-sig") as f:
        return f.read().strip()


def hanzi(s):
    return len(CJK.findall(s))


intro = read("00-intro.md")
part1 = read("01-create-survival.md")
part2 = read("02-destroy-survival.md")
outro = read("03-outro.md")
src = read("04-sources.md")

cut = intro.index("\n## 引言")
head, rest = intro[:cut], intro[cut:]

toc = """## 目录

- 引言：生存是检验模组的试纸
- 第一部分　机械动力：对生存的影响
- 第二部分　坍毁化合：对生存的影响，与叠加效应
- 结语：装之前，先问三个问题
- 附：口径与资料来源
"""

parts = [
    (part1, "## 第一部分　机械动力：对生存的影响"),
    (part2, "## 第二部分　坍毁化合：对生存的影响，与叠加效应"),
]

doc = head.rstrip() + "\n\n" + toc + rest
for text, title in parts:
    doc += "\n\n---\n\n" + title + "\n\n" + text
doc += "\n\n---\n\n" + outro
doc += "\n\n---\n\n" + src + "\n"

with open(OUT, "w", encoding="utf-8", newline="\n") as f:
    f.write(doc)

print("总汉字数:", hanzi(doc))
print("引言/结语/附录:", hanzi(intro), hanzi(outro), hanzi(src))
for text, title in parts:
    print(title.split("　")[1], hanzi(text))
for line in doc.splitlines():
    if line.startswith("## "):
        print("  ", line)
print("H1:", sum(1 for l in doc.splitlines() if l.startswith("# ")),
      "H3:", sum(1 for l in doc.splitlines() if l.startswith("### ")))
