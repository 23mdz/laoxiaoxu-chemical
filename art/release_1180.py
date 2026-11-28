"""Release 1.18.0: apparatus network architecture + content deletion (stages 1-4)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.18.0 (apparatus networks + content deletion)

Architecture overhaul in four stages.

- Stage 1 - network skeleton: new `apparatus/network` package (`NetworkNode`, `NetworkPort`,
  `NetworkEdge`, `ApparatusNetwork`, `TopologyScanner`, `NetworkScheduler`). Vessels and pumps are
  nodes, pipes are edges; topology is rebuilt only on place/remove/neighbour change (bounded per
  tick), idle networks are never ticked. `/chemistry debug network` prints nodes, edges, activity
  and tick cost.
- Stage 2 - ports: `PortType` (ground joint / flange / tube / thermometer), `Port` + `PortRegistry`,
  seal state per port. A mismatched joint reports `LEAK`, the vessel is treated as unsealed (gas
  escapes) and the reactor panel shows a leak warning; the command shows the seal state.
- Stage 3 - physical distillation: `NodeRole`, `DistillationNode`, `FilterNode`, `SeparatorNode`.
  A vessel with a condenser/column and a neighbouring receiver distils continuously every 10 ticks
  (azeotrope-aware, condenser efficiency, column reflux, receiver overflow diagnosed). The engine's
  one-shot `op:distill/filter/extract` is skipped only while this network path is active; standalone
  setups keep the old behaviour.
- Stage 4 - deletable content: `config/chemical/content_pack.json` with `disabled`/`removed` lists;
  `SubstanceManager`/`ReactionRegistry`/`ApparatusRegistry` gained `remove(id)`; missing lookups are
  recorded in `MissingReferences` (no longer silent); `ReferenceValidator` + `/chemistry audit content`
  report broken references; the reactor panel marks missing substances. Old saves keep unknown ids
  with their mass and keep ticking; `/chemistry reload` re-applies the manifest.
- 15 new self-test checks (249 -> 264) including three-vessel chain split, leak on a flange/ground
  joint mismatch, receiver collection/overflow and delete/reload restoration.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.17.0", "mod_version=1.18.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.18.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.17.0 (gas compressor)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (244 checks + 27 walkthroughs)", "SELFTEST: OK (264 checks + 27 walkthroughs)")
    t = t.replace("- Gas compressor: pressurises the sealed vessel above (+200 kPa), persisted and vented correctly",
                  "- Apparatus networks: vessels/pipes/pumps form discoverable networks (`/chemistry debug network`), "
                  "idle networks sleep\n- Port standards (ground joint/flange/tube/thermometer) with leak diagnostics\n"
                  "- Continuous network distillation/filtration/separation into a receiver\n"
                  "- Deletable content: `content_pack.json` disable/remove + `/chemistry audit content`\n"
                  "- Gas compressor: pressurises the sealed vessel above (+200 kPa), persisted and vented correctly")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
