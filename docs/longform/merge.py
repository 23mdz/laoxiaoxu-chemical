# -*- coding: utf-8 -*-
"""合并四篇长文为一份完整文档，统计汉字数并输出结构校验信息。"""
import re

BASE = r"F:\mod\Chemical\docs\longform"
OUT = r"F:\mod\Chemical\docs\机械动力与坍毁化合-万字解析.md"
CJK = re.compile(r"[\u4e00-\u9fff]")


def read(name):
    with open(BASE + "\\" + name, encoding="utf-8-sig") as f:
        return f.read().strip()


def hanzi(s):
    return len(CJK.findall(s))


intro = read("00-intro.md")
part1 = read("01-create-fun.md")
part2 = read("02-destroy-fun.md")
part3 = read("03-create-style.md")
part4 = read("04-destroy-style.md")
outro = read("05-outro.md")
src = read("06-sources.md")

# 在引言之前插入目录
cut = intro.index("\n## 引言")
head, rest = intro[:cut], intro[cut:]

toc = """## 目录

- 引言：两个模组，两种"好玩"
- 第一部分　机械动力：为什么好玩
- 第二部分　坍毁化合：为什么好玩
- 第三部分　机械动力的特征与设计风格
- 第四部分　坍毁化合的特征与设计风格
- 结语：一张对照表，和三件表外的事
- 附：资料来源与说明
"""

parts = [
    (part1, "## 第一部分　机械动力：为什么好玩"),
    (part2, "## 第二部分　坍毁化合：为什么好玩"),
    (part3, "## 第三部分　机械动力的特征与设计风格"),
    (part4, "## 第四部分　坍毁化合的特征与设计风格"),
]

doc = head.rstrip() + "\n\n" + toc + rest
for text, title in parts:
    doc += "\n\n---\n\n" + title + "\n\n" + text
doc += "\n\n---\n\n" + outro
doc += "\n\n---\n\n" + src + "\n"

with open(OUT, "w", encoding="utf-8", newline="\n") as f:
    f.write(doc)

print("总汉字数:", hanzi(doc))
print("引出/结语/附录:", hanzi(intro), hanzi(outro), hanzi(src))
for text, title in parts:
    print(title.split("　")[1] if "　" in title else title, hanzi(text))
print("H2 标题:")
for line in doc.splitlines():
    if line.startswith("## "):
        print("  ", line)
print("H1 数量:", sum(1 for l in doc.splitlines() if l.startswith("# ")))
print("H3 数量:", sum(1 for l in doc.splitlines() if l.startswith("### ")))
