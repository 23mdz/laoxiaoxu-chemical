package com.chemical.content;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.chemistry.ElementRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.ReactionRegistry;

import java.util.Objects;

/**
 * P3b-0 read-only content availability query (ADR-001 section 4.1).
 *
 * <p>This is deliberately separate from the 208-entry public ownership
 * catalogue ({@code ChemicalApi.substances()}) and from pack identity: ownership
 * says who owns a definition, never whether it is loaded or enabled. Three
 * independent facts are reported:</p>
 * <ul>
 *   <li>{@link Status#present()} - the id is currently registered in the
 *       runtime table ({@code SubstanceManager}, {@code ReactionRegistry},
 *       {@code ApparatusRegistry} or {@code ElementRegistry});</li>
 *   <li>{@link Status#enabled()} - the control plane allows the owning source:
 *       core is always enabled, official content follows
 *       {@code disabled_packs: [chemical_official]}, and external pack content
 *       follows that pack's disable state;</li>
 *   <li>{@link Status#available()} - {@code present && enabled}.</li>
 * </ul>
 *
 * <p>Defaults are all enabled and (once loaded) present. P3b-5a wires
 * {@code disabled_packs: ["chemical_official"]} into the three active-view
 * filters, so with the official pack disabled the 207 non-water substances,
 * 147 reactions and 107 apparatus types are absent from the active view:
 * {@code present=false}, {@code enabled=false}, {@code available=false}.
 * {@code water}, the 60 elements, the 62 element-derived substance records,
 * external/replacement content and the apparatus registration shell stay
 * present. Ownership (208 authored ids, 207 official + water) is unchanged.
 * This query only reports state and never flips behaviour.</p>
 *
 * <p>P3b-2/P3b-3/P3b-4 note: {@link #present} is read from the runtime tables'
 * active view. The official-apparatus, official-reaction/sandbox and
 * official-substance filters report filtered ids as {@code present=false}
 * while {@code enabled} still follows the control plane. Their internal test
 * setters remain for focused boundary tests, but P3b-5a also installs those
 * same filters from the administrative control plane.</p>
 *
 * <p>P3b-5b adds the recipe, loot-table and world-generation entry gates in
 * {@link OfficialEntryGate}. Those entries follow the same control plane but
 * are not part of this query; P3 still needs the real dedicated-server/client
 * verification (P5).</p>
 *
 * <p>Like {@link ContentOwnership}, this type is not part of the stable
 * {@code com.chemical.api} 1.1.0 surface; exposing it there is an additive
 * MINOR change tracked for a later slice.</p>
 */
public final class ContentAvailability
{
    private ContentAvailability()
    {
    }

    /** Snapshot of one id's ownership, runtime presence and control-plane state. */
    public record Status(ContentOwnership.Kind kind,
                         String id,
                         ContentOwnership.Provider provider,
                         boolean present,
                         boolean enabled)
    {
        public Status
        {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(provider, "provider");
            id = id == null ? "" : id;
        }

        /** True only when the content is loaded and its source is enabled. */
        public boolean available()
        {
            return present && enabled;
        }
    }

    /** Full status of one id; blank or unknown ids are reported as unavailable. */
    public static Status status(ContentOwnership.Kind kind, String id)
    {
        Objects.requireNonNull(kind, "kind");
        String normalized = id == null ? "" : id.trim();
        if (normalized.isEmpty())
            return new Status(kind, "", ContentOwnership.Provider.EXTERNAL, false, false);
        ContentOwnership.Provider provider = ContentOwnership.provider(kind, normalized);
        boolean present = present(kind, normalized);
        boolean enabled = enabled(kind, normalized, provider);
        return new Status(kind, normalized, provider, present, enabled);
    }

    /** True when the id is currently registered in its runtime table. */
    public static boolean present(ContentOwnership.Kind kind, String id)
    {
        Objects.requireNonNull(kind, "kind");
        if (id == null || id.isBlank()) return false;
        String normalized = id.trim();
        return switch (kind)
        {
            case ELEMENT -> ElementRegistry.isKnown(normalized);
            case SUBSTANCE -> SubstanceManager.get(normalized).isPresent();
            case REACTION -> ReactionRegistry.get(normalized).isPresent();
            case APPARATUS -> ApparatusRegistry.get(normalized).isPresent();
        };
    }

    /**
     * True when the control plane allows the owning source (core always; official
     * follows {@code chemical_official}; external pack content follows its pack).
     */
    public static boolean enabled(ContentOwnership.Kind kind, String id)
    {
        Objects.requireNonNull(kind, "kind");
        if (id == null || id.isBlank()) return false;
        String normalized = id.trim();
        return enabled(kind, normalized, ContentOwnership.provider(kind, normalized));
    }

    /** True when the content is both loaded and enabled by the control plane. */
    public static boolean available(ContentOwnership.Kind kind, String id)
    {
        return present(kind, id) && enabled(kind, id);
    }

    private static boolean enabled(ContentOwnership.Kind kind, String id,
                                   ContentOwnership.Provider provider)
    {
        return switch (provider)
        {
            case CORE -> true;
            case OFFICIAL -> !ContentPackRuntime.controlPlane()
                    .isPackDisabled(PackIdentity.BASE_OFFICIAL_ID);
            case EXTERNAL ->
            {
                String pack = ContentOwnership.activePackOwner(kind, id);
                yield pack == null
                        || !ContentPackRuntime.controlPlane().isPackDisabled(pack);
            }
        };
    }
}
