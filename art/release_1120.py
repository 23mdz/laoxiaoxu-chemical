"""Release 1.12.0: side reactions + selectivity."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.12.0 (side reactions + selectivity)

- Reactions accept an optional `selectivity` (0..1) and a `side_products` list: the engine splits the
  converted reactants between the main products (x selectivity) and the side products (x 1-selectivity),
  so a data pack can model byproducts and yield without touching Java
- `tools/audit_data.py` now checks side-product substance references and atom conservation for the
  side channel (both product sets must balance against the inputs)
- 4 new regression checks (70/30 yield split, side product mass, limiting reactant consumed, total
  mass conserved). 229 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.11.0", "mod_version=1.12.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.12.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.11.0 (differentiated glassware)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (225 checks + 27 walkthroughs)", "SELFTEST: OK (229 checks + 27 walkthroughs)")
    t = t.replace("- Differentiated glassware: cylindrical/pear/pressure-equalising funnels and a thermometer-port distillation head",
                  "- Side reactions and selectivity: reactions declare a selectivity and side products, engine splits the yield\n- Differentiated glassware: cylindrical/pear/pressure-equalising funnels and a thermometer-port distillation head")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
