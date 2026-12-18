package com.chemical.apparatus.multiblock;

import com.chemical.ChemicalMod;
import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockPatternJson;
import com.chemical.core.multiblock.MultiblockPatternRegistry;
import net.minecraft.resources.ResourceLocation;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Server-side snapshot entry point for multiblock patterns (V9-a).
 *
 * <p>Only {@link MultiblockReloadListener} writes here, on the server resource
 * reload; block entities and commands read the volatile snapshot. The revision
 * is monotonic, so a controller detects a {@code /reload} by comparing it with
 * the revision it last saw. Resource ids are converted to strings at this
 * boundary because the rule/registry core is Minecraft-free.</p>
 */
public final class MultiblockPatterns
{
    public static final ResourceLocation CONTROLLER_ID = new ResourceLocation(MultiblockPatternJson.CONTROLLER_ID);

    private static final MultiblockPatternRegistry REGISTRY = new MultiblockPatternRegistry();

    private MultiblockPatterns()
    {
    }

    public static MultiblockPatternRegistry.Snapshot snapshot()
    {
        return REGISTRY.snapshot();
    }

    public static long revision()
    {
        return REGISTRY.revision();
    }

    public static Optional<MultiblockPattern> pattern(ResourceLocation id)
    {
        return id == null ? Optional.empty() : REGISTRY.find(id.toString());
    }

    /** All patterns targeting the v1 multiblock controller, sorted by id. */
    public static List<MultiblockPattern> patternsForController()
    {
        return REGISTRY.snapshot().forController(CONTROLLER_ID.toString());
    }

    /** First pattern for the controller (id order), or null when none loaded. */
    public static MultiblockPattern defaultPattern()
    {
        List<MultiblockPattern> patterns = patternsForController();
        return patterns.isEmpty() ? null : patterns.get(0);
    }

    /**
     * Applies a full reload (called by the reload listener and by tests).
     *
     * @param knownBlocks block-id lookup for {@code UNKNOWN_BLOCK} warnings
     */
    public static MultiblockPatternRegistry.Snapshot apply(Map<ResourceLocation, String> sources,
                                                           Predicate<ResourceLocation> knownBlocks)
    {
        Map<String, String> byId = new TreeMap<>();
        if (sources != null) sources.forEach((id, json) -> byId.put(id.toString(), json));
        Predicate<String> known = id ->
        {
            ResourceLocation parsed = ResourceLocation.tryParse(id);
            return parsed != null && knownBlocks != null && knownBlocks.test(parsed);
        };
        MultiblockPatternRegistry.Snapshot snapshot = REGISTRY.apply(byId, known);
        logSnapshot(snapshot);
        return snapshot;
    }

    public static MultiblockPatternRegistry.Snapshot apply(Map<ResourceLocation, String> sources)
    {
        return apply(sources, id -> true);
    }

    private static void logSnapshot(MultiblockPatternRegistry.Snapshot snapshot)
    {
        if (ChemicalMod.LOGGER == null) return;
        int errors = 0;
        int warnings = 0;
        for (MultiblockDiagnostic diagnostic : snapshot.diagnostics())
        {
            if (diagnostic.isError())
            {
                errors++;
                ChemicalMod.LOGGER.warn("multiblock pattern error [{}]: {}", diagnostic.code(), diagnostic.message());
            }
            else
            {
                warnings++;
                ChemicalMod.LOGGER.warn("multiblock pattern warning [{}]: {}", diagnostic.code(), diagnostic.message());
            }
        }
        ChemicalMod.LOGGER.info("multiblock patterns: {} loaded, {} error(s), {} warning(s), revision {}",
                snapshot.patterns().size(), errors, warnings, snapshot.revision());
    }
}
