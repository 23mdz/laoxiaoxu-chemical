#!/usr/bin/env python3
"""P1.6: migrate apparatus recipe results from legacy ids to family ids.

Every crafting result that produces an apparatus item still names the legacy
variant id (e.g. ``chemical:reagent_bottle``).  The family layer wants the
result to be the family item - ``chemical:bottle`` - with the legacy id kept as
``apparatus_variant`` NBT, so the exact shape / flags / behaviours still apply
while the item id converges on the 36-family baseline.  Existing container NBT
(the filled bottle results) is preserved; only the variant tag is prepended.

Ingredients and recipe keys stay on the legacy ids for the transition period:
players still hold legacy stacks, and the P1.6 acceptance only rewrites results.

Deferred legacy ids
-------------------
``thermometer`` (family ``gauge``) and ``litmus_paper`` (family ``indicator``)
are *not* rewritten yet.  Their gameplay hooks resolve the exact legacy id:
``VesselInteractions`` adds attachments with the item's built-in apparatus id
(the redstone thermometer checks ``attachments.contains("thermometer")``) and
the pH branch matches ``litmus_paper`` by id.  Rewriting those craft results to
``chemical:gauge`` / ``chemical:indicator`` without making those lookups
variant-aware would silently break a freshly crafted thermometer / litmus
paper.  Everything else (bottle, flask, stopper) is behaviour-equivalent
through the family item, so it is safe to migrate now.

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

# See the module docstring; keep this in sync when the lookups become aware of
# the apparatus_variant tag (P1.6 follow-up).
DEFERRED = {
    "thermometer": "gauge family; the attachment/redstone path matches the exact legacy id",
    "litmus_paper": "indicator family; the pH branch matches the exact legacy id",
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
    has_variant = isinstance(nbt, str) and "apparatus_variant" in nbt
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

    plans = []
    deferred = []
    for path in sorted(RECIPES_DIR.rglob("*.json")):
        plan = plan_recipe(path, aliases)
        if plan is None:
            continue
        if plan["legacy"] in DEFERRED:
            deferred.append(plan)
            continue
        plans.append(plan)

    for plan in plans:
        detail = "nbt already has variant" if plan["has_variant"] else "prepend apparatus_variant"
        print(f"{plan['relative']}: chemical:{plan['legacy']} -> chemical:{plan['family']} ({detail})")
    for plan in deferred:
        print(f"{plan['relative']}: deferred chemical:{plan['legacy']} "
              f"({DEFERRED[plan['legacy']]})")
    print(f"{len(plans)} result(s) to migrate, {len(deferred)} deferred")

    if not plans:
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
    print(f"migrated {len(plans)} recipe result(s)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
