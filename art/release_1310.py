"""Release 1.31.0: coolant loop on any face, jacket through-flow, pump filling."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.31.0 (cooling loop: any-face connections, through-flow jacket, pump filling)

- **Pipes now connect to the cooling jacket** (and the jacket/pipes/vessels know each other): the pipe
  arm predicate and pump/vessel port checks include `CoolingJacketBlock`, so a jacket placed inline
  with pipes really joins the network instead of sitting isolated.
- **Jacket is a through-flow heat exchanger**: coolant enters from any connected face and the same
  volume leaves through another face; the jacket heat exchange warms the coolant (no evaporation any
  more), so the warm water is carried back into the loop. A jacket with only one connection buffers.
- **Closed loop**: pump -> pipe -> jacket -> pipe -> pump works. Pump <-> pipe/vessel uses a 40 %
  fill hysteresis (fills the pump when low, pushes out when above 40 %), so the loop circulates
  instead of ping-ponging.
- **Pump can be filled/drained**: water bucket -> 1000 mL, empty bucket <- 1000 mL, and any chemical
  container item (flask/beaker) can also pour into or out of the pump. Filling works on any face.
- **Pump pushes/pulls on all six faces**, not just its FACING side.
- Tests: coolant loop (pump-pipe-jacket-pipe-pump) moves water and conserves mass; pump output on a
  non-facing side; jacket closed-loop mass. No data changes.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.30.3", "mod_version=1.31.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.31.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.30.3 (pump controls on the status screen)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8").replace("chemical-1.30.3", "chemical-1.31.0")
    r.write_text(t, encoding="utf-8")
    print("README version updated")


if __name__ == "__main__":
    main()
