#!/usr/bin/env python3
"""P1.4b: generate/validate the family item-model variant overrides.

Every apparatus family has one item id (``families.json``: ``test_tube``,
``flask``, ``bottle``, ``gauge``, ``separating_funnel``, ...).  The family item
carries the selected legacy variant in the ``apparatus_variant`` NBT tag; the
client item model must follow it.

The client registers the ``chemical:variant`` item-model predicate
(``ApparatusVariantModels``) which returns the variant's index inside its
family.  Each multi-variant family item model therefore needs an ``overrides``
list pointing the index at the existing ``chemical:item/<variant>`` model:

    {
      "parent": "chemical:block/round_flask_s3",
      "overrides": [
        { "predicate": { "chemical:variant": 0 }, "model": "chemical:item/round_flask" },
        { "predicate": { "chemical:variant": 1 }, "model": "chemical:item/multi_neck_flask" },
        ...
      ]
    }

Index 0 is the family base and is emitted whenever the family id is not itself
the first variant (``flask`` -> ``round_flask``).  When a variant id equals the
family id (``fractionating_column`` is the second variant of its family) that
index keeps the item model's own parent instead of a self-referencing override.

Run from the repository root:
    python tools/gen_apparatus_item_models.py --check   # exit 1 when work remains
    python tools/gen_apparatus_item_models.py --write   # (re)generate overrides
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APPARATUS_DIR = ROOT / "src/main/resources/assets/chemical/apparatus"
ITEM_MODEL_DIR = ROOT / "src/main/resources/assets/chemical/models/item"
PREDICATE = "chemical:variant"


def load_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def expected_overrides(family: dict) -> list[dict]:
    """Canonical overrides of one family, skipping the self-index (if any)."""
    family_id = family["id"]
    out = []
    for index, variant in enumerate(family["variants"]):
        if variant == family_id:
            # the item's own parent is this variant's model; an override would
            # have to reference itself
            continue
        out.append({"predicate": {PREDICATE: index}, "model": f"chemical:item/{variant}"})
    return out


def value_span(text: str, key: str) -> tuple[int, int] | None:
    """Span of the value of a top-level ``"key": value`` member, or None."""
    match = re.search(r'"%s"\s*:\s*' % re.escape(key), text)
    if not match:
        return None
    start = match.end()
    opener = text[start]
    if opener not in "[{":
        # string / number / literal: walk to the next , or } at depth 0
        end = start
        while end < len(text) and text[end] not in ",}":
            end += 1
        return start, end
    closing = "]" if opener == "[" else "}"
    depth = 0
    in_string = False
    escaped = False
    index = start
    while index < len(text):
        char = text[index]
        if in_string:
            if escaped:
                escaped = False
            elif char == "\\":
                escaped = True
            elif char == '"':
                in_string = False
        else:
            if char == '"':
                in_string = True
            elif char == opener:
                depth += 1
            elif char == closing:
                depth -= 1
                if depth == 0:
                    return start, index + 1
        index += 1
    return None


def format_overrides(overrides: list[dict]) -> str:
    lines = ["["]
    for position, override in enumerate(overrides):
        comma = "," if position + 1 < len(overrides) else ""
        lines.append(
            f'    {{ "predicate": {{ "{PREDICATE}": {override["predicate"][PREDICATE]} }}, '
            f'"model": "{override["model"]}" }}{comma}'
        )
    lines.append("  ]")
    return "\n".join(lines)


def replace_member(text: str, key: str, rendered: str) -> str:
    """Replace (or insert) a top-level member, keeping the rest byte-identical."""
    span = value_span(text, key)
    if span:
        start, end = span
        key_start = text.rfind('"%s"' % key, 0, start)
        return text[:key_start] + '"%s": %s' % (key, rendered) + text[end:]

    # insert before the closing brace of the top-level object
    close = text.rstrip().rfind("}")
    if close < 0:
        raise SystemExit("not an object")
    before = text[:close].rstrip()
    comma = "" if before.endswith("{") else ","
    return before + comma + '\n  "%s": %s\n' % (key, rendered) + text[close:]


def remove_member(text: str, key: str) -> str:
    span = value_span(text, key)
    if not span:
        return text
    start, end = span
    key_start = text.rfind('"%s"' % key, 0, start)
    # swallow the preceding comma (or the following one when first)
    prefix = text[:key_start]
    suffix = text[end:]
    stripped = prefix.rstrip()
    if stripped.endswith(","):
        prefix = stripped[:-1] + "\n"
    else:
        stripped_suffix = suffix.lstrip()
        if stripped_suffix.startswith(","):
            suffix = stripped_suffix[1:]
    return prefix.rstrip() + "\n" + suffix.lstrip()


def plan_family(family: dict) -> dict:
    model_path = ITEM_MODEL_DIR / (family["id"] + ".json")
    if not model_path.exists():
        raise SystemExit(f"missing family item model: {model_path.relative_to(ROOT)}")
    for variant in family["variants"]:
        variant_model = ITEM_MODEL_DIR / (variant + ".json")
        if not variant_model.exists():
            raise SystemExit(f"missing variant item model: {variant_model.relative_to(ROOT)}")
    document = load_json(model_path)
    actual = document.get("overrides")
    expected = expected_overrides(family)
    changed = actual != (expected if expected else None)
    return {
        "family": family["id"],
        "model_path": model_path,
        "expected": expected,
        "changed": changed,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--check", action="store_true", help="report work, change nothing")
    group.add_argument("--write", action="store_true", help="write the overrides")
    args = parser.parse_args()

    families = load_json(APPARATUS_DIR / "families.json")["families"]
    plans = [plan_family(family) for family in families]

    # every referenced model must exist and be a normal item model
    for plan in plans:
        for override in plan["expected"]:
            namespace, path = override["model"].split(":", 1)
            relative = path[len("item/"):] if path.startswith("item/") else path
            if not (ITEM_MODEL_DIR / (relative + ".json")).exists():
                raise SystemExit(f"{plan['family']}: missing override model {override['model']}")

    changed = [plan for plan in plans if plan["changed"]]
    multi = [plan["family"] for plan in plans if len(plan["expected"]) > 0]
    print(f"{len(plans)} families, {len(multi)} multi-variant: {', '.join(multi)}")
    print(f"{len(changed)} model(s) need the chemical:variant overrides")
    for plan in changed:
        print(f"  {plan['model_path'].relative_to(ROOT)}")

    if not changed:
        return 0
    if args.check:
        return 1

    for plan in changed:
        path: Path = plan["model_path"]
        text = path.read_bytes().decode("utf-8")
        if plan["expected"]:
            text = replace_member(text, "overrides", format_overrides(plan["expected"]))
        else:
            text = remove_member(text, "overrides")
        # the textual edit must stay valid JSON and match the plan
        document = json.loads(text)
        if document.get("overrides") != (plan["expected"] if plan["expected"] else None):
            raise SystemExit(f"generated overrides do not round-trip: {path}")
        path.write_bytes(text.encode("utf-8"))
    print(f"wrote {len(changed)} model(s)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
