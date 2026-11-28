"""Release 1.20.0: pipe block entity + fluid transport (stage 2b)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.20.0 (pipe block entity + fluid transport, stage 2b)

- `PipeBlock` is now a `BaseEntityBlock`; every pipe has a `PipeBlockEntity` with a 250 mL buffer
  (NBT persisted) and implements `NetworkNode`. Pipes are therefore **nodes** with fluid buffers,
  not just edges; the topology scanner was rewritten to a node-only BFS.
- `ApparatusNetwork.tick` now runs a flow pass before node ticks: pipe <-> pipe equalises liquid,
  a pipe delivers liquid into an adjacent vessel that holds less, a pump pushes its tank into an
  adjacent pipe, and gases equalise on every edge. All transfers go through
  `chemistry/FluidTransport` (mass-conserving).
- `DistillationNode` deposits the distillate into an adjacent pipe when no receiver vessel is
  adjacent; the pipe network then delivers it to the receiver. A receiver connected through pipes is
  now reachable (layout matters).
- 7 new checks (283): pipe buffer, pipe -> vessel delivery with mass conservation, distillation via
  pipe (deposit / deliver / conserve), and the network tests were updated for pipes being nodes
  (3 vessels + 2 pipes = 5 nodes; 20 networks = 100 nodes).
- Network budget still holds (see [PERF] network scale in the verify log).

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.19.1", "mod_version=1.20.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.20.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.19.1 (fluid transport primitives, stage 2a)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (276 checks + 27 walkthroughs)", "SELFTEST: OK (283 checks + 27 walkthroughs)")
    t = t.replace("- Fluid transport primitives: mass-conserving liquid/gas levelling for the apparatus network",
                  "- Pipe block entities with fluid buffers: liquid/gas really moves along the player's pipe layout\n"
                  "- Distillation can deposit into pipes and be delivered to a receiver through the network\n"
                  "- Fluid transport primitives: mass-conserving liquid/gas levelling for the apparatus network")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
