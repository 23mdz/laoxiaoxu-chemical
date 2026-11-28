"""Release 1.17.0: gas compressor."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.17.0 (gas compressor)

- New compressor machine: right-click toggles it, and it pressurises the sealed vessel directly above
  by a fixed +200 kPa. The boost is a persisted container field, so it survives save/load and shows up
  in the pressure readout, the reactor screen and the overpressure venting
- Overpressure venting now subtracts the compressor boost, so a vessel whose boost alone exceeds the
  limit vents all of its gas
- New `CompressorBlock` / `CompressorBlockEntity`, apparatus entry, block model and item texture
- 3 new regression checks (boost raises pressure, boosted vessel vents, boost survives NBT round-trip).
  244 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.16.0", "mod_version=1.17.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.17.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.16.0 (receiver overflow)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (241 checks + 27 walkthroughs)", "SELFTEST: OK (244 checks + 27 walkthroughs)")
    t = t.replace("- Receiver overflow: a full collection flask spills with a warning instead of silently losing material",
                  "- Gas compressor: pressurises the sealed vessel above (+200 kPa), persisted and vented correctly\n- Receiver overflow: a full collection flask spills with a warning instead of silently losing material")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
