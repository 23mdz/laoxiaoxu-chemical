"""V20 P2a: flatten the 1.20.1 data bundles into 1.21.1-style NeoForge JSON.

The output keeps every shipped substance/reaction object (fields unchanged) so
the NeoForge side can count and validate the full data set before its engine is
ported. Run from the repository root:

    python tools/migrate_v20_data.py
"""
from __future__ import annotations

import json
import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "resources" / "data" / "chemical"
DST = ROOT / "neoforge" / "src" / "main" / "resources" / "data" / "chemical" / "neo"


def load_bundles(pattern: str, key: str) -> list[dict]:
    rows: list[dict] = []
    for path in sorted(SRC.glob(pattern)):
        data = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(data, list):
            rows.extend(data)
        elif isinstance(data, dict):
            rows.extend(data.get(key, []))
    return rows


def main() -> None:
    substances = load_bundles("substances/*.json", "substances")
    reactions = load_bundles("reactions/*.json", "reactions")
    elements = [json.loads(path.read_text(encoding="utf-8"))
                for path in sorted((SRC / "elements").glob("*.json"))
                if path.name != "index.json"]
    minerals = [json.loads(path.read_text(encoding="utf-8"))
                for path in sorted((SRC / "minerals").glob("*.json"))
                if path.name != "index.json"]

    DST.mkdir(parents=True, exist_ok=True)
    payloads = {
        "substances.json": {"schema": 1, "substances": substances},
        "reactions.json": {"schema": 1, "reactions": reactions},
        "elements.json": {"schema": 1, "elements": elements},
        "minerals.json": {"schema": 1, "minerals": minerals},
    }
    for name, payload in payloads.items():
        path = DST / name
        path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"{name}: {len(next(value for key, value in payload.items() if key != 'schema'))} rows")


if __name__ == "__main__":
    main()
