"""Release 1.16.0: receiver overflow diagnostics."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.16.0 (receiver overflow)

- Distillation and neighbour-routed outputs now detect a full receiver: the amount that cannot fit
  spills out, logs a once-only warning and shows a cloud particle, so a full collection flask is
  diagnosable instead of silently losing material
- New `chemistry/Overflow.amount` pure helper (grams that do not fit), unit-tested
- 3 new regression checks (roomy holds all, nearly-full overflows, completely full overflows all).
  241 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.15.0", "mod_version=1.16.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.16.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.15.0 (condenser efficiency)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (238 checks + 27 walkthroughs)", "SELFTEST: OK (241 checks + 27 walkthroughs)")
    t = t.replace("- Condenser efficiency: air < Liebig/Allihn < coil condenser scales distillate recovery",
                  "- Receiver overflow: a full collection flask spills with a warning instead of silently losing material\n- Condenser efficiency: air < Liebig/Allihn < coil condenser scales distillate recovery")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
