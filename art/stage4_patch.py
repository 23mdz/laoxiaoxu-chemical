"""Stage 4: content pack delete/disable, reference validation, missing diagnostics, migration."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def main() -> None:
    # ------------------------------------------------ SubstanceManager remove + diagnostics
    p = SRC / "chemistry" / "SubstanceManager.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""    public static Optional<Substance> get(String id)
    {
        return Optional.ofNullable(BY_ID.get(id));
    }""", """    /** Ids deleted by a content pack; they resolve to a placeholder again. */
    private static final Set<String> DELETED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static Optional<Substance> get(String id)
    {
        return Optional.ofNullable(BY_ID.get(id));
    }

    /** Deletes a registered substance (content pack / disable list). */
    public static synchronized void remove(String id)
    {
        Substance removed = BY_ID.remove(id);
        if (removed != null) BY_FORMULA.remove(normalizeFormula(removed.formula()));
        if (id != null) DELETED.add(id);
    }""")
    t = t.replace("""        if (WARNED_UNKNOWN.add(id))
            ChemicalMod.LOGGER.warn("Unknown substance '{}' in a container - using a placeholder", id);""",
                  """        com.chemical.chemistry.MissingReferences.record(id);
        if (WARNED_UNKNOWN.add(id))
            ChemicalMod.LOGGER.warn("Unknown substance '{}' in a container - using a placeholder", id);""")
    t = t.replace("""        BY_ID.clear();""", """        BY_ID.clear();
        DELETED.clear();
        com.chemical.chemistry.MissingReferences.clear();""")
    p.write_text(t, encoding="utf-8")
    print("SubstanceManager supports remove + missing diagnostics")

    # ------------------------------------------------ ReactionRegistry remove
    p = SRC / "reaction" / "ReactionRegistry.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""    public static synchronized void register(Reaction r)
    {
        REACTIONS.put(r.id(), r);
        rebuildPriority();
    }""", """    public static synchronized void register(Reaction r)
    {
        REACTIONS.put(r.id(), r);
        rebuildPriority();
    }

    /** Deletes a registered reaction (content pack / disable list). */
    public static synchronized void remove(String id)
    {
        if (REACTIONS.remove(id) != null) rebuildPriority();
    }""")
    p.write_text(t, encoding="utf-8")
    print("ReactionRegistry supports remove")

    # ------------------------------------------------ ApparatusRegistry remove
    p = SRC / "apparatus" / "ApparatusRegistry.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""    public static Optional<ApparatusType> get(String id)""",
                  """    /** Deletes a registered apparatus (content pack / disable list). */
    public static synchronized void remove(String id)
    {
        TYPES.remove(id);
        com.chemical.apparatus.network.PortRegistry.rebuildFromApparatus();
    }

    public static Optional<ApparatusType> get(String id)""")
    p.write_text(t, encoding="utf-8")
    print("ApparatusRegistry supports remove")

    # ------------------------------------------------ ChemicalMod: apply pack + audit command
    p = SRC / "ChemicalMod.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""        com.chemical.chemistry.SafetyRegistry.loadBuiltin();""",
                  """        com.chemical.chemistry.SafetyRegistry.loadBuiltin();
        com.chemical.content.ContentPackLoader.loadAndApply();""")
    t = t.replace("""        LOGGER.info("Chemical data tables reloaded: {} substances, {} reactions",""",
                  """        com.chemical.content.ContentPackLoader.loadAndApply();
        LOGGER.info("Chemical data tables reloaded: {} substances, {} reactions",""")
    p.write_text(t, encoding="utf-8")
    print("ChemicalMod applies content pack after load/reload")

    # ------------------------------------------------ command: audit content
    p = SRC / "command" / "ChemicalCommands.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""                .then(Commands.literal("audit")""", """                .then(Commands.literal("audit")""") if False else t
    if "audit content" not in t:
        t = t.replace("""                .then(Commands.literal("debug")
                        .then(Commands.literal("reactor").executes(ctx -> debugReactor(ctx.getSource())))""",
                      """                .then(Commands.literal("audit")
                        .then(Commands.literal("content").executes(ctx -> auditContent(ctx.getSource()))))
                .then(Commands.literal("debug")
                        .then(Commands.literal("reactor").executes(ctx -> debugReactor(ctx.getSource())))""")
        t = t.replace("    private static int debugNetwork(CommandSourceStack source)",
                      """    private static int auditContent(CommandSourceStack source)
    {
        var problems = com.chemical.content.ReferenceValidator.validate();
        if (problems.isEmpty())
        {
            source.sendSuccess(() -> Component.literal("content audit: ok"), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal("content audit: " + problems.size() + " problem(s)"), false);
        for (String problem : problems)
            source.sendSuccess(() -> Component.literal("  " + problem), false);
        return 1;
    }

    private static int debugNetwork(CommandSourceStack source)""")
    p.write_text(t, encoding="utf-8")
    print("audit content command added")

    # ------------------------------------------------ panel: missing suffix
    p = SRC / "client" / "ReactorScreen.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace("""            Component name = substance.isEmpty() || substance.get().hasFlag("placeholder")
                    ? Component.literal(entry.getKey())
                    : Component.translatable("chemical.substance." + entry.getKey());""",
                  """            Component name = substance.isEmpty() || substance.get().hasFlag("placeholder")
                    ? Component.literal(entry.getKey() + " (missing)")
                    : Component.translatable("chemical.substance." + entry.getKey());""")
    p.write_text(t, encoding="utf-8")
    print("panel marks missing substances")

    # ------------------------------------------------ self-test
    p = SRC / "debug" / "NetworkSelfTest.java"
    t = p.read_text(encoding="utf-8")
    if "contentDeletion" not in t:
        t = t.replace("            networkDistillation();", "            networkDistillation();\n            contentDeletion();")
        t = t.replace("    private static void networkDistillation()", """    private static void contentDeletion()
    {
        // a content pack can delete a built-in id; lookups fall back, validator reports
        com.chemical.chemistry.SubstanceManager.remove("water");
        check("deleted substance is gone", com.chemical.chemistry.SubstanceManager.get("water").isEmpty());
        com.chemical.chemistry.SubstanceManager.getOrFallback("water");
        check("missing lookup is recorded",
                com.chemical.chemistry.MissingReferences.contains("water"));
        var problems = com.chemical.content.ReferenceValidator.validate();
        check("validator flags references to the deleted substance (" + problems.size() + ")",
                problems.stream().anyMatch(s -> s.contains("water")));

        // an old save / vessel holding the deleted id still ticks without crashing
        var vessel = new com.chemical.container.SimpleChemicalContainer(1000);
        vessel.insert("water", 100.0);
        var host = new StubHost(vessel, java.util.Set.of("REACTOR"));
        var engine = host.engine();
        for (int i = 0; i < 20; i++) engine.tick();
        check("vessel with a deleted substance keeps ticking", true);

        // reload restores the default content (and clears the manifest effect)
        com.chemical.ChemicalMod.reloadData();
        check("reload restores the deleted substance",
                com.chemical.chemistry.SubstanceManager.get("water").isPresent());
    }

    private static void networkDistillation()""")
        p.write_text(t, encoding="utf-8")
        print("content deletion self-test added")

    # ------------------------------------------------ docs schema note
    p = ROOT / "docs" / "SCHEMA.md"
    t = p.read_text(encoding="utf-8")
    if "content_pack.json" not in t:
        t += """

## 6. 内容包清单 `config/chemical/content_pack.json`

```json
{"disabled": ["water", "some_reaction"], "removed": ["some_apparatus"]}
```

内置 → 数据包 → config 依序加载，该清单最后应用，可删除/禁用一个内置 id（三种注册表都会尝试移除）。
被删物质在容器中仍保留 id+质量，查找回退为占位并记录到 `MissingReferences`；
`/chemistry audit content` 报告引用缺失，`/chemistry reload` 后重新应用清单。
"""
        p.write_text(t, encoding="utf-8")
        print("SCHEMA documents content_pack.json")


if __name__ == "__main__":
    main()
