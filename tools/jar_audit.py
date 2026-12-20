"""Static jar audit for the Chemical mod.

Checks that every model / blockstate / texture / lang key / recipe / advancement
reference inside the shipped jar actually resolves.  Catches the class of bug
that only shows up in the client log ("Unable to load model", broken recipes,
raw translation keys).

Usage: python tools/jar_audit.py [path/to/jar]
Exit code 0 = clean.
"""

import json
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RELEASE_DIR = ROOT / "release"


def newest_jar() -> Path:
    jars = sorted(RELEASE_DIR.glob("chemical-*.jar"), key=lambda p: p.stat().st_mtime, reverse=True)
    return jars[0] if jars else RELEASE_DIR / "missing.jar"


DEFAULT_JAR = newest_jar()

problems = []
warnings = []


def j(z, name):
    try:
        return json.loads(z.read(name))
    except KeyError:
        return None


def main() -> int:
    jar = Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_JAR
    z = zipfile.ZipFile(jar)
    names = set(z.namelist())

    apparatus = j(z, "assets/chemical/apparatus/builtin.json") or []
    if isinstance(apparatus, dict):
        apparatus = apparatus.get("apparatus", [])
    ids = [a["id"] for a in apparatus]
    placeable = [a["id"] for a in apparatus if "PLACEABLE" in a.get("flags", [])]

    # P1.6: recipe results may name a family id instead of the legacy id. The
    # 36 family items are real registry items but intentionally have no item
    # model yet (P1.8); so they only join the recipe reference set, never the
    # model / blockstate / lang checks above.
    families = j(z, "assets/chemical/apparatus/families.json") or []
    if isinstance(families, dict):
        families = families.get("families", [])
    family_ids = {f["id"] for f in families if isinstance(f, dict) and f.get("id")}
    # P1.5d: a recipe result may be family id + apparatus_variant NBT; the
    # variant must belong to that family (a typo would silently craft the family
    # base item instead of the intended variant).
    family_variants = {f["id"]: set(f.get("variants", []))
                       for f in families if isinstance(f, dict) and f.get("id")}
    variant_recipes = 0
    print(f"jar={jar.name} entries={len(names)} apparatus={len(ids)} placeable={len(placeable)} "
          f"families={len(family_ids)}")

    # 1. item models + their textures
    for aid in ids:
        model_path = f"assets/chemical/models/item/{aid}.json"
        model = j(z, model_path)
        if model is None:
            problems.append(f"missing item model: {model_path}")
            continue
        if "parent" in model and model["parent"].startswith("chemical:"):
            parent = "assets/chemical/models/" + model["parent"].split(":", 1)[1] + ".json"
            if parent not in names:
                problems.append(f"{aid}: item model parent missing: {parent}")
        for tex in model.get("textures", {}).values():
            if tex.startswith("chemical:"):
                tpath = "assets/chemical/textures/" + tex.split(":", 1)[1] + ".png"
                if tpath not in names:
                    problems.append(f"{aid}: missing texture {tpath}")

    # 2. blockstates + block models for placeable apparatus
    for aid in placeable:
        bs_path = f"assets/chemical/blockstates/{aid}.json"
        bs = j(z, bs_path)
        if bs is None:
            problems.append(f"missing blockstate: {bs_path}")
            continue
        for variant in bs.get("variants", {}).values():
            models = variant if isinstance(variant, list) else [variant]
            for m in models:
                mp = m.get("model", "")
                if mp.startswith("chemical:"):
                    p = "assets/chemical/models/" + mp.split(":", 1)[1] + ".json"
                    if p not in names:
                        problems.append(f"{aid}: block model missing: {p}")

    # 3. lang keys
    for lang in ("en_us", "zh_cn"):
        data = j(z, f"assets/chemical/lang/{lang}.json") or {}
        for aid in ids:
            if f"item.chemical.{aid}" not in data:
                problems.append(f"{lang}: missing item.chemical.{aid}")
            if aid in placeable and f"block.chemical.{aid}" not in data:
                problems.append(f"{lang}: missing block.chemical.{aid}")
        for key in ("chemical.msg.indicator_colour", "chemical.indicator.pink",
                    "chemical.indicator.blue", "chemical.msg.dilution_heat",
                    "chemical.msg.dilution_danger", "chemical.msg.endpoint",
                    "chemical.msg.burette_incompatible"):
            if key not in data:
                warnings.append(f"{lang}: missing {key}")

    item_models = {n.split("/")[-1][:-5] for n in names
                   if n.startswith("assets/chemical/models/item/") and n.endswith(".json")}
    item_models.add("formula_block")

    # 4. recipes (family ids are valid ingredient/result/key references too)
    recipe_items = item_models | family_ids
    produced_variants = set()
    for name in sorted(n for n in names if n.startswith("data/chemical/recipes/") and n.endswith(".json")):
        doc = j(z, name)
        if doc is None:
            continue

        def need(iid, where):
            if not iid.startswith("chemical:"):
                return
            short = iid.split(":", 1)[1]
            if short not in recipe_items:
                problems.append(f"{name}:{where}: unknown item {iid}")

        if "result" in doc and isinstance(doc["result"], dict):
            result = doc["result"]
            need(result.get("item", ""), "result")
            short = result.get("item", "").split(":", 1)[-1]
            nbt = result.get("nbt")
            variant = ""
            if isinstance(nbt, str):
                match = re.search(r'apparatus_variant\s*:\s*"([^"]+)"', nbt)
                if match:
                    variant = match.group(1)
            if variant:
                variant_recipes += 1
                produced_variants.add(variant)
                if short in family_variants and variant not in family_variants[short]:
                    problems.append(f"{name}:result: variant {variant} is not in family {short}")
            elif short in family_variants:
                # a family result without the tag is the family base variant
                produced_variants.add(short)
        for ing in doc.get("ingredients", []):
            if isinstance(ing, dict):
                need(ing.get("item", ""), "ingredient")
        for key_val in doc.get("key", {}).values():
            vals = key_val if isinstance(key_val, list) else [key_val]
            for v in vals:
                if isinstance(v, dict):
                    need(v.get("item", ""), "key")

    # P1.5d: every variant of every family must be produced by a bundled
    # crafting recipe. A family result without NBT covers the base variant, so
    # families whose base id equals the family id (test_tube, funnel, ...) pass.
    missing_variants = []
    for family_id, variants in family_variants.items():
        variant_list = list(variants)
        for index, variant in enumerate(variant_list):
            if variant in produced_variants:
                continue
            if index == 0 and family_id in produced_variants:
                continue
            missing_variants.append(variant)
    if missing_variants:
        problems.append(f"variants without a recipe: {', '.join(sorted(missing_variants))}")
    print(f"recipe_results variants={len(produced_variants)} variant_recipes={variant_recipes}")

    # 5. advancements: icon + parent
    adv_names = {n.split("/")[-1][:-5] for n in names
                 if n.startswith("data/chemical/advancements/") and n.endswith(".json")}
    for name in sorted(n for n in names if n.startswith("data/chemical/advancements/") and n.endswith(".json")):
        doc = j(z, name)
        if not doc:
            continue
        icon = (doc.get("display", {}) or {}).get("icon", {})
        if isinstance(icon, dict):
            need_icon = icon.get("item", "")
            if need_icon.startswith("chemical:"):
                short = need_icon.split(":", 1)[1]
                if short not in item_models:
                    problems.append(f"{name}: advancement icon unknown: {need_icon}")
        parent = doc.get("parent")
        if parent and parent.startswith("chemical:"):
            short = parent.split(":", 1)[1]
            if short not in adv_names:
                problems.append(f"{name}: advancement parent missing: {parent}")

    print(f"problems={len(problems)} warnings={len(warnings)}")
    for p in problems[:40]:
        print("  -", p)
    for w in warnings[:15]:
        print("  ~", w)
    return 0 if not problems else 1


if __name__ == "__main__":
    sys.exit(main())
