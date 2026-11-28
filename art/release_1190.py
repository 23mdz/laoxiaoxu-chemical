"""Release 1.19.0: runtime apparatus registration (stage 1a)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.19.0 (runtime apparatus registration, stage 1a)

- One generic placeable apparatus: `GenericApparatusBlock` (+ the existing vessel block entity) and
  `GenericApparatusItem` carry the apparatus id in NBT, so a placeable apparatus defined by JSON at
  runtime no longer needs a DeferredRegister entry. Built-in apparatus keep their per-id items
  (models/recipes unchanged); data-pack apparatus fall back to the generic block/item automatically.
- `ApparatusType` gains `behaviors` (default empty) and `ApparatusBehaviors` (component registry:
  heatable / condensable / separable / sealable / pumpable / stirrable / reactable). Legacy content
  keeps working because the set is also derived from `flags`.
- `/chemistry reload` now reloads apparatus definitions too (`ApparatusRegistry.reload`) and
  refreshes the port table. Placed blocks keep their apparatus id, so old saves load unchanged.
- Deleting an apparatus definition degrades placed blocks to a placeholder: id and NBT are kept,
  the reactor panel shows "unknown apparatus", and ticking does not crash.
- New `/chemistry give apparatus <id>` (player permission) hands out the correct per-id or generic
  item; creative tab lists runtime apparatus capacity variants when the definition exists at start.
- 6 new checks (271 total). Generic block model/texture generated (`chemical:apparatus`, SIZE 1..5).

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.18.1", "mod_version=1.19.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.19.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.18.1 (network scale budget + expanded docs)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (265 checks + 27 walkthroughs)", "SELFTEST: OK (271 checks + 27 walkthroughs)")
    t = t.replace("- Apparatus networks: vessels/pipes/pumps form discoverable networks",
                  "- Runtime apparatus: placeable apparatus defined by JSON at runtime use one generic block/item"
                  " (id in NBT), `/chemistry reload` refreshes definitions, deleted ones degrade to a placeholder\n"
                  "- Apparatus networks: vessels/pipes/pumps form discoverable networks")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
