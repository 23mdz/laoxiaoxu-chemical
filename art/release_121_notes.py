"""Release 1.2.1: fix placement priority (pump/formula/vessel ate block placement)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.2.1 (connection & placement fix)

- Fixed "cannot attach new parts to the pump": PumpBlock consumed every right click to toggle its
  mode, so a held block item (pipe, vessel, mantle, ...) was never placed. It now returns PASS when
  the hand holds a block item and only toggles with a bare hand / tool.
- Same class of bug in the Formula Dispenser (it opened its menu instead of letting you place a pipe
  next to it) - now it only opens for non-block items.
- Vessel: holding an empty vessel item used to be caught by the pour/scoop code ("no transferable
  content") and blocked placement; empty block items now fall through to vanilla placement.
- Pump model: brass pipe sockets were added on every casing face, so pipes that connect on any side
  also look connected (the front nozzle still shows the extract/insert mode).
- New regression tests: placement priority (pump / dispenser / vessel yield to block items) and the
  per-face pipe connection predicate. 154 checks + 27 walkthroughs.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.2.0", "mod_version=1.2.1")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.2.1")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.2.0 (modular equipment, Create-inspired)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (147 checks + 27 walkthroughs)", "SELFTEST: OK (154 checks + 27 walkthroughs)")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
