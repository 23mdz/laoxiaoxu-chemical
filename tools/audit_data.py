"""Audits all Chemical data files.

Checks that every substance id referenced by reactions, azeotropes,
passivation rules and solubility data actually exists, that every reaction is
complete enough to run, and that all JSON files parse.

Exit code 0 = clean, 1 = problems found.
"""

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "src" / "main" / "resources" / "data" / "chemical"

problems = []


def load_json(path: Path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:  # noqa: BLE001
        problems.append(f"bad json: {path.name}: {exc}")
        return None


def main() -> int:
    substances = {s["id"]: s for s in load_json(DATA / "substances" / "builtin.json") or []}
    if not substances:
        problems.append("no substances loaded")
        return 1

    def need(ids, where):
        for i in ids:
            if i and i not in substances:
                problems.append(f"{where}: unknown substance '{i}'")

    reactions = 0
    for f in sorted(DATA.glob("reactions/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for r in doc.get("reactions", []):
            reactions += 1
            for key in ("inputs", "catalysts", "outputs"):
                for a in r.get(key, []):
                    need([a.get("id")], f"{f.name}:{r.get('id')}:{key}")
            if r.get("op", "none") not in ("none", "filter", "extract", "distill", "recrystallize", "dissolve", "cool_crystallize"):
                problems.append(f"{f.name}:{r.get('id')}: unknown op '{r.get('op')}'")
            if r.get("op", "none") == "none" and not r.get("inputs") and not r.get("outputs"):
                problems.append(f"{f.name}:{r.get('id')}: empty stoichiometric reaction")

    for f in sorted(DATA.glob("azeotropes/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for a in doc.get("azeotropes", []):
            need([a.get("substance")], f"{f.name}:azeotrope")
            if not 0 < a.get("fraction", 0) < 1:
                problems.append(f"{f.name}: azeotrope fraction out of range: {a}")

    for f in sorted(DATA.glob("passivation/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for a in doc.get("passivation", []):
            need([a.get("metal"), a.get("acid")], f"{f.name}:passivation")

    for f in sorted(DATA.glob("solubility/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for a in doc.get("solubility", []):
            need([a.get("substance")], f"{f.name}:solubility")

    for f in sorted(DATA.glob("recipes/*.json")):
        load_json(f)

    print(f"substances={len(substances)} reactions={reactions} problems={len(problems)}")
    for p in problems[:40]:
        print("  -", p)
    return 0 if not problems else 1


if __name__ == "__main__":
    sys.exit(main())
