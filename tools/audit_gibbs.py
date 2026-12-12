#!/usr/bin/env python3
"""Audit the P6b.1 Gibbs formation table (data/chemical/thermo/gibbs).

Checks, without starting Minecraft:
  * every registered substance has exactly one entry (coverage 208/208 today
    is derived from the substance files, never hard-coded);
  * a null delta_g_kj_per_mol is marked UNKNOWN and carries no numeric value;
  * a known (numeric) value carries a LITERATURE/ESTIMATED confidence and a
    non-empty source;
  * confidence names are valid and substance ids are not duplicated.

The audit is intentionally independent from the Java loader so a bad data
commit fails before the game or a test JVM is started.
"""
from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path

CONFIDENCES = {"LITERATURE", "ESTIMATED", "UNKNOWN"}


def load_json(path: Path):
    with path.open("r", encoding="utf-8") as handle:
        return json.load(handle)


def substance_entries(path: Path) -> list[dict]:
    doc = load_json(path)
    if isinstance(doc, list):
        return [item for item in doc if isinstance(item, dict)]
    if isinstance(doc, dict) and isinstance(doc.get("substances"), list):
        return [item for item in doc["substances"] if isinstance(item, dict)]
    return []


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", type=Path,
                        default=Path("src/main/resources/data/chemical"))
    args = parser.parse_args()

    problems: list[str] = []
    warnings: list[str] = []

    substances: dict[str, str] = {}
    for path in sorted((args.root / "substances").glob("*.json")):
        for item in substance_entries(path):
            sid = item.get("id")
            if not sid:
                continue
            if sid in substances:
                problems.append(f"duplicate substance id '{sid}' in {path.name}")
            substances[sid] = path.name
    if not substances:
        print("no substances loaded")
        return 1

    gibbs_path = args.root / "thermo" / "gibbs" / "builtin.json"
    if not gibbs_path.exists():
        print(f"PROBLEM missing {gibbs_path}")
        return 1
    try:
        doc = load_json(gibbs_path)
    except (OSError, json.JSONDecodeError) as exc:
        print(f"PROBLEM bad json {gibbs_path}: {exc}")
        return 1
    entries = doc.get("gibbs") if isinstance(doc, dict) else doc
    if not isinstance(entries, list):
        print(f"PROBLEM {gibbs_path}: expected a 'gibbs' array")
        return 1

    by_substance: dict[str, dict] = {}
    counts = {name: 0 for name in CONFIDENCES}
    for index, entry in enumerate(entries):
        where = f"gibbs[{index}]"
        if not isinstance(entry, dict):
            problems.append(f"{where}: entry must be an object")
            continue
        sid = entry.get("substance")
        if not isinstance(sid, str) or not sid.strip():
            problems.append(f"{where}: missing substance id")
            continue
        sid = sid.strip()
        if sid in by_substance:
            problems.append(f"{where}: duplicate entry for '{sid}'")
            continue
        by_substance[sid] = entry

        confidence = entry.get("confidence")
        if confidence not in CONFIDENCES:
            problems.append(f"{sid}: invalid confidence {confidence!r}")
            continue
        counts[confidence] += 1

        value = entry.get("delta_g_kj_per_mol")
        source = entry.get("source")
        if value is None:
            if confidence != "UNKNOWN":
                problems.append(f"{sid}: null delta G must be UNKNOWN, got {confidence}")
            if source not in (None, ""):
                warnings.append(f"{sid}: UNKNOWN entry carries a source string")
            continue

        if confidence == "UNKNOWN":
            problems.append(f"{sid}: UNKNOWN must not carry a numeric delta G")
        if isinstance(value, bool) or not isinstance(value, (int, float)):
            problems.append(f"{sid}: delta G must be a number or null")
        elif not math.isfinite(float(value)):
            problems.append(f"{sid}: delta G is not finite")
        if not isinstance(source, str) or not source.strip():
            problems.append(f"{sid}: known delta G must carry a non-empty source")

    registered = set(substances)
    listed = set(by_substance)
    missing = sorted(registered - listed)
    extra = sorted(listed - registered)
    for sid in missing:
        problems.append(f"missing Gibbs entry for registered substance '{sid}'")
    for sid in extra:
        problems.append(f"Gibbs entry for unregistered substance '{sid}'")

    coverage = len(registered & listed)
    print(f"substances={len(registered)} gibbs={len(listed)} "
          f"literature={counts['LITERATURE']} estimated={counts['ESTIMATED']} "
          f"unknown={counts['UNKNOWN']} missing={len(missing)} extra={len(extra)}")
    print(f"coverage={coverage}/{len(registered)}")
    for warning in warnings:
        print(f"WARN {warning}")
    for problem in problems:
        print(f"PROBLEM {problem}")
    print(f"problems={len(problems)} warnings={len(warnings)}")
    return 0 if not problems else 1


if __name__ == "__main__":
    sys.exit(main())
