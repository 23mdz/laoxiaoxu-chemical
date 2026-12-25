package com.chemical.content;

import com.chemical.api.Substance;
import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.apparatus.PortRegistry;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.ionic.IonicRegistry;
import com.chemical.core.species.impl.SpeciesExtras;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Rollback support for the content-pack loader (ADR-001 D4/P1b).
 *
 * <p>Two grains are provided:</p>
 * <ul>
 *   <li>{@link Deletions} snapshots exactly the entries a manifest's
 *       {@code disabled}/{@code removed} list is about to delete, so a failed
 *       apply restores the previous substance (with extras), reaction and
 *       apparatus values instead of leaving the deletion behind;</li>
 *   <li>{@link GlobalSnapshot} captures every global table the loader can
 *       touch, the runtime/registry views and the loader's own bookkeeping, so
 *       an in-place replacement or a hot reload with a shared data reloader can
 *       be rolled back to the pre-transaction state.</li>
 * </ul>
 *
 * <p>The snapshots are plain in-memory copies; the loader is the only writer
 * and commits on the calling (server/main) thread. Nothing here changes the
 * pack identity, schema, ids or persisted data.</p>
 */
final class ContentPackTransaction
{
    private ContentPackTransaction()
    {
    }

    // ------------------------------------------------------------------
    // manifest deletion lists
    // ------------------------------------------------------------------

    /** Previous values of every id a manifest asked to delete. */
    static final class Deletions
    {
        private record Previous(Substance substance, SpeciesExtras extras,
                                Reaction reaction, ApparatusType apparatus)
        {
        }

        private final Map<String, Previous> previous;

        private Deletions(Map<String, Previous> previous)
        {
            this.previous = previous;
        }

        /** Captures the current values before any deletion is performed. */
        static Deletions capture(Collection<String> ids)
        {
            Map<String, Previous> captured = new LinkedHashMap<>();
            if (ids != null)
            {
                for (String id : new LinkedHashSet<>(ids))
                {
                    if (id == null || id.isBlank() || captured.containsKey(id)) continue;
                    captured.put(id, new Previous(
                            SubstanceManager.get(id).orElse(null),
                            SubstanceManager.extras(id).orElse(null),
                            ReactionRegistry.get(id).orElse(null),
                            ApparatusRegistry.get(id).orElse(null)));
                }
            }
            return new Deletions(captured);
        }

        /** Applies the manifest deletions (substance, reaction, apparatus per id). */
        void remove()
        {
            for (String id : previous.keySet())
            {
                SubstanceManager.remove(id);
                ReactionRegistry.remove(id);
                ApparatusRegistry.remove(id);
            }
        }

        /** Restores the captured values exactly, including previous absence. */
        void restore()
        {
            boolean apparatus = false;
            for (Map.Entry<String, Previous> entry : previous.entrySet())
            {
                String id = entry.getKey();
                Previous value = entry.getValue();
                if (value.substance() != null)
                    SubstanceManager.register(value.substance(),
                            value.extras() == null ? SpeciesExtras.EMPTY : value.extras());
                else
                    SubstanceManager.remove(id);
                if (value.reaction() != null) ReactionRegistry.register(value.reaction());
                else ReactionRegistry.remove(id);
                if (value.apparatus() != null)
                {
                    ApparatusRegistry.register(value.apparatus());
                    apparatus = true;
                }
                else
                {
                    ApparatusRegistry.remove(id);
                }
            }
            if (apparatus) PortRegistry.rebuildFromApparatus();
        }

        /**
         * Restores a captured value only when the id is currently absent and
         * the replacing pack does not itself claim it (its deletion list or its
         * own substance/reaction ids). Content another pack registered in the
         * meantime is never overwritten, and an id the new version claims is
         * deliberately left free for it.
         */
        void restoreIfAbsentExcept(Set<String> skip)
        {
            boolean apparatus = false;
            for (Map.Entry<String, Previous> entry : previous.entrySet())
            {
                String id = entry.getKey();
                if (skip != null && skip.contains(id)) continue;
                Previous value = entry.getValue();
                if (value.substance() != null && SubstanceManager.get(id).isEmpty())
                    SubstanceManager.register(value.substance(),
                            value.extras() == null ? SpeciesExtras.EMPTY : value.extras());
                if (value.reaction() != null && ReactionRegistry.get(id).isEmpty())
                    ReactionRegistry.register(value.reaction());
                if (value.apparatus() != null && ApparatusRegistry.get(id).isEmpty())
                {
                    ApparatusRegistry.register(value.apparatus());
                    apparatus = true;
                }
            }
            if (apparatus) PortRegistry.rebuildFromApparatus();
        }
    }

    // ------------------------------------------------------------------
    // whole-table snapshot (replacement / hot reload)
    // ------------------------------------------------------------------

    /** Every global table plus the runtime/registry views and loader bookkeeping. */
    record GlobalSnapshot(SubstanceManager.Snapshot substances,
                          ReactionRegistry.Snapshot reactions,
                          ApparatusRegistry.Snapshot apparatus,
                          IonicRegistry.Snapshot ions,
                          ContentPackRuntime.Snapshot runtime,
                          ContentPackRegistry.Entry registry,
                          ContentPackLoader.LoaderSnapshot loader)
    {
    }

    /** Captures the complete content state; callers restore it on failure. */
    static GlobalSnapshot captureGlobal()
    {
        return new GlobalSnapshot(
                SubstanceManager.snapshot(),
                ReactionRegistry.snapshot(),
                ApparatusRegistry.snapshot(),
                IonicRegistry.snapshot(),
                ContentPackRuntime.snapshot(),
                ContentPackRegistry.entry(),
                ContentPackLoader.captureLoader());
    }

    /**
     * Restores the complete content state. The ionic catalog is restored before
     * the runtime so the runtime's pack overlay and its ionic revision agree
     * after the rollback.
     */
    static void restoreGlobal(GlobalSnapshot snapshot)
    {
        if (snapshot == null) return;
        SubstanceManager.restore(snapshot.substances());
        ReactionRegistry.restore(snapshot.reactions());
        ApparatusRegistry.restore(snapshot.apparatus());
        IonicRegistry.restore(snapshot.ions());
        ContentPackRuntime.restore(snapshot.runtime());
        ContentPackRegistry.restore(snapshot.registry());
        ContentPackLoader.restoreLoader(snapshot.loader());
    }

}
