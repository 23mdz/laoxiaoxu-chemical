package com.chemical.reaction;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Registry of reaction operations. {@code op} values in reaction JSON resolve
 * here; {@code none} is the built-in stoichiometric path and is not registered.
 */
public final class OperationRegistry
{
    private static final Map<String, ReactionOperation> OPERATIONS = new LinkedHashMap<>();

    static
    {
        register("filter", (engine, reaction) -> engine.runFiltration());
        register("extract", (engine, reaction) -> engine.runExtraction());
        register("distill", (engine, reaction) -> engine.runDistillation());
        register("recrystallize", (engine, reaction) -> engine.runRecrystallisation());
        register("dissolve", (engine, reaction) -> engine.runDissolution());
        register("cool_crystallize", (engine, reaction) -> engine.runCoolingCrystallisation());
        register("refine", (engine, reaction) -> engine.runRefining());
    }

    private OperationRegistry()
    {
    }

    public static void register(String id, ReactionOperation operation)
    {
        if (id == null || operation == null) return;
        String key = id.toLowerCase(Locale.ROOT);
        // keep the first registration for built-ins so a data pack cannot silently replace them
        OPERATIONS.putIfAbsent(key, operation);
    }

    public static ReactionOperation get(String id)
    {
        return id == null ? null : OPERATIONS.get(id.toLowerCase(Locale.ROOT));
    }

    public static Set<String> known()
    {
        return Set.copyOf(OPERATIONS.keySet());
    }
}
