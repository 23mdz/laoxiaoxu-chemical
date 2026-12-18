#!/usr/bin/env python3
"""Product-use audit for the Chemical mod (P5.5 gate prototype).

The design plan (``design-docs/design-fun-roadmap.md`` Q3) requires every
*product* to have **at least two consumers in recipes or one world effect**.
This script reads the shipped content statically (no game and no Gradle) and
reports the products that violate that rule.

What is scanned
---------------
* registered item ids: ``ITEMS.register("...")`` in the Java sources, the
  ``PolymerProducts`` table, the apparatus JSON (built-in + family ids) and the
  item model files;
* block items: ``BLOCKS.register("...")`` plus the blockstate files;
* recipes: ``data/chemical/recipes/*.json`` (crafting ingredients, shaped
  recipe keys, smelting-style ``ingredient`` fields, list results);
* item tags under ``data/<namespace>/tags/items/`` so a recipe that consumes a
  tag (for example ``#chemical:biomass_raw``) counts as a consumer of every
  member item.  Tags that are not shipped by this mod are ignored.

Whitelists
----------
* ``tool``: apparatus items (glassware / machines), ``config_wand``,
  ``lab_manual`` and ``incident_report`` -- a tool's use is itself.
* ``block``: anything with a blockstate or a ``BLOCKS.register`` call -- a
  building block is placed in the world, which is its use.
* ``world effect``: the small table below documents products whose use is a
  right-click / tick effect rather than a crafting recipe (fertilizer,
  dynamite, furnace fuel).  Adding a product with a new effect must add it
  here, which is deliberate: the audit cannot guess arbitrary Java behaviour.

Exit code
---------
0 when the candidate list is empty, 1 otherwise (the plan's hard-gate shape).
The report is printed first either way; ``--json PATH`` also writes it.

Usage
-----
    python tools/audit_product_uses.py [--json report.json]
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "src" / "main" / "java"
RESOURCES = ROOT / "src" / "main" / "resources"
DATA = RESOURCES / "data"
CHEMICAL_ASSETS = RESOURCES / "assets" / "chemical"

#: Minimum number of distinct consumer recipes a product needs.
MIN_CONSUMERS = 2

#: Tools are their own use; these are not apparatus but are still tools.
EXTRA_TOOLS = {"config_wand", "lab_manual", "incident_report"}

#: Product -> the world effect that exempts it from the two-consumer rule.
#: Keep this table short and explicit; it is the auditable part of "world
#: effect" and the only place that knows Java behaviour.
WORLD_EFFECTS = {
    "ammonium_nitrate_fertilizer": "right-click crop/soil: bone-meal growth over a 3x3 area (P5.1)",
    "dynamite": "right-click: 40-tick fuse -> ExplosionSafety blast, radius 4 requested (P5.2)",
    "medication": "right-click: ingest one 0.2 g caffeine tablet (DrugState dose, V1.3a)",
    "plastic_fuel": "furnace fuel: 1600 burn ticks (P3.7)",
}

_TAG_REF = re.compile(r"^#([a-z0-9_.-]+):([a-z0-9_./-]+)$")
_MOD_ITEM = re.compile(r"^chemical:([a-z0-9_./-]+)$")


def _read_json(path: Path):
    """Read one UTF-8 JSON file; raise a readable error on failure."""
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise SystemExit(f"audit: cannot read {path}: {exc}") from exc


# ------------------------------------------------------------------ registry ----


def _apparatus_entries() -> list[dict]:
    """All apparatus definitions from ``assets/chemical/apparatus/*.json``."""
    entries: list[dict] = []
    base = CHEMICAL_ASSETS / "apparatus"
    if not base.is_dir():
        return entries
    for path in sorted(base.glob("*.json")):
        doc = _read_json(path)
        if isinstance(doc, dict):
            for key in ("apparatus", "families", "values", "entries"):
                value = doc.get(key)
                if isinstance(value, list):
                    doc = value
                    break
        if isinstance(doc, list):
            entries.extend(entry for entry in doc if isinstance(entry, dict))
    return entries


def load_item_ids() -> set[str]:
    """Every item id the mod registers (static sources, best effort)."""
    ids: set[str] = set()
    for path in JAVA.rglob("*.java"):
        text = path.read_text(encoding="utf-8")
        ids.update(re.findall(r'ITEMS\.register\(\s*"([a-z0-9_./-]+)"', text))
    products = JAVA / "com" / "chemical" / "item" / "PolymerProducts.java"
    if products.is_file():
        ids.update(re.findall(r'new Product\(\s*"([a-z0-9_./-]+)"',
                             products.read_text(encoding="utf-8")))
    model_dir = CHEMICAL_ASSETS / "models" / "item"
    if model_dir.is_dir():
        ids.update(path.stem for path in model_dir.glob("*.json"))
    for entry in _apparatus_entries():
        apparatus_id = entry.get("id")
        if isinstance(apparatus_id, str):
            ids.add(apparatus_id)
    return ids


def load_tool_ids() -> set[str]:
    """Apparatus ids plus the plain tool items: a tool is its own use."""
    tools = set(EXTRA_TOOLS)
    for entry in _apparatus_entries():
        apparatus_id = entry.get("id")
        if isinstance(apparatus_id, str):
            tools.add(apparatus_id)
    return tools


def load_block_ids() -> set[str]:
    """Block items: blockstate files plus ``BLOCKS.register`` source ids."""
    ids: set[str] = set()
    blockstate_dir = CHEMICAL_ASSETS / "blockstates"
    if blockstate_dir.is_dir():
        ids.update(path.stem for path in blockstate_dir.glob("*.json"))
    for path in JAVA.rglob("*.java"):
        text = path.read_text(encoding="utf-8")
        ids.update(re.findall(r'BLOCKS\.register\(\s*"([a-z0-9_./-]+)"', text))
    return ids


# ------------------------------------------------------------------- recipes ----


def load_recipes() -> dict[str, dict]:
    recipes: dict[str, dict] = {}
    recipe_dir = DATA / "chemical" / "recipes"
    if not recipe_dir.is_dir():
        raise SystemExit(f"audit: no recipe directory at {recipe_dir}")
    for path in sorted(recipe_dir.glob("*.json")):
        recipes[path.stem] = _read_json(path)
    return recipes


def load_item_tags() -> dict[str, dict]:
    """``namespace:path`` -> tag document for every shipped item tag."""
    tags: dict[str, dict] = {}
    if not DATA.is_dir():
        return tags
    for path in DATA.glob("*/tags/items/**/*.json"):
        parts = path.relative_to(DATA).parts
        namespace = parts[0]
        name = "/".join(parts[3:])[: -len(".json")]
        tags[f"{namespace}:{name}"] = _read_json(path)
    return tags


def _tag_members(tag_id: str, tags: dict[str, dict], seen: set[str] | None = None) -> set[str]:
    """Resolve one item tag to chemical item ids (recursive, cycle-safe)."""
    if seen is None:
        seen = set()
    if tag_id in seen or tag_id not in tags:
        return set()
    seen = seen | {tag_id}
    members: set[str] = set()
    values = tags[tag_id].get("values", [])
    if not isinstance(values, list):
        return members
    for value in values:
        if isinstance(value, dict):
            value = value.get("id", "")
        if not isinstance(value, str):
            continue
        match = _TAG_REF.match(value)
        if match:
            members |= _tag_members(value[1:], tags, seen)
            continue
        match = _MOD_ITEM.match(value)
        if match:
            members.add(match.group(1))
    return members


def _ingredient_entries(recipe: dict):
    """Every ingredient object in a recipe (shaped, shapeless, list, smelting)."""
    for group in recipe.get("ingredients", []) or []:
        if isinstance(group, list):
            for entry in group:
                if isinstance(entry, dict):
                    yield entry
        elif isinstance(group, dict):
            yield group
    key_map = recipe.get("key")
    if isinstance(key_map, dict):
        for value in key_map.values():
            for entry in value if isinstance(value, list) else [value]:
                if isinstance(entry, dict):
                    yield entry
    single = recipe.get("ingredient")
    if isinstance(single, dict):
        yield single


def _result_entries(recipe: dict):
    result = recipe.get("result")
    for entry in result if isinstance(result, list) else [result]:
        if isinstance(entry, dict):
            yield entry


def build_use_graph(recipes: dict[str, dict], tags: dict[str, dict]):
    """Return (producers, consumers) maps: item id -> recipe-name set."""
    producers: dict[str, set[str]] = defaultdict(set)
    consumers: dict[str, set[str]] = defaultdict(set)
    for name, recipe in recipes.items():
        for result in _result_entries(recipe):
            match = _MOD_ITEM.match(str(result.get("item", "")))
            if match:
                producers[match.group(1)].add(name)
        for ingredient in _ingredient_entries(recipe):
            item = ingredient.get("item")
            if item:
                match = _MOD_ITEM.match(str(item))
                if match:
                    consumers[match.group(1)].add(name)
                continue
            tag = ingredient.get("tag")
            if tag:
                for member in _tag_members(str(tag), tags):
                    consumers[member].add(name)
    return producers, consumers


# --------------------------------------------------------------------- report ----


def audit() -> dict:
    items = load_item_ids()
    tools = load_tool_ids()
    blocks = load_block_ids()
    recipes = load_recipes()
    tags = load_item_tags()
    producers, consumers = build_use_graph(recipes, tags)

    products = sorted(item for item in items
                      if item in producers and item not in tools and item not in blocks)
    candidates = []
    passing = []
    for product in products:
        consumers_for_product = sorted(consumers.get(product, set()))
        effect = WORLD_EFFECTS.get(product)
        record = {
            "item": product,
            "producers": sorted(producers[product]),
            "consumers": consumers_for_product,
            "consumer_count": len(consumers_for_product),
            "world_effect": effect,
        }
        if effect is None and len(consumers_for_product) < MIN_CONSUMERS:
            candidates.append(record)
        else:
            passing.append(record)

    resources = sorted(item for item in items
                       if item not in producers and item not in tools and item not in blocks)
    return {
        "rule": f"every product needs >= {MIN_CONSUMERS} consumer recipes or >= 1 world effect",
        "counts": {
            "items": len(items),
            "tools": len(tools),
            "block_items": len(blocks),
            "recipes": len(recipes),
            "products": len(products),
        },
        "products": passing,
        "candidates": candidates,
        "world_sourced": resources,
        "ok": not candidates,
    }


def print_report(report: dict) -> None:
    counts = report["counts"]
    print("Product-use audit (P5.5 gate)")
    print(f"  rule: {report['rule']}")
    print(f"  registered={counts['items']} tools={counts['tools']} "
          f"block_items={counts['block_items']} recipes={counts['recipes']} "
          f"products={counts['products']}")
    print()

    print("WORLD EFFECTS (satisfy the rule on their own)")
    for record in report["products"]:
        if record["world_effect"]:
            print(f"  {record['item']}: {record['world_effect']}")
    print()

    print("PRODUCTS WITH >= 2 CONSUMERS")
    for record in report["products"]:
        if record["world_effect"]:
            continue
        print(f"  {record['item']}: {record['consumer_count']} consumers "
              f"({', '.join(record['consumers'])})")
    print()

    print("SINGLE-USE CANDIDATES")
    if not report["candidates"]:
        print("  (none)")
    for record in report["candidates"]:
        print(f"  {record['item']}: {record['consumer_count']} consumer(s) "
              f"({', '.join(record['consumers']) or 'none'}) -- producers: "
              f"{', '.join(record['producers'])}")
    print()

    if report["world_sourced"]:
        print("WORLD-SOURCED (no recipe producer, not audited as products)")
        print("  " + ", ".join(report["world_sourced"]))
        print()

    if report["ok"]:
        print("RESULT: OK -- 0 single-use candidates, exit 0")
    else:
        print(f"RESULT: FAIL -- {len(report['candidates'])} single-use candidate(s), exit 1")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--json", metavar="PATH",
                        help="write the same report as JSON to PATH")
    args = parser.parse_args(argv)

    report = audit()
    print_report(report)
    if args.json:
        try:
            Path(args.json).write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        except OSError as exc:
            print(f"audit: cannot write {args.json}: {exc}", file=sys.stderr)
            return 1
    return 0 if report["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
