#!/usr/bin/env python3
"""P1.5d: migrate apparatus recipe results and complete the variant recipes.

Part 1 - result migration
-------------------------
Every crafting result that still names a legacy variant id (e.g.
``chemical:thermometer``, ``chemical:litmus_paper``) is rewritten to the family
item - ``chemical:gauge`` / ``chemical:indicator`` - with the legacy id kept as
``apparatus_variant`` NBT.  The ingredients and any existing container NBT (the
filled bottle results) are preserved; only the variant tag is prepended to the
result.  ``thermometer`` and ``litmus_paper`` were deferred by P1.6 because the
interaction code matched their exact legacy ids; that code is now variant aware
(``VesselInteractions`` / ``VesselBlockEntity``), so the deferral is gone.

Part 2 - variant recipe completion
----------------------------------
The family layer only shrinks the item wall when every legacy variant can still
be crafted.  This tool therefore adds one crafting-table recipe per variant
that has none yet:

* a **base recipe** for a family (first variant in ``families.json``) built
  from vanilla materials;
* a **variant recipe** ``<family item> + <modifier> -> <family item>`` with the
  variant NBT, the crafting-table half of the P1.5 variant switch.

Existing recipes are never overwritten: a recipe that already produces the
variant (crafting or processing) counts as covered.  The generated data is
deterministic, so the tool is idempotent.

Part 3 - variant ingredient normalisation
-----------------------------------------
A variant recipe that still consumes the legacy item id
(``chemical:reagent_bottle``) can never be crafted once the family item is the
only survival source.  For recipe files whose result already carries
``apparatus_variant``, plain apparatus item ingredients are therefore rewritten
to the family id.  Non-variant recipes keep their ingredients untouched (the
P1.6 transition promise), and result container NBT is always preserved.

Run from the repository root:
    python tools/migrate_apparatus_recipes.py --check   # exit 1 when work remains
    python tools/migrate_apparatus_recipes.py --write   # apply the migration
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APPARATUS_DIR = ROOT / "src/main/resources/assets/chemical/apparatus"
RECIPES_DIR = ROOT / "src/main/resources/data/chemical/recipes"

# --------------------------------------------------------------------------- #
# Part 2 tables: one entry per variant that still needs a recipe.  The base
# recipes stay on shapeless, distinctive material mixes so they can never
# collide with a shaped recipe; variant recipes consume the family item plus
# one modifier, chosen from the variant's shape / colour / function.
# --------------------------------------------------------------------------- #
BASE_RECIPES: dict[str, list[str]] = {
    "retort": ["minecraft:glass"] * 5,
    "evaporating_dish": ["minecraft:glass", "minecraft:glass", "minecraft:clay_ball"],
    "measuring_cylinder": ["minecraft:glass", "minecraft:glass", "minecraft:paper"],
    "gas_bottle": ["minecraft:glass"] * 4 + ["minecraft:iron_ingot"],
    "gas_generator": ["minecraft:iron_ingot", "minecraft:iron_ingot", "minecraft:glass"],
    "desiccator": ["minecraft:glass", "minecraft:glass", "chemical:salt"],
    "pipette": ["minecraft:glass", "minecraft:paper"],
    "burette": ["minecraft:glass", "minecraft:glass", "minecraft:redstone"],
    "dropper": ["minecraft:glass", "minecraft:slime_ball"],
    "balance": ["minecraft:iron_ingot", "minecraft:gold_ingot", "minecraft:glass"],
    "condenser": ["minecraft:glass", "minecraft:glass", "minecraft:ice"],
    "fractionating_tube": ["minecraft:glass", "minecraft:glass", "minecraft:iron_ingot"],
    "drying_tube": ["minecraft:glass", "chemical:salt"],
    "y_tube": ["minecraft:glass", "minecraft:glass_pane"],
    "valve": ["minecraft:iron_ingot", "minecraft:glass"],
    "distilling_head": ["minecraft:glass", "minecraft:glass", "minecraft:glass_pane"],
    "connector": ["minecraft:glass_pane"],
    "fritted_filter_ball": ["minecraft:glass_pane", "minecraft:paper"],
    "separating_funnel": ["minecraft:glass", "minecraft:glass",
                          "minecraft:glass", "minecraft:glass_pane"],
    "stir_rod": ["minecraft:glass_pane", "minecraft:glass_pane"],
    "mortar": ["minecraft:stone", "minecraft:stone"],
    "compressor": ["minecraft:iron_ingot", "minecraft:iron_ingot", "minecraft:piston"],
    "electrolysis_cell": ["minecraft:copper_ingot", "minecraft:iron_ingot", "minecraft:glass"],
}

VARIANT_RECIPES: dict[str, str] = {
    # test_tube family
    "centrifuge_tube": "minecraft:iron_ingot",
    "colorimetric_tube": "minecraft:glass",
    # beaker family
    "tall_beaker": "minecraft:glass",
    # flask family
    "multi_neck_flask": "minecraft:glass_pane",
    "flat_flask": "minecraft:glass",
    "erlenmeyer": "minecraft:clay_ball",
    "iodine_flask": "minecraft:brown_dye",
    "kjeldahl_flask": "minecraft:iron_ingot",
    "pear_flask": "minecraft:quartz",
    "volumetric_flask": "minecraft:paper",
    "filter_flask": "minecraft:sand",
    "suction_flask": "minecraft:copper_ingot",
    # dish family
    "petri_dish": "minecraft:glass_pane",
    "watch_glass": "minecraft:glass",
    "crystallizing_dish": "chemical:salt",
    # cylinder family
    "measuring_cup": "minecraft:paper",
    # bottle family
    "fine_mouth_bottle": "minecraft:glass",
    "wide_mouth_bottle": "minecraft:glass_pane",
    "bottom_drain_bottle": "minecraft:iron_ingot",
    "drop_bottle": "minecraft:slime_ball",
    "wash_bottle": "minecraft:string",
    "weighing_bottle": "minecraft:paper",
    # gas_bottle family
    "gas_wash_bottle": "minecraft:glass",
    "gas_drying_bottle": "chemical:salt",
    "dewar_flask": "minecraft:ice",
    # gas_generator family
    "kipp_generator": "minecraft:iron_ingot",
    # desiccator family
    "vacuum_desiccator": "minecraft:iron_ingot",
    # pipette family
    "graduated_pipette": "minecraft:paper",
    "one_mark_pipette": "minecraft:quartz",
    # burette family
    "acid_burette": "minecraft:glass",
    "alkali_burette": "minecraft:slime_ball",
    "micro_burette": "minecraft:paper",
    "semimicro_burette": "minecraft:quartz",
    # gauge family
    "hydrometer": "minecraft:iron_ingot",
    "saccharimeter": "minecraft:gold_ingot",
    # indicator family
    "phenolphthalein": "minecraft:pink_dye",
    "methyl_orange": "minecraft:orange_dye",
    # condenser family
    "liebig_condenser": "minecraft:glass",
    "allihn_condenser": "minecraft:glass_pane",
    "coil_condenser": "minecraft:copper_ingot",
    "air_condenser": "minecraft:iron_ingot",
    # fractionating_column family
    "fractionating_column": "minecraft:glass",
    "rectifying_column": "minecraft:iron_ingot",
    # drying_tube family
    "drying_tower": "chemical:salt",
    # connecting_tube family
    "siphon": "minecraft:glass",
    # branch_tube family
    "t_tube": "minecraft:glass_pane",
    # distilling_head family
    "fractionating_head": "minecraft:glass",
    "thermometer_adapter": "minecraft:redstone",
    "receiver_adapter": "minecraft:iron_ingot",
    # funnel family
    "glass_funnel": "minecraft:glass",
    "fritted_funnel": "minecraft:paper",
    "buchner_funnel": "minecraft:iron_ingot",
    # filter family
    "fritted_filter": "minecraft:paper",
    # separating_funnel family
    "globe_sep_funnel": "minecraft:glass",
    "pear_sep_funnel": "minecraft:glass_pane",
    "cylindrical_sep_funnel": "minecraft:clay_ball",
    "drop_funnel": "minecraft:iron_ingot",
    "pressure_equalizing_funnel": "minecraft:redstone",
}


def load_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def result_span(text: str) -> tuple[int, int] | None:
    """Character span of the top-level ``result`` object, or None."""
    m = re.search(r'"result"\s*:\s*\{', text)
    if not m:
        return None
    i = m.end() - 1
    depth = 0
    in_string = False
    escaped = False
    while i < len(text):
        ch = text[i]
        if in_string:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_string = False
        else:
            if ch == '"':
                in_string = True
            elif ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    return m.start(), i + 1
        i += 1
    return None


def variant_of_nbt(nbt) -> str:
    """``apparatus_variant`` value inside the result NBT string, or ""."""
    if not isinstance(nbt, str):
        return ""
    m = re.search(r'apparatus_variant\s*:\s*\\?"([^"\\]+)', nbt)
    return m.group(1) if m else ""


def plan_recipe(path: Path, aliases: dict) -> dict | None:
    """Describe the migration of one recipe file, or None when it needs no work."""
    try:
        doc = load_json(path)
    except json.JSONDecodeError as e:
        raise SystemExit(f"invalid JSON: {path.relative_to(ROOT)}: {e}")
    result = doc.get("result")
    if not isinstance(result, dict):
        return None
    item = result.get("item", "")
    if not item.startswith("chemical:"):
        return None
    legacy = item.split(":", 1)[1]
    alias = aliases.get(legacy)
    if alias is None:
        return None  # already a family id (or not an apparatus item)
    family = alias["family"]
    variant = alias["variant"]
    if family == legacy:
        # The legacy id *is* the family id; the result already carries the
        # family item and the family attributes are copied from this variant.
        return None
    nbt = result.get("nbt")
    has_variant = variant_of_nbt(nbt) != ""
    return {
        "path": path,
        "relative": path.relative_to(ROOT).as_posix(),
        "legacy": legacy,
        "family": family,
        "variant": variant,
        "nbt": nbt if isinstance(nbt, str) else None,
        "has_variant": has_variant,
    }


def apply_plan(text: str, plan: dict) -> str:
    span = result_span(text)
    if span is None:
        raise SystemExit(f"{plan['relative']}: no result object found")
    start, end = span
    block = text[start:end]

    item_re = r'("item"\s*:\s*"chemical:)' + re.escape(plan["legacy"]) + '"'
    block, n = re.subn(item_re, lambda m: m.group(1) + plan["family"] + '"', block, count=1)
    if n != 1:
        raise SystemExit(f"{plan['relative']}: result item not found in the result block")

    if not plan["has_variant"]:
        quoted_variant = '\\"' + plan["variant"] + '\\"'
        if plan["nbt"] is None:
            # Append a fresh nbt field after the count, keeping the file style
            # (the recipe tree mixes LF and CRLF files, so mirror this file).
            newline = "\r\n" if "\r\n" in text else "\n"
            indent_match = re.search(r'\n(\s+)"item"', block)
            indent = indent_match.group(1) if indent_match else "    "
            added = f',{newline}{indent}"nbt": "{{apparatus_variant:{quoted_variant}}}"'
            block, n = re.subn(r'("count"\s*:\s*\d+)',
                               lambda m: m.group(1) + added, block, count=1)
            if n != 1:
                raise SystemExit(f"{plan['relative']}: no count field to attach nbt to")
        else:
            # Prepend the variant tag inside the existing compound.
            def prepend(m):
                return m.group(1) + "{apparatus_variant:" + quoted_variant + ","

            block, n = re.subn(r'("nbt"\s*:\s*")\{', prepend, block, count=1)
            if n != 1:
                raise SystemExit(f"{plan['relative']}: could not prepend to the nbt compound")

    new_text = text[:start] + block + text[end:]
    try:
        doc = json.loads(new_text)
    except json.JSONDecodeError as e:
        raise SystemExit(f"{plan['relative']}: migration produced invalid JSON: {e}")
    result = doc.get("result", {})
    if result.get("item") != "chemical:" + plan["family"]:
        raise SystemExit(f"{plan['relative']}: post-check item mismatch: {result.get('item')}")
    if not plan["has_variant"] and 'apparatus_variant:"' + plan["variant"] + '"' not in result.get("nbt", ""):
        raise SystemExit(f"{plan['relative']}: post-check missing apparatus_variant")
    return new_text


# --------------------------------------------------------------------------- #
# Part 2: variant recipe completion
# --------------------------------------------------------------------------- #

def ingredient_signature(doc: dict) -> tuple[str, ...]:
    """Multiset of item ids a recipe consumes, for ambiguity checks."""
    items: list[str] = []
    if doc.get("type") == "minecraft:crafting_shaped":
        for row in doc.get("pattern", []):
            for ch in row:
                if ch != " ":
                    key = doc.get("key", {}).get(ch, {})
                    if isinstance(key, dict) and isinstance(key.get("item"), str):
                        items.append(key["item"])
    else:
        for ing in doc.get("ingredients", []):
            if isinstance(ing, dict) and isinstance(ing.get("item"), str):
                items.append(ing["item"])
    return tuple(sorted(items))


# Registered plain (non-apparatus) chemical items the generated recipes use.
PLAIN_ITEMS = {"salt"}


def registered_ingredient(ingredient: str, aliases: dict, family_ids: set) -> None:
    """Cheap sanity check for the ids this tool emits itself."""
    if ingredient.startswith("minecraft:"):
        return
    if ingredient.startswith("chemical:"):
        short = ingredient.split(":", 1)[1]
        if short in aliases or short in family_ids or short in PLAIN_ITEMS:
            return
        raise SystemExit(f"generated recipe uses unknown chemical item: {ingredient}")
    raise SystemExit(f"generated recipe uses unsupported item namespace: {ingredient}")


def recipe_text(ingredients: list[str], family: str, variant: str) -> str:
    """Shapeless recipe text in the style of the bundled recipe files."""
    lines = [
        "{",
        '  "type": "minecraft:crafting_shapeless",',
        '  "ingredients": [',
    ]
    for i, ingredient in enumerate(ingredients):
        comma = "," if i < len(ingredients) - 1 else ""
        lines.append(f'    {{"item": "{ingredient}"}}{comma}')
    lines += [
        "  ],",
        '  "result": {',
        f'    "item": "chemical:{family}",',
        '    "count": 1' + ("," if variant and variant != family else ""),
    ]
    if variant and variant != family:
        lines.append(f'    "nbt": "{{apparatus_variant:\\"{variant}\\"}}"')
    lines += ["  }", "}", ""]
    return "\n".join(lines)


def plan_generated_recipes(aliases: dict, families: list) -> list[dict]:
    """Base + variant recipes for every variant that has no recipe yet."""
    produced: set[str] = set()
    signatures: set[tuple[str, ...]] = set()
    for path in sorted(RECIPES_DIR.rglob("*.json")):
        doc = load_json(path)
        signatures.add(ingredient_signature(doc))
        result = doc.get("result")
        if not isinstance(result, dict):
            continue
        item = result.get("item", "")
        if not isinstance(item, str) or not item.startswith("chemical:"):
            continue
        produced.add(item.split(":", 1)[1])
        variant = variant_of_nbt(result.get("nbt"))
        if variant:
            produced.add(variant)

    family_ids = {f["id"] for f in families}
    plans: list[dict] = []
    for family in families:
        family_id = family["id"]
        variants = list(family.get("variants", []))
        if not variants:
            continue
        base = variants[0]
        base_covered = base in produced or (base == family_id and family_id in produced)
        if not base_covered:
            ingredients = BASE_RECIPES.get(base)
            if ingredients is None:
                raise SystemExit(f"no base recipe defined for family {family_id} ({base})")
            for ingredient in ingredients:
                registered_ingredient(ingredient, aliases, family_ids)
            signature = tuple(sorted(ingredients))
            if signature in signatures:
                raise SystemExit(
                    f"base recipe for {base} collides with an existing recipe: {signature}")
            signatures.add(signature)
            plans.append({
                "path": RECIPES_DIR / f"{base}.json",
                "family": family_id,
                "variant": base,
                "ingredients": ingredients,
                "kind": "base",
            })

        modifiers: dict[str, str] = {}
        for variant in variants[1:]:
            if variant in produced:
                continue
            modifier = VARIANT_RECIPES.get(variant)
            if modifier is None:
                raise SystemExit(f"no variant recipe defined for {variant} ({family_id})")
            registered_ingredient(modifier, aliases, family_ids)
            if variant in modifiers:
                raise SystemExit(f"duplicate modifier for {variant}")
            if modifiers.get(modifier):
                raise SystemExit(f"{family_id}: modifier {modifier} already used by "
                                 f"{modifiers[modifier]}")
            modifiers[modifier] = variant
            plans.append({
                "path": RECIPES_DIR / f"variant_{variant}.json",
                "family": family_id,
                "variant": variant,
                "ingredients": [f"chemical:{family_id}", modifier],
                "kind": "variant",
            })
    return plans


# --------------------------------------------------------------------------- #
# Part 3: normalise legacy apparatus ingredients inside variant recipes
# --------------------------------------------------------------------------- #

def plan_ingredient_normalisation(aliases: dict) -> list[dict]:
    plans: list[dict] = []
    for path in sorted(RECIPES_DIR.glob("variant_*.json")):
        doc = load_json(path)
        result = doc.get("result")
        if not isinstance(result, dict) or not variant_of_nbt(result.get("nbt")):
            continue
        rewrites: dict[str, str] = {}
        for ing in doc.get("ingredients", []):
            if isinstance(ing, dict) and isinstance(ing.get("item"), str):
                item = ing["item"]
                if item.startswith("chemical:"):
                    short = item.split(":", 1)[1]
                    alias = aliases.get(short)
                    if alias and alias["family"] != short:
                        rewrites[short] = alias["family"]
        if rewrites:
            plans.append({"path": path, "rewrites": rewrites})
    return plans


def apply_ingredient_normalisation(plan: dict) -> str:
    path: Path = plan["path"]
    text = path.read_bytes().decode("utf-8")
    for legacy, family in plan["rewrites"].items():
        pattern = r'("item"\s*:\s*"chemical:)' + re.escape(legacy) + '"'
        text, n = re.subn(pattern, lambda m: m.group(1) + family + '"', text)
        if n == 0:
            raise SystemExit(f"{path.relative_to(ROOT)}: ingredient chemical:{legacy} not found")
    doc = json.loads(text)
    for ing in doc.get("ingredients", []):
        if isinstance(ing, dict) and isinstance(ing.get("item"), str):
            short = ing["item"].split(":", 1)[1] if ing["item"].startswith("chemical:") else ""
            if short and short in plan["rewrites"]:
                raise SystemExit(f"{path.relative_to(ROOT)}: ingredient chemical:{short} not rewritten")
    return text


# --------------------------------------------------------------------------- #

def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--check", action="store_true", help="report pending migrations; exit 1 if any")
    mode.add_argument("--write", action="store_true", help="apply the migrations")
    args = parser.parse_args()

    aliases = load_json(APPARATUS_DIR / "aliases.json")["aliases"]
    families = load_json(APPARATUS_DIR / "families.json")["families"]
    known = {f["id"] for f in families}
    for legacy, alias in aliases.items():
        if alias["family"] not in known:
            raise SystemExit(f"aliases.json: {legacy} maps to unknown family {alias['family']}")

    plans: list[dict] = []
    for path in sorted(RECIPES_DIR.rglob("*.json")):
        plan = plan_recipe(path, aliases)
        if plan is not None:
            plans.append(plan)
    generated = plan_generated_recipes(aliases, families)
    normalised = plan_ingredient_normalisation(aliases)

    for plan in plans:
        detail = "nbt already has variant" if plan["has_variant"] else "prepend apparatus_variant"
        print(f"{plan['relative']}: chemical:{plan['legacy']} -> chemical:{plan['family']} ({detail})")
    for plan in generated:
        print(f"{plan['path'].relative_to(ROOT).as_posix()}: generate {plan['kind']} recipe for "
              f"chemical:{plan['family']} variant {plan['variant']} "
              f"({', '.join(plan['ingredients'])})")
    for plan in normalised:
        detail = ", ".join(f"{legacy}->{family}" for legacy, family in plan["rewrites"].items())
        print(f"{plan['path'].relative_to(ROOT).as_posix()}: normalise ingredients ({detail})")
    print(f"{len(plans)} result(s) to migrate, {len(generated)} recipe(s) to generate, "
          f"{len(normalised)} ingredient fix(es)")

    if not plans and not generated and not normalised:
        return 0
    if args.check:
        return 1
    for plan in plans:
        path: Path = plan["path"]
        # bytes round-trip: read_text/write_text would translate the file's
        # line endings on Windows and turn a one-line change into a whole-file
        # diff.
        text = path.read_bytes().decode("utf-8")
        path.write_bytes(apply_plan(text, plan).encode("utf-8"))
    for plan in generated:
        path: Path = plan["path"]
        if path.exists():
            raise SystemExit(f"{path.relative_to(ROOT)}: refusing to overwrite an existing recipe")
        path.write_bytes(recipe_text(plan["ingredients"], plan["family"],
                                     plan["variant"]).encode("utf-8"))
    for plan in normalised:
        path = plan["path"]
        path.write_bytes(apply_ingredient_normalisation(plan).encode("utf-8"))
    print(f"migrated {len(plans)} result(s), generated {len(generated)} recipe(s), "
          f"normalised {len(normalised)} ingredient file(s)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
