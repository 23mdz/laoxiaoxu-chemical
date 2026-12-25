package com.chemical.content;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Core content ids that content packs may never disable or remove (P3a,
 * ADR-001 D2).
 *
 * <p>P3a deliberately protects only the runtime {@code water} id. The 60
 * element table, the official gameplay provider (the 207 non-water substances,
 * reactions and apparatus) and the remaining official content are still loaded
 * outside the content-pack control plane; moving them behind it is P3b and is
 * not implemented here. A manifest {@code disabled}/{@code removed} entry or a
 * control-plane guide disable that names a core id is ignored with a bounded
 * diagnostic, never treated as a deletion.</p>
 */
public final class CoreContent
{
    /** The historical runtime id of water; never namespaced or renamed. */
    public static final String WATER = "water";

    /**
     * Core runtime ids protected in P3a. This set is intentionally small: it is
     * the only core content whose loader-level deletion path exists today.
     */
    public static final Set<String> CORE_IDS = Set.of(WATER);

    private CoreContent()
    {
    }

    /** True when {@code id} is a protected core runtime id. */
    public static boolean isCore(String id)
    {
        return id != null && CORE_IDS.contains(id.trim());
    }

    /**
     * Splits one effective disabled/removed list into the ids that may still be
     * applied and the core ids that were protected from it. Order is preserved
     * and duplicates are removed.
     */
    public static Filtered filter(Collection<String> ids)
    {
        List<String> allowed = new ArrayList<>();
        List<String> protectedIds = new ArrayList<>();
        if (ids != null)
        {
            Set<String> seen = new LinkedHashSet<>();
            for (String id : ids)
            {
                if (id == null || id.isBlank()) continue;
                String normalized = id.trim();
                if (!seen.add(normalized)) continue;
                if (CORE_IDS.contains(normalized)) protectedIds.add(normalized);
                else allowed.add(normalized);
            }
        }
        return new Filtered(allowed, protectedIds);
    }

    /**
     * One bounded diagnostic line for protected ids. {@code context} describes
     * where the request came from (a manifest or the control plane).
     */
    public static String diagnostic(String context, Collection<String> protectedIds)
    {
        String where = context == null || context.isBlank() ? "disabled/removed list" : context;
        return "core id(s) " + protectedIds + " cannot be disabled or removed (" + where
                + "); protected request ignored";
    }

    /** Result of {@link #filter(Collection)}. */
    public record Filtered(List<String> ids, List<String> protectedIds)
    {
        public Filtered
        {
            ids = ids == null ? List.of() : List.copyOf(ids);
            protectedIds = protectedIds == null ? List.of() : List.copyOf(protectedIds);
        }
    }
}
