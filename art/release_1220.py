"""Release 1.22.0: content packs + reference integrity (stage 4)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.22.0 (content packs + reference integrity, stage 4)

- `content_pack.json` now carries `schema_version` (default 1); a manifest with a newer schema is
  rejected with a warning, leaving room for migration. Manifests from every loaded mod (jar
  resources / data packs exposing `data/chemical/content_pack.json`) and the config file are merged
  (ids unioned) before being applied, so a data pack can delete defaults and config can delete more.
- `ReferenceValidator` runs once at startup and logs the result (number of problems plus one line
  each); `/chemistry audit content` stays the manual version.
- Deleted content inside a placed vessel is no longer only a placeholder: the vessel reports
  `missingContentIds()` / `hasMissingContent()`, the reactor panel shows a warning, and
  `/chemistry vessel export` (JSON to chat + log) and `/chemistry vessel clear` (remove the missing
  substances) give the player an explicit migration path. Old saves load and tick unchanged.
- 5 new checks (291): schema validation, manifest merge, missing-content detection, clear, and reload
  restoring the deleted substance.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.21.0", "mod_version=1.22.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.22.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.21.0 (node behavior + operation registries, stage 3)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (286 checks + 27 walkthroughs)", "SELFTEST: OK (291 checks + 27 walkthroughs)")
    t = t.replace("- Pluggable node behaviors and reaction operations",
                  "- Content packs: `content_pack.json` schema version, datapack+config manifest merge, startup"
                  " reference check, `/chemistry vessel export|clear` for deleted content\n"
                  "- Pluggable node behaviors and reaction operations")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
