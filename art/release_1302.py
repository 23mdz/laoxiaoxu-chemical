"""Release 1.30.2: fix status screen integer capacity format crash."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.30.2 (fix status screen crash)

- Fix `IllegalFormatConversionException: f != java.lang.Integer` when opening the cooling-jacket or
  pump status screen: `IChemicalContainer.getCapacity()` returns an int and was passed to `%.0f`.
  The capacity is now formatted with `%d`.
- No data/save changes.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.30.1", "mod_version=1.30.2")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.30.2")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.30.1 (fix pump placement crash)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8").replace("chemical-1.30.1", "chemical-1.30.2")
    r.write_text(t, encoding="utf-8")
    print("README version updated")


if __name__ == "__main__":
    main()
