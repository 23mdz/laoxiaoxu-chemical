package com.chemical.core.multiblock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Immutable snapshot of the loaded multiblock patterns plus a load report.
 *
 * <p>The registry is a pure in-memory model: the Forge reload listener feeds it
 * the raw JSON strings read from the server {@code ResourceManager}. Every
 * {@link #apply(Map, Predicate)} atomically replaces the snapshot and increments
 * the revision (monotonic). A pattern whose new definition fails to parse keeps
 * its last-known-good definition and reports {@code PATTERN_STALE}; a pattern
 * removed from the resources is dropped (controllers referencing it turn
 * {@code BROKEN} on their next check).</p>
 */
public final class MultiblockPatternRegistry
{
    /** One immutable snapshot. Revision 0 is the empty initial snapshot. */
    public record Snapshot(Map<String, MultiblockPattern> patterns,
                           List<MultiblockDiagnostic> diagnostics, long revision)
    {
        public Snapshot
        {
            patterns = Collections.unmodifiableMap(new LinkedHashMap<>(patterns == null ? Map.of() : patterns));
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        }

        public Optional<MultiblockPattern> find(String id)
        {
            return id == null ? Optional.empty() : Optional.ofNullable(patterns.get(id));
        }

        /** Patterns sorted by id (stable display / selection order). */
        public List<MultiblockPattern> sorted()
        {
            List<MultiblockPattern> list = new ArrayList<>(patterns.values());
            list.sort(Comparator.comparing(MultiblockPattern::id));
            return List.copyOf(list);
        }

        public List<MultiblockPattern> forController(String controllerId)
        {
            List<MultiblockPattern> result = new ArrayList<>();
            for (MultiblockPattern pattern : sorted())
                if (controllerId != null && controllerId.equals(pattern.controller())) result.add(pattern);
            return List.copyOf(result);
        }

        public List<MultiblockDiagnostic> errors()
        {
            return diagnostics.stream().filter(MultiblockDiagnostic::isError).toList();
        }
    }

    private volatile Snapshot snapshot = new Snapshot(Map.of(), List.of(), 0);

    public Snapshot snapshot()
    {
        return snapshot;
    }

    public long revision()
    {
        return snapshot.revision();
    }

    public Optional<MultiblockPattern> find(String id)
    {
        return snapshot.find(id);
    }

    /**
     * Atomically applies a full set of resource definitions.
     *
     * @param sources     pattern id → raw JSON (e.g. built-in jar resources)
     * @param knownBlocks block-id lookup used for {@code UNKNOWN_BLOCK} warnings;
     *                    pass a predicate returning true to skip the check
     */
    public synchronized Snapshot apply(Map<String, String> sources,
                                       Predicate<String> knownBlocks)
    {
        Snapshot previous = this.snapshot;
        Map<String, String> input = new TreeMap<>();
        if (sources != null) input.putAll(sources);
        Map<String, MultiblockPattern> patterns = new LinkedHashMap<>();
        List<MultiblockDiagnostic> diagnostics = new ArrayList<>();
        Predicate<String> known = knownBlocks == null ? id -> true : knownBlocks;

        for (Map.Entry<String, String> entry : input.entrySet())
        {
            String id = entry.getKey();
            MultiblockPatternJson.ParseResult parsed = MultiblockPatternJson.parse(entry.getValue(), id);
            if (parsed.ok())
            {
                MultiblockPattern pattern = parsed.pattern();
                patterns.put(id, pattern);
                diagnostics.addAll(MultiblockPatternJson.unknownBlocks(pattern, known));
            }
            else
            {
                diagnostics.addAll(parsed.diagnostics());
                MultiblockPattern stale = previous.patterns().get(id);
                if (stale != null)
                {
                    patterns.put(id, stale);
                    diagnostics.add(MultiblockDiagnostic.warning("PATTERN_STALE",
                            "pattern " + id + " failed to reload (" + parsed.diagnostics().get(0).code()
                                    + "); keeping the last-known-good definition"));
                }
            }
        }
        // ids absent from the new resources are deleted (design: removal is a delete)
        long revision = previous.revision() + 1;
        Snapshot next = new Snapshot(patterns, diagnostics, revision);
        this.snapshot = next;
        return next;
    }

    /** Convenience overload with the unknown-block check disabled. */
    public synchronized Snapshot apply(Map<String, String> sources)
    {
        return apply(sources, id -> true);
    }

    /** Test / reload helper: drop every pattern and bump the revision. */
    public synchronized Snapshot clear()
    {
        return apply(Map.of());
    }
}
