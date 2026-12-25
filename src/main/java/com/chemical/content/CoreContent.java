package com.chemical.content;

import com.chemical.chemistry.ElementRegistry;
import com.chemical.chemistry.SubstanceLayersRegistry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Core content ids that content packs may never disable or remove (P3a,
 * ADR-001 D2).
 *
 * <p>Since P3b-1 the core set covers {@code water}, the 60 element symbols and
 * every element-derived runtime substance ({@code element_*} placeholders plus
 * the explicit element profiles). The official gameplay provider (the 207
 * non-water substances, reactions and apparatus) still loads outside the
 * content-pack control plane; moving it behind the control plane is P3b-2 and
 * is not implemented here. A manifest {@code disabled}/{@code removed} entry or
 * a control-plane guide disable that names a core id is ignored with a bounded
 * diagnostic, never treated as a deletion.</p>
 */
public final class CoreContent
{
    /** The historical runtime id of water; never namespaced or renamed. */
    public static final String WATER = "water";

    /**
     * Core runtime ids protected since P3b-1: {@code water}, the 60 element
     * symbols and the 62 element-derived substance ids (58 generated
     * {@code element_<symbol>} records and 4 explicit profile records). The set
     * is built from the loaded element tables, which are fixed core data and
     * never come from a content pack.
     */
    public static final Set<String> CORE_IDS = buildCoreIds();

    private CoreContent()
    {
    }

    private static Set<String> buildCoreIds()
    {
        Set<String> ids = new LinkedHashSet<>();
        ids.add(WATER);
        try
        {
            ids.addAll(ElementRegistry.symbols());
        }
        catch (RuntimeException | LinkageError ignored)
        {
            // The element table is bundled data; a broken load must not make
            // the class unusable, water stays protected.
        }
        try
        {
            ids.addAll(SubstanceLayersRegistry.substances().keySet());
        }
        catch (RuntimeException | LinkageError ignored)
        {
            // Same tolerance for the element-derived substance table.
        }
        return Set.copyOf(ids);
    }

    /** True when {@code id} is a protected core runtime id. */
    public static boolean isCore(String id)
    {
        if (id == null) return false;
        String normalized = id.trim();
        if (normalized.isEmpty()) return false;
        if (CORE_IDS.contains(normalized)) return true;
        // Element tables are core and cannot be replaced by a pack, but tests
        // (and a future data-pack integration) may load a different table after
        // this class was first touched. Check the live tables as well.
        try
        {
            if (ElementRegistry.symbols().contains(normalized)) return true;
        }
        catch (RuntimeException | LinkageError ignored)
        {
        }
        try
        {
            if (SubstanceLayersRegistry.find(normalized).isPresent()) return true;
        }
        catch (RuntimeException | LinkageError ignored)
        {
        }
        return false;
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
                if (isCore(normalized)) protectedIds.add(normalized);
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
