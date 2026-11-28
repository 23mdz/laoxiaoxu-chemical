"""Release 1.30.3: pump status screen controls (RPM slider + mode toggle)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.30.3 (pump controls on the status screen)

- The pump status screen is no longer read-only: it now has a **0-1200 RPM slider** and an
  **EXTRACT / INSERT mode toggle**, both sent to the server (`PumpSettingsC2S`). When the pump sits
  on a machine, the machine RPM is updated too so the slider always takes effect. The pipe network is
  invalidated on a mode change.
- No data/save changes.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.30.2", "mod_version=1.30.3")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.30.3")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.30.2 (fix status screen crash)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8").replace("chemical-1.30.2", "chemical-1.30.3")
    r.write_text(t, encoding="utf-8")
    print("README version updated")


if __name__ == "__main__":
    main()
