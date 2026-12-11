# -*- coding: utf-8 -*-
"""把指定 Markdown 文件里的弯引号统一成直引号，并报告替换情况。"""
import re
import sys

PATH = sys.argv[1]
CJK = re.compile(r"[\u4e00-\u9fff]")

with open(PATH, encoding="utf-8-sig") as f:
    doc = f.read()

before = {c: doc.count(c) for c in "“”‘’"}
doc = doc.replace("“", '"').replace("”", '"').replace("‘", "'").replace("’", "'")

with open(PATH, "w", encoding="utf-8", newline="\n") as f:
    f.write(doc)

print("替换前弯引号:", before)
print("汉字数:", len(CJK.findall(doc)))
