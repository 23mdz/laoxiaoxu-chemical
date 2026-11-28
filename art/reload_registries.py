"""Add reload() to every data registry so /chemistry reload can hot-reload data tables."""

from pathlib import Path

SRC = Path(__file__).resolve().parents[1] / "src" / "main" / "java" / "com" / "chemical"

# field(s) to clear, flag name, extra reset line (optional)
SPECS = {
    "chemistry/AzeotropeRegistry.java":      ("AZEOTROPES", "loaded", ""),
    "chemistry/PassivationRegistry.java":    ("RULES", "loaded", ""),
    "chemistry/SolubilityRegistry.java":     ("TABLE", "loaded", ""),
    "chemistry/Indicators.java":             ("TABLE", "loaded", ""),
    "chemistry/SolubilityRules.java":        ("TABLE", "loaded", ""),
    "chemistry/DecompositionRegistry.java":  ("TABLE", "loaded", ""),
    "chemistry/AcidityRegistry.java":        ("TABLE", "loaded", ""),
    "chemistry/ThermoRegistry.java":         ("TABLE", "loaded", ""),
    "chemistry/SafetyRegistry.java":         ("", "loaded",
        "pressureLimitKpa = 300.0; overpressure = true; bumping = true; toxicGas = true; corrosion = true;"),
    "chemistry/SubstanceManager.java":       ("BY_ID, BY_FORMULA, FALLBACKS", "builtinLoaded", ""),
    "reaction/ReactionRegistry.java":        ("REACTIONS, PRIORITY", "builtinLoaded", ""),
}


def build_method(spec) -> str:
    fields, flag, extra = spec
    lines = ["    /** Clears cached data and reloads builtin + config tables (for /chemistry reload). */",
             "    public static synchronized void reload()",
             "    {"]
    for f in [x.strip() for x in fields.split(",") if x.strip()]:
        lines.append(f"        {f}.clear();")
    if extra:
        lines.append("        " + extra)
    lines.append(f"        {flag} = false;")
    lines.append("        loadBuiltin();")
    lines.append("    }")
    return "\n".join(lines)


def main() -> None:
    for rel, spec in SPECS.items():
        p = SRC / rel
        t = p.read_text(encoding="utf-8")
        if "public static synchronized void reload()" in t:
            print(f"skip {rel} (already has reload)")
            continue
        method = build_method(spec)
        # insert before the final closing brace of the class
        idx = t.rstrip().rfind("\n}")
        t = t[:idx] + "\n" + method + "\n}\n"
        p.write_text(t, encoding="utf-8")
        print(f"added reload() to {rel}")


if __name__ == "__main__":
    main()
