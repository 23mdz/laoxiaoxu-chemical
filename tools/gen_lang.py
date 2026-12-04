"""Generates the missing chemical.substance.* / chemical.reaction.* lang keys
from the shipped data and adds the handful of UI keys that the code uses but
the lang files did not define.

Idempotent: existing keys are left alone (except the fixed overrides below),
files are written as UTF-8 without BOM and keep the CRLF line endings of the
originals.
"""
import glob
import io
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

FIXED = {
    "en_us": {
        "chemical.jei.substances": "Chemical Substances",
        "chemical.jei.reactions": "Chemical Reactions",
        "chemical.msg.ph": "pH %s",
        "chemical.msg.compressor_on": "Compressor on",
        "chemical.msg.compressor_off": "Compressor off",
        "chemical.msg.jacket_filled": "Filled the jacket with %s mL of coolant",
        "chemical.msg.jacket_drained": "Drained %s mL of coolant from the jacket",
        "chemical.msg.jacket_water_only": "The cooling jacket only takes water",
        "chemical.msg.jacket_full": "The jacket is full",
        "chemical.reactor.funnel": "Funnel %s mL (dose %s mL/tick)",
    },
    "zh_cn": {
        "chemical.jei.substances": "化学物质",
        "chemical.jei.reactions": "化学反应",
        "chemical.msg.ph": "pH %s",
        "chemical.msg.compressor_on": "压缩机已开启",
        "chemical.msg.compressor_off": "压缩机已关闭",
        "chemical.msg.jacket_filled": "已向夹套注入 %s mL 冷却水",
        "chemical.msg.jacket_drained": "已从夹套取出 %s mL 冷却水",
        "chemical.msg.jacket_water_only": "冷却夹套只接受水",
        "chemical.msg.jacket_full": "夹套已满",
        "chemical.reactor.funnel": "滴加漏斗 %s mL（速率 %s mL/tick）",
    },
}


def load_entries(path, key):
    data = json.load(io.open(path, encoding="utf-8"))
    if isinstance(data, list):
        return data
    return data.get(key, [])


def collect(pattern, key):
    result = {}
    for path in sorted(glob.glob(os.path.join(ROOT, pattern))):
        for entry in load_entries(path, key):
            ident = entry.get("id")
            if ident:
                result[ident] = (entry.get("name_en") or ident, entry.get("name_zh") or ident)
    return result


def main():
    substances = collect("src/main/resources/data/chemical/substances/*.json", "substances")
    reactions = collect("src/main/resources/data/chemical/reactions/*.json", "reactions")
    sys.stderr.write("substances=%d reactions=%d\n" % (len(substances), len(reactions)))

    for lang, fixed in FIXED.items():
        path = os.path.join(ROOT, "src/main/resources/assets/chemical/lang", lang + ".json")
        with io.open(path, encoding="utf-8-sig") as f:
            text = f.read()
        data = json.loads(text)
        added = 0
        for ident, (en, zh) in sorted(substances.items()):
            key = "chemical.substance." + ident
            if key not in data:
                data[key] = en if lang == "en_us" else zh
                added += 1
        for ident, (en, zh) in sorted(reactions.items()):
            key = "chemical.reaction." + ident
            if key not in data:
                data[key] = en if lang == "en_us" else zh
                added += 1
        for key, value in fixed.items():
            if data.get(key) != value:
                data[key] = value
                added += 1
        output = json.dumps(data, indent=2, ensure_ascii=False) + "\n"
        with io.open(path, "w", encoding="utf-8", newline="\r\n") as f:
            f.write(output)
        sys.stderr.write("%s: %d entries, %d added/updated\n" % (lang, len(data), added))

    # every key must exist in both languages
    en = json.load(io.open(os.path.join(ROOT, "src/main/resources/assets/chemical/lang/en_us.json"),
                           encoding="utf-8"))
    zh = json.load(io.open(os.path.join(ROOT, "src/main/resources/assets/chemical/lang/zh_cn.json"),
                           encoding="utf-8"))
    only_en = sorted(set(en) - set(zh))
    only_zh = sorted(set(zh) - set(en))
    if only_en or only_zh:
        sys.stderr.write("key mismatch: en-only=%s zh-only=%s\n" % (only_en[:10], only_zh[:10]))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
