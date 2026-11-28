"""Release 1.21.0: node behavior + reaction operation registries (stage 3)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.21.0 (node behavior + operation registries, stage 3)

- New `apparatus/network/behavior/NetworkNodeBehavior` + `NetworkNodeBehaviorRegistry`: nodes resolve
  behaviors by name (apparatus JSON `behaviors` plus legacy attachment flags), and the vessel
  dispatches its network tick through the registry instead of calling Distillation/Filter/Separator
  directly. Built-in behaviors (distillation/filtration/separation) are registered at startup;
  third-party mods can register their own and data packs can reference them by name.
- New `reaction/ReactionOperation` + `OperationRegistry`: the engine's `op` dispatch (filter, extract,
  distill, recrystallize, dissolve, cool_crystallize, refine) now goes through a registry instead of
  an if-chain; third-party operations can be registered. `op:distill` remains the shortcut/compat
  path for standalone apparatus.
- 3 new checks (286): a custom behavior resolves for a runtime apparatus and ticks on the node, and a
  custom reaction operation registers through the registry.
- Built-in behaviors keep their existing throttling (10-tick distillation/filtration/separation).

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.20.0", "mod_version=1.21.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.21.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.20.0 (pipe block entity + fluid transport, stage 2b)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (283 checks + 27 walkthroughs)", "SELFTEST: OK (286 checks + 27 walkthroughs)")
    t = t.replace("- Pipe block entities with fluid buffers: liquid/gas really moves along the player's pipe layout",
                  "- Pluggable node behaviors and reaction operations: data packs reference registered behaviors,"
                  " third-party mods add operations without touching the engine\n"
                  "- Pipe block entities with fluid buffers: liquid/gas really moves along the player's pipe layout")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
