"""Release 1.15.0: condenser efficiency."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.15.0 (condenser efficiency)

- Apparatus accept a `condensing_efficiency` (0..1) field; distillation now scales the recovered
  distillate by the mounted condenser - air condensers (no water jacket) 0.5, Liebig/Allihn 0.95,
  coil 0.98, fractionating columns 0.7-0.85. A vessel without a condenser keeps the legacy full
  recovery, so existing setups are unchanged
- New `ReactionEngine.Host.condenserEfficiency()` (0 = none) resolved by `VesselReactionHost` from
  the mounted condenser/column attachments
- 2 new regression checks (full recovery vs a 50 % condenser). 238 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.14.0", "mod_version=1.15.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.15.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.14.0 (visible reaction state)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (236 checks + 27 walkthroughs)", "SELFTEST: OK (238 checks + 27 walkthroughs)")
    t = t.replace("- Visible reaction state: bubbling / reflux drips / precipitate crystals as particles",
                  "- Condenser efficiency: air < Liebig/Allihn < coil condenser scales distillate recovery\n- Visible reaction state: bubbling / reflux drips / precipitate crystals as particles")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
