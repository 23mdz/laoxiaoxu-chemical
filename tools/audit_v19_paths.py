#!/usr/bin/env python3
"""V19-02 acquisition-path audit for the Chemical mod.

The release gate in ``design-docs/总计划.md`` section 4 asks for 40 real
``chemical:*`` acquisition paths, each satisfying six standards, covering at
least six production-chain directions:

1. raw source is explicit (world generation, drop, trade or a concrete recipe);
2. prerequisites are satisfiable (no unlock that needs a not-yet-unlocked
   device);
3. the device/process exists and is craftable;
4. the product is actually obtainable;
5. key unlocks have no deadlock -- resource/recycle/process cycles are allowed
   when they have an entry and an exit;
6. the player can understand the next step from in-game information
   (advancements, the lab manual pages, Ponder chapters or a shipped lang key).

What is checked
---------------
* the item universe is derived from the same static sources as
  :mod:`audit_product_uses` (Java registrations, PolymerProducts, apparatus
  JSON, item models), so the two gates cannot drift apart silently;
* recipe results, recipe ingredients, tags, substance ingredients and entity
  NBT results come from ``src/main/resources/data/chemical``;
* reactions come from ``react_ions/*.json`` and their required equipment is
  derived with the same flag table as ``RouteEquipment`` in Java, so a reaction
  counts as runnable only when its vessel, mantle, stirrer, electrolyser and
  other devices are themselves obtainable;
* a fixed-point reachability pass starts from the survival roots
  (rock salt, sulfur, limestone, peat, straw and water) and vanilla items.
  Cycles are fine: an item is reachable when *some* derivation starts at a
  root (the solvent/recycle/heat-recovery loops all have an independent entry).
  A legacy apparatus variant item with no recipe result is *not* reachable.

The audit validates the 40 declared paths in
``data/chemical/acceptance/v19_paths.json`` and, separately, classifies the
whole item universe. The path gate and the full-item gate are reported
independently:

* ``--strict-gaps`` makes open survival gaps a failure (for a future release
  gate when the gaps are closed);
* the default mode fails only on invalid path data, while still printing the
  gap summary and recording it as an open release item.

Exit codes
----------
0: the 40 paths pass (and gaps are empty with ``--strict-gaps``);
1: invalid data or a failing path; 1 for any open gap with ``--strict-gaps``.

Usage
-----
    python tools/audit_v19_paths.py [--strict-gaps] [--json report.json]
    python tools/test_audit_v19_paths.py
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from collections import defaultdict
from pathlib import Path

import audit_product_uses as product_uses

ROOT = Path(__file__).resolve().parents[1]
RESOURCES = ROOT / "src" / "main" / "resources"
DATA = RESOURCES / "data" / "chemical"
ASSETS = RESOURCES / "assets" / "chemical"
PATHS = DATA / "acceptance" / "v19_paths.json"
REACTIONS = DATA / "reactions"
LOOT_TABLES = DATA / "loot_tables" / "blocks"
PLACED_FEATURES = DATA / "worldgen" / "placed_feature"
ADVANCEMENTS = DATA / "advancements"
LANG_EN = ASSETS / "lang" / "en_us.json"
PONDER_SCRIPT = ROOT / "src" / "main" / "java" / "com" / "chemical" / "client" / "PonderScript.java"

EXPECTED_PATHS = 40
MIN_DIRECTIONS = 6

#: Survival roots for item reachability. Every other chemical item must be
#: derivable from these plus vanilla items.
WORLD_ITEMS = {
    "chemical:rock_salt",
    "chemical:sulfur",
    "chemical:limestone",
    "chemical:peat",
    "chemical:straw",
}

#: Substances that exist in a fresh survival world without a chemical recipe.
BASE_SUBSTANCES = {"water"}

#: Item classes that are not production paths in the "40 paths" sense. They
#: are still listed so the whole universe is accounted for honestly.
WORLD_BLOCKS = {"chemical:salt_ore", "chemical:sulfur_ore", "chemical:peat_block"}
EFFECT_OUTPUTS = {"chemical:incident_report", "chemical:scorched_stone", "chemical:puddle"}
CREATIVE_ONLY = {"chemical:config_wand"}
DEV_ONLY = {"chemical:apparatus"}
#: Item -> the item a player must hold to produce it outside a crafting recipe.
MACHINE_OUTPUTS = {"chemical:compressed_block": "chemical:compactor"}

_SUBSTANCE_IN_NBT = re.compile(r'id:\s*"([a-z0-9_]+)"')

#: Mirrors RouteEquipment.equipmentForFlag plus the duty rules of forStep().
FLAG_EQUIPMENT = {
    "REACTOR": ("flask",),
    "MIXES": ("magnetic_stirrer",),
    "DISTILLS": ("distilling_head", "fractionating_column", "condenser"),
    "CONDENSES": ("condenser",),
    "DRIES": ("drying_tube",),
    "EVAPORATES": ("dish",),
    "FILTERS": ("filter", "funnel"),
    "SEPARATES": ("separating_funnel",),
    "ELECTROLYSES": ("electrolysis_cell",),
}


class AuditError(Exception):
    """Unreadable or malformed input data."""


def _read_json(path: Path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        raise AuditError(f"cannot read {path}: {exc}") from exc


def _ids(items):
    return {item if item.startswith("chemical:") else f"chemical:{item}" for item in items}


def _load_tags() -> dict[str, dict]:
    tags: dict[str, dict] = {}
    for path in DATA.glob("tags/items/**/*.json"):
        name = "/".join(path.relative_to(DATA / "tags" / "items").parts)[: -len(".json")]
        tags[f"chemical:{name}"] = _read_json(path)
    return tags


def _tag_members(tag_id: str, tags: dict[str, dict], seen: set[str] | None = None) -> set[str]:
    """Resolve an item tag to full item ids (recursive, cycle-safe)."""
    if seen is None:
        seen = set()
    if tag_id in seen or tag_id not in tags:
        return set()
    seen.add(tag_id)
    members: set[str] = set()
    values = tags[tag_id].get("values", [])
    if not isinstance(values, list):
        return members
    for value in values:
        if isinstance(value, dict):
            value = value.get("id", "")
        if not isinstance(value, str):
            continue
        if value.startswith("#"):
            members |= _tag_members(value[1:], tags, seen)
        else:
            members.add(value if ":" in value else f"chemical:{value}")
    return members


def _recipe_parts(recipe: dict, tags: dict[str, dict]) -> tuple[set[str], set[str], set[str]]:
    """Return (item ingredients, substance ingredients, untagged chemical tags)."""
    items: set[str] = set()
    substances: set[str] = set()
    unknown_tags: set[str] = set()
    for entry in product_uses._ingredient_entries(recipe):
        if entry.get("type") == "chemical:substance":
            substance = entry.get("substance")
            if isinstance(substance, str):
                substances.add(substance)
            continue
        tag = entry.get("tag")
        if isinstance(tag, str):
            resolved = _tag_members(tag, tags)
            if not resolved and tag not in tags and tag.startswith("chemical:"):
                unknown_tags.add(tag)
            items |= resolved
            continue
        item = entry.get("item")
        if not isinstance(item, str):
            continue
        if item.startswith("#"):
            resolved = _tag_members(item[1:], tags)
            if not resolved and item[1:] not in tags and item[1:].startswith("chemical:"):
                unknown_tags.add(item[1:])
            items |= resolved
        else:
            items.add(item)
    return items, substances, unknown_tags


def _recipe_results(recipe: dict) -> list[dict]:
    return [entry for entry in product_uses._result_entries(recipe) if entry.get("item")]


def _result_substances(recipe: dict) -> set[str]:
    found: set[str] = set()
    for entry in _recipe_results(recipe):
        nbt = entry.get("nbt")
        if isinstance(nbt, str):
            found.update(_SUBSTANCE_IN_NBT.findall(nbt))
    return found


def _load_reactions() -> dict[str, list[dict]]:
    reactions: dict[str, list[dict]] = defaultdict(list)
    for path in sorted(REACTIONS.glob("*.json")):
        document = _read_json(path)
        for reaction in document.get("reactions", []):
            identifier = reaction.get("id")
            if isinstance(identifier, str):
                reactions[identifier].append(reaction)
    return dict(reactions)


def _reaction_devices(reaction: dict) -> set[str]:
    """Same equipment rules as RouteEquipment.forStep(), without the GAS phase."""
    devices: set[str] = set()
    for flag in reaction.get("vessel_flags", []) or []:
        if not isinstance(flag, str):
            continue
        mapped = FLAG_EQUIPMENT.get(flag.upper())
        if mapped:
            devices.update(f"chemical:{name}" for name in mapped)
        else:
            devices.add(f"chemical:{flag.lower()}")
    if reaction.get("min_temperature", 0) > 20 or reaction.get("requires_heat"):
        devices.add("chemical:heating_mantle")
    max_temperature = reaction.get("max_temperature")
    if max_temperature is not None and max_temperature < 20:
        devices.add("chemical:cooling_jacket")
    if reaction.get("min_pressure", 0) > 101:
        devices.add("chemical:compressor")
    max_pressure = reaction.get("max_pressure")
    if max_pressure is not None and max_pressure < 101:
        devices.add("chemical:pump")
    if reaction.get("requires_stir"):
        devices.add("chemical:magnetic_stirrer")
    return devices


def _apparatus_data() -> tuple[dict[str, set[str]], set[str]]:
    """Return (id -> flags, legacy variant ids)."""
    flags: dict[str, set[str]] = {}
    builtin = _read_json(ASSETS / "apparatus" / "builtin.json")
    for entry in builtin:
        if isinstance(entry, dict) and isinstance(entry.get("id"), str):
            flags[entry["id"]] = {str(flag) for flag in entry.get("flags", [])}
    families = _read_json(ASSETS / "apparatus" / "families.json").get("families", [])
    family_ids: set[str] = set()
    variant_ids: set[str] = set()
    for family in families:
        if not isinstance(family, dict) or not isinstance(family.get("id"), str):
            continue
        family_ids.add(family["id"])
        for variant in family.get("variants", []):
            if isinstance(variant, str):
                variant_ids.add(variant)
    return flags, variant_ids - family_ids


def _apparatus_item(identifier: str) -> str:
    return identifier if identifier.startswith("chemical:") else f"chemical:{identifier}"


def build_state() -> dict:
    """Load the shipped data and compute the survival reachability closure."""
    recipes = product_uses.load_recipes()
    tags = _load_tags()
    reactions = _load_reactions()
    universe = _ids(product_uses.load_item_ids())
    apparatus_flags, legacy_variants = _apparatus_data()
    recipe_results: set[str] = set()
    recipe_blocked: dict[str, list[str]] = {}

    reachable_items = set(WORLD_ITEMS)
    reachable_substances = set(BASE_SUBSTANCES)
    item_why: dict[str, str] = {item: "world" for item in WORLD_ITEMS}
    substance_why: dict[str, str] = {name: "world" for name in BASE_SUBSTANCES}

    def vanilla(item: str) -> bool:
        return not item.startswith("chemical:")

    changed = True
    while changed:
        changed = False
        for recipe_id, recipe in recipes.items():
            items, substances, unknown_tags = _recipe_parts(recipe, tags)
            for result in _recipe_results(recipe):
                recipe_results.add(result["item"])
            if unknown_tags:
                recipe_blocked[recipe_id] = [f"unknown tag {tag}" for tag in sorted(unknown_tags)]
                continue
            missing_items = sorted(item for item in items
                                   if item.startswith("chemical:") and item not in reachable_items)
            missing_substances = sorted(name for name in substances if name not in reachable_substances)
            if missing_items or missing_substances:
                recipe_blocked[recipe_id] = missing_items + missing_substances
                continue
            for result in _recipe_results(recipe):
                item = result["item"]
                if item.startswith("chemical:") and item not in reachable_items:
                    reachable_items.add(item)
                    item_why[item] = f"recipe:{recipe_id}"
                    changed = True
            for substance in _result_substances(recipe):
                if substance not in reachable_substances:
                    reachable_substances.add(substance)
                    substance_why[substance] = f"recipe:{recipe_id}"
                    changed = True

        for reaction_id, definitions in reactions.items():
            for reaction in definitions:
                inputs = {entry.get("id") for entry in reaction.get("inputs", []) or []
                          if isinstance(entry, dict) and entry.get("id")}
                catalysts = {entry.get("id") for entry in reaction.get("catalysts", []) or []
                             if isinstance(entry, dict) and entry.get("id")}
                devices = _reaction_devices(reaction)
                if not inputs <= reachable_substances:
                    continue
                if not catalysts <= reachable_substances:
                    continue
                if not devices <= reachable_items:
                    continue
                for output in reaction.get("outputs", []) or []:
                    substance = output.get("id") if isinstance(output, dict) else None
                    if isinstance(substance, str) and substance not in reachable_substances:
                        reachable_substances.add(substance)
                        substance_why[substance] = f"reaction:{reaction_id}"
                        changed = True

        for output, machine in MACHINE_OUTPUTS.items():
            if machine in reachable_items and output not in reachable_items:
                reachable_items.add(output)
                item_why[output] = f"machine:{machine}"
                changed = True

    return {
        "recipes": recipes,
        "tags": tags,
        "reactions": reactions,
        "universe": universe,
        "recipe_results": recipe_results,
        "reachable": reachable_items,
        "reachable_substances": reachable_substances,
        "item_why": item_why,
        "substance_why": substance_why,
        "recipe_blocked": recipe_blocked,
        "apparatus_flags": apparatus_flags,
        "legacy_variants": _ids(legacy_variants),
    }


def _substance_producers(state: dict, substance: str) -> tuple[list[str], list[str]]:
    """Recipe ids (NBT result) and reaction ids that can produce a substance."""
    recipes: list[str] = []
    for recipe_id, recipe in state["recipes"].items():
        if substance in _result_substances(recipe):
            recipes.append(recipe_id)
    reactions = [
        reaction_id for reaction_id, definitions in state["reactions"].items()
        if any(any(isinstance(output, dict) and output.get("id") == substance
                   for output in reaction.get("outputs", []) or [])
               for reaction in definitions)
    ]
    return recipes, reactions


def _collect_roots(state: dict, target: str) -> set[str]:
    """Roots (world items, water, vanilla ingredients) behind an item."""
    roots: set[str] = set()
    seen_items: set[str] = set()
    seen_substances: set[str] = set()

    def visit_item(item: str) -> None:
        if item in seen_items:
            return
        seen_items.add(item)
        if item in WORLD_ITEMS:
            roots.add(item)
            return
        if not item.startswith("chemical:"):
            roots.add(f"vanilla:{item}")
            return
        for recipe_id, recipe in state["recipes"].items():
            if not any(result["item"] == item for result in _recipe_results(recipe)):
                continue
            items, substances, _ = _recipe_parts(recipe, state["tags"])
            for ingredient in items:
                visit_item(ingredient)
            for substance in substances:
                visit_substance(substance)

    def visit_substance(substance: str) -> None:
        if substance in seen_substances:
            return
        seen_substances.add(substance)
        if substance in BASE_SUBSTANCES:
            roots.add(f"substance:{substance}")
            return
        recipe_ids, reaction_ids = _substance_producers(state, substance)
        for recipe_id in recipe_ids:
            items, substances, _ = _recipe_parts(state["recipes"][recipe_id], state["tags"])
            for ingredient in items:
                visit_item(ingredient)
            for ingredient in substances:
                visit_substance(ingredient)
        for reaction_id in reaction_ids:
            for reaction in state["reactions"][reaction_id]:
                for entry in reaction.get("inputs", []) or []:
                    if isinstance(entry, dict) and isinstance(entry.get("id"), str):
                        visit_substance(entry["id"])
                for entry in reaction.get("catalysts", []) or []:
                    if isinstance(entry, dict) and isinstance(entry.get("id"), str):
                        visit_substance(entry["id"])
                for device in _reaction_devices(reaction):
                    visit_item(device)

    visit_item(target)
    return roots


def _validate_guide(state: dict, refs) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    if not isinstance(refs, list) or not refs:
        return ["needs at least one in-game guidance reference"], []
    lang = _read_json(LANG_EN)
    resolved: list[str] = []
    for ref in refs:
        if not isinstance(ref, str) or ":" not in ref:
            errors.append(f"unknown guidance reference {ref!r}")
            continue
        kind, value = ref.split(":", 1)
        ok = False
        if kind == "advancement":
            ok = (ADVANCEMENTS / f"{value}.json").is_file()
        elif kind == "guide":
            ok = f"chemical.guide.page.{value}.title" in lang
        elif kind == "ponder":
            ok = f"chemical.guide.ponder.chapter.{value}" in lang
        elif kind == "lang":
            ok = value in lang
        elif kind == "chain":
            ok = (DATA / "route_chains" / "chains.json").is_file()
        if ok:
            resolved.append(ref)
        else:
            errors.append(f"guidance reference {ref!r} does not exist")
    return errors, resolved


def _validate_path(state: dict, path: dict, seen_ids: set[str], seen_items: set[str]) -> tuple[dict, list[str]]:
    errors: list[str] = []
    path_id = path.get("id", "<missing id>")
    item = path.get("item")
    direction = path.get("direction")
    if not isinstance(path_id, str) or not path_id:
        errors.append("path has no id")
    elif path_id in seen_ids:
        errors.append(f"duplicate path id {path_id!r}")
    else:
        seen_ids.add(path_id)
    if not isinstance(item, str) or item not in state["universe"]:
        errors.append(f"{path_id}: item {item!r} is not a registered chemical item")
        item = None
    elif item in seen_items:
        errors.append(f"{path_id}: item {item} is audited twice; paths must target distinct items")
    else:
        seen_items.add(item)
    if direction not in state["path_directions"]:
        errors.append(f"{path_id}: unknown direction {direction!r}")
    steps = path.get("steps")
    if not isinstance(steps, list) or not steps:
        errors.append(f"{path_id}: needs a non-empty steps list")
        steps = []

    final_yields_target = False
    step_ok = True
    for index, step in enumerate(steps):
        if not isinstance(step, dict):
            errors.append(f"{path_id}: steps[{index}] is not an object")
            step_ok = False
            continue
        kind = step.get("kind")
        if kind == "world":
            block = step.get("block")
            loot = LOOT_TABLES / f"{block}.json"
            feature = PLACED_FEATURES / f"{block}.json"
            if not isinstance(block, str) or not loot.is_file():
                errors.append(f"{path_id}: steps[{index}] world source {block!r} has no loot table")
                step_ok = False
                continue
            if not feature.is_file():
                errors.append(f"{path_id}: steps[{index}] world source {block!r} has no placed feature")
                step_ok = False
                continue
            document = _read_json(loot)
            drops = re.findall(r'"name"\s*:\s*"([^"]+)"', json.dumps(document))
            if item and item in drops:
                final_yields_target = True
            else:
                errors.append(f"{path_id}: steps[{index}] loot table {block!r} does not drop {item}")
                step_ok = False
        elif kind == "recipe":
            recipe_id = step.get("recipe")
            recipe = state["recipes"].get(recipe_id) if isinstance(recipe_id, str) else None
            if recipe is None:
                errors.append(f"{path_id}: steps[{index}] recipe {recipe_id!r} does not exist")
                step_ok = False
                continue
            results = [result["item"] for result in _recipe_results(recipe)]
            if not results:
                errors.append(f"{path_id}: steps[{index}] recipe {recipe_id!r} has no item result")
                step_ok = False
            if index == len(steps) - 1 and item in results:
                final_yields_target = True
            ingredients, substances, unknown_tags = _recipe_parts(recipe, state["tags"])
            for tag in sorted(unknown_tags):
                errors.append(f"{path_id}: steps[{index}] recipe {recipe_id!r} uses unknown tag {tag}")
                step_ok = False
            for ingredient in sorted(ingredients):
                if ingredient.startswith("chemical:") and ingredient not in state["reachable"]:
                    errors.append(
                        f"{path_id}: steps[{index}] recipe {recipe_id!r} needs unreachable item {ingredient}"
                    )
                    step_ok = False
            for substance in sorted(substances):
                if substance not in state["reachable_substances"]:
                    errors.append(
                        f"{path_id}: steps[{index}] recipe {recipe_id!r} needs unreachable substance {substance}"
                    )
                    step_ok = False
        elif kind == "reaction":
            reaction_id = step.get("reaction")
            definitions = state["reactions"].get(reaction_id) if isinstance(reaction_id, str) else None
            if not definitions:
                errors.append(f"{path_id}: steps[{index}] reaction {reaction_id!r} does not exist")
                step_ok = False
                continue
            wanted_substance = step.get("substance")
            runnable = False
            for reaction in definitions:
                inputs = {entry.get("id") for entry in reaction.get("inputs", []) or []
                          if isinstance(entry, dict) and entry.get("id")}
                catalysts = {entry.get("id") for entry in reaction.get("catalysts", []) or []
                             if isinstance(entry, dict) and entry.get("id")}
                devices = _reaction_devices(reaction)
                outputs = {entry.get("id") for entry in reaction.get("outputs", []) or []
                           if isinstance(entry, dict) and entry.get("id")}
                missing_inputs = sorted(inputs - state["reachable_substances"])
                missing_catalysts = sorted(catalysts - state["reachable_substances"])
                missing_devices = sorted(devices - state["reachable"])
                if missing_inputs or missing_catalysts or missing_devices:
                    continue
                if wanted_substance is not None and wanted_substance not in outputs:
                    continue
                runnable = True
                break
            if not runnable:
                errors.append(
                    f"{path_id}: steps[{index}] reaction {reaction_id!r} is not runnable "
                    f"or does not produce {wanted_substance!r}"
                )
                step_ok = False
        else:
            errors.append(f"{path_id}: steps[{index}] has unknown kind {kind!r}")
            step_ok = False

    if not final_yields_target:
        errors.append(f"{path_id}: the final step does not yield the declared item {item}")

    enables = path.get("enables", [])
    if not isinstance(enables, list):
        errors.append(f"{path_id}: enables must be a list")
        enables = []
    for reaction_id in enables:
        definitions = state["reactions"].get(reaction_id)
        if not definitions:
            errors.append(f"{path_id}: enabled reaction {reaction_id!r} does not exist")
            continue
        qualifies = False
        for reaction in definitions:
            required = _reaction_devices(reaction)
            if item in required:
                qualifies = True
                break
            flags = set(reaction.get("vessel_flags", []) or [])
            apparatus = state["apparatus_flags"].get(item[len("chemical:"):], set())
            if flags and flags <= apparatus and reaction.get("min_temperature", 0) <= 20 \
                    and not reaction.get("requires_heat") and not reaction.get("requires_stir"):
                qualifies = True
                break
            inputs = {entry.get("id") for entry in reaction.get("inputs", []) or []
                      if isinstance(entry, dict) and entry.get("id")}
            catalysts = {entry.get("id") for entry in reaction.get("catalysts", []) or []
                         if isinstance(entry, dict) and entry.get("id")}
            devices = required
            usable = (inputs <= state["reachable_substances"]
                      and catalysts <= state["reachable_substances"]
                      and devices <= state["reachable"])
            if usable and item in devices:
                qualifies = True
                break
        if not qualifies:
            errors.append(f"{path_id}: {item} is not a usable requirement for reaction {reaction_id!r}")

    guide_errors, resolved_guide = _validate_guide(state, path.get("guide"))
    errors.extend(f"{path_id}: {message}" for message in guide_errors)

    target_reachable = bool(item and item in state["reachable"])
    roots = sorted(_collect_roots(state, item)) if item else []
    criteria = {
        "source": bool(roots) and step_ok,
        "prerequisites": step_ok,
        "device": step_ok,
        "obtainable": final_yields_target and target_reachable,
        "no_deadlock": target_reachable,
        "guidance": bool(resolved_guide) and not guide_errors,
    }
    for name, passed in criteria.items():
        if not passed:
            errors.append(f"{path_id}: criterion {name} failed")

    record = {
        "id": path_id,
        "item": item,
        "direction": direction,
        "steps": steps,
        "enables": enables,
        "guide": resolved_guide,
        "roots": roots,
        "criteria": criteria,
    }
    return record, errors


def _classify_gaps(state: dict) -> dict[str, list[str]]:
    universe = state["universe"]
    reachable = state["reachable"]
    legacy = state["legacy_variants"]
    recipe_results = state["recipe_results"]
    classes: dict[str, list[str]] = {
        "legacy_variant": [],
        "world_block": [],
        "effect_output": [],
        "creative_only": [],
        "dev_only": [],
        "machine_output_blocked": [],
        "blocked_recipe": [],
        "missing_recipe": [],
    }
    for item in sorted(universe):
        if item in reachable:
            continue
        if item in legacy:
            classes["legacy_variant"].append(item)
        elif item in WORLD_BLOCKS:
            classes["world_block"].append(item)
        elif item in EFFECT_OUTPUTS:
            classes["effect_output"].append(item)
        elif item in CREATIVE_ONLY:
            classes["creative_only"].append(item)
        elif item in DEV_ONLY:
            classes["dev_only"].append(item)
        elif item in MACHINE_OUTPUTS:
            classes["machine_output_blocked"].append(item)
        elif item in recipe_results:
            classes["blocked_recipe"].append(item)
        else:
            classes["missing_recipe"].append(item)
    return classes


OPEN_GAP_CLASSES = ("blocked_recipe", "missing_recipe", "machine_output_blocked")


def audit(paths_path: Path = PATHS) -> dict:
    state = build_state()
    data = _read_json(paths_path)
    errors: list[str] = []
    directions = data.get("directions")
    if not isinstance(directions, dict) or len(directions) < MIN_DIRECTIONS:
        raise AuditError(f"directions must declare at least {MIN_DIRECTIONS} production chains")
    state["path_directions"] = set(directions)
    paths = data.get("paths")
    if not isinstance(paths, list):
        raise AuditError("paths must be a list")
    if len(paths) != EXPECTED_PATHS:
        errors.append(f"expected exactly {EXPECTED_PATHS} paths, got {len(paths)}")
    seen_ids: set[str] = set()
    seen_items: set[str] = set()
    records: list[dict] = []
    for path in paths:
        if not isinstance(path, dict):
            errors.append(f"path entry is not an object: {path!r}")
            continue
        record, path_errors = _validate_path(state, path, seen_ids, seen_items)
        records.append(record)
        errors.extend(path_errors)

    used_directions = sorted({record["direction"] for record in records if record["direction"] in directions})
    if len(used_directions) < MIN_DIRECTIONS:
        errors.append(f"paths cover {len(used_directions)} directions, need >= {MIN_DIRECTIONS}")
    direction_counts = {key: 0 for key in directions}
    for record in records:
        if record["direction"] in direction_counts:
            direction_counts[record["direction"]] += 1

    criteria_counts = {name: 0 for name in
                       ("source", "prerequisites", "device", "obtainable", "no_deadlock", "guidance")}
    for record in records:
        for name in criteria_counts:
            if record["criteria"].get(name):
                criteria_counts[name] += 1

    computed_gaps = _classify_gaps(state)
    declared_gaps = data.get("gaps")
    if not isinstance(declared_gaps, dict):
        errors.append("gaps section is required so the recorded universe matches the computed one")
    else:
        for name in sorted(set(computed_gaps) | set(declared_gaps)):
            declared = set(declared_gaps.get(name, []) or [])
            computed = set(computed_gaps.get(name, []))
            if declared != computed:
                missing = sorted(computed - declared)
                extra = sorted(declared - computed)
                errors.append(
                    f"gaps.{name} differs from the computed universe: missing={missing} extra={extra}"
                )
    open_gaps = {name: computed_gaps[name] for name in OPEN_GAP_CLASSES if computed_gaps.get(name)}
    gap_count = sum(len(items) for items in open_gaps.values())

    universe = state["universe"]
    report = {
        "ok": not errors,
        "errors": errors,
        "counts": {
            "universe": len(universe),
            "reachable": len(state["reachable"] & universe),
            "paths": len(records),
            "directions": len(used_directions),
            "open_survival_gaps": gap_count,
            "criteria_passed": sum(1 for record in records if all(record["criteria"].values())),
        },
        "direction_counts": direction_counts,
        "criteria_counts": criteria_counts,
        "paths": records,
        "open_gaps": open_gaps,
        "gaps": computed_gaps,
        "recipe_blocked": state["recipe_blocked"],
    }
    return report


def print_report(report: dict) -> None:
    counts = report["counts"]
    print("V19 acquisition-path audit (40 paths, 6 directions, 6 criteria)")
    print(f"  item universe={counts['universe']} reachable={counts['reachable']} "
          f"audited_paths={counts['paths']} directions={counts['directions']}/6")
    print("  directions: " + ", ".join(
        f"{name}={count}" for name, count in sorted(report["direction_counts"].items())))
    print("  criteria passed: " + ", ".join(
        f"{name}={count}/{counts['paths']}" for name, count in report["criteria_counts"].items()))
    gap_total = sum(len(items) for items in report["gaps"].values())
    print("  universe classification: " + ", ".join(
        f"{name}={len(items)}" for name, items in sorted(report["gaps"].items())))
    if report["open_gaps"]:
        print(f"  full-item gate: OPEN -- {counts['open_survival_gaps']} survival gaps recorded")
        for name, items in report["open_gaps"].items():
            print(f"    {name} ({len(items)}): " + ", ".join(items))
    else:
        print("  full-item gate: OK -- no open survival gaps")
    if report["errors"]:
        print("ERRORS")
        for error in report["errors"]:
            print("  " + error)
    status = "OK" if report["ok"] else "FAIL"
    print(f"RESULT: {status} -- {counts['criteria_passed']}/{counts['paths']} paths pass all 6 criteria; "
          f"full-item gate {'OPEN' if report['open_gaps'] else 'OK'}; "
          f"unclassified gaps={gap_total - counts['open_survival_gaps']} (legacy variants, world blocks, "
          "effect outputs, creative/dev items)")
    print("NOTE: static data audit; criterion 6 checks that referenced in-game guidance exists, "
          "and the human 30-minute run is tracked separately as PENDING_REAL_HUMAN.")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--strict-gaps", action="store_true",
                        help="fail when the full item universe still has open survival gaps")
    parser.add_argument("--json", help="write the report JSON to this path")
    args = parser.parse_args(argv)
    try:
        report = audit()
    except AuditError as exc:
        print(f"V19 acquisition-path audit: {exc}", file=sys.stderr)
        return 1
    print_report(report)
    if args.json:
        try:
            Path(args.json).write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n",
                                       encoding="utf-8")
        except OSError as exc:
            print(f"audit: cannot write {args.json}: {exc}", file=sys.stderr)
            return 1
    if not report["ok"]:
        return 1
    if args.strict_gaps and report["open_gaps"]:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
