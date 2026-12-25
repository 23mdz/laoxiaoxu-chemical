package com.chemical.content;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Result of one content-pack load/apply attempt.
 *
 * <p>A report is successful only when the pack was fully validated and every
 * declared entry was registered. On failure the report lists the bounded error
 * list and the global registries stay untouched (the loader is atomic). Every
 * list is capped at {@link #MAX_REPORT_ENTRIES} entries; {@link #truncated()}
 * says whether anything was cut off, while {@link #loadedCounts()} always keeps
 * the true counts.</p>
 */
public final class ContentPackLoadReport
{
    /** Hard cap for every id/warning/error list in a report. */
    public static final int MAX_REPORT_ENTRIES = 64;

    public static final String SUBSTANCES = ContentPackManifest.SUBSTANCES;
    public static final String FUNCTIONAL_GROUPS = ContentPackManifest.FUNCTIONAL_GROUPS;
    public static final String REACTION_TEMPLATES = ContentPackManifest.REACTION_TEMPLATES;
    public static final String REACTIONS = ContentPackManifest.REACTIONS;
    public static final String ROUTES = ContentPackManifest.ROUTES;
    /** Schema 3 kind: validated ion-level reactions (no runtime registry yet). */
    public static final String IONIC_REACTIONS = ContentPackManifest.IONIC_REACTIONS;
    /** Schema 3 kind: validated ionic descriptors (no runtime registry yet). */
    public static final String ELECTROLYTES = ContentPackManifest.ELECTROLYTES;
    /** Schema 3 kind: validated acid/base equilibria (no runtime registry yet). */
    public static final String EQUILIBRIA = ContentPackManifest.EQUILIBRIA;
    /** Schema 3 kind: validated capability sandbox templates (no runtime registry yet). */
    public static final String SANDBOX_TEMPLATES = ContentPackManifest.SANDBOX_TEMPLATES;
    /** Schema 3 kind: validated sandbox template chains (no runtime registry yet). */
    public static final String CHAINS = ContentPackManifest.CHAINS;
    /** Schema 4 kind: read-only player guides installed in the runtime registry. */
    public static final String GUIDES = ContentPackManifest.GUIDES;

    private final String packId;
    private final PackIdentity identity;
    private final int schemaVersion;
    private final boolean success;
    private final List<String> appliedSubstanceIds;
    private final List<String> appliedReactionIds;
    private final List<String> removedIds;
    private final Map<String, Integer> loadedCounts;
    private final List<String> warnings;
    private final List<String> errors;
    private final boolean truncated;

    private ContentPackLoadReport(String packId, PackIdentity identity, int schemaVersion,
                                  boolean success,
                                  List<String> appliedSubstanceIds, List<String> appliedReactionIds,
                                  List<String> removedIds, Map<String, Integer> loadedCounts,
                                  List<String> warnings, List<String> errors, boolean truncated)
    {
        this.identity = identity;
        this.packId = identity == null ? packId : identity.packId();
        this.schemaVersion = schemaVersion;
        this.success = success;
        this.appliedSubstanceIds = appliedSubstanceIds;
        this.appliedReactionIds = appliedReactionIds;
        this.removedIds = removedIds;
        this.loadedCounts = loadedCounts;
        this.warnings = warnings;
        this.errors = errors;
        this.truncated = truncated;
    }

    public static Builder builder(String packId)
    {
        return new Builder(packId);
    }

    public static ContentPackLoadReport failure(String packId, String... problems)
    {
        Builder builder = new Builder(packId);
        if (problems != null) for (String problem : problems) builder.error(problem);
        return builder.build();
    }

    /** True when the pack was applied without errors. */
    public boolean success()
    {
        return success;
    }

    /** True when at least one error was reported. */
    public boolean hasErrors()
    {
        return !errors.isEmpty();
    }

    public String packId()
    {
        return packId;
    }

    /**
     * Resolved pack identity of a single-pack report; {@code null} for the
     * aggregate startup report and for failures before a manifest/identity was
     * resolved.
     */
    public PackIdentity identity()
    {
        return identity;
    }

    /**
     * Resolved version text (legacy packs use {@code "0.0.0"}); empty when the
     * report has no resolved identity.
     */
    public String version()
    {
        return identity == null ? "" : identity.versionText();
    }

    /** True when the pack identity was derived because the manifest declared none. */
    public boolean legacyIdentity()
    {
        return identity != null && identity.legacyIdentity();
    }

    /** Source of a resolved identity; {@code null} when no identity was resolved. */
    public PackIdentity.Source source()
    {
        return identity == null ? null : identity.source();
    }

    public int schemaVersion()
    {
        return schemaVersion;
    }

    /** Ids of the substances this pack registered (bounded list). */
    public List<String> appliedSubstanceIds()
    {
        return appliedSubstanceIds;
    }

    /** Ids of the reactions this pack registered (bounded list). */
    public List<String> appliedReactionIds()
    {
        return appliedReactionIds;
    }

    /** Ids the manifest asked to delete (bounded list). */
    public List<String> removedIds()
    {
        return removedIds;
    }

    /** Loaded entry counts per kind; never truncated. */
    public Map<String, Integer> loadedCounts()
    {
        return loadedCounts;
    }

    public int loadedCount(String kind)
    {
        return loadedCounts.getOrDefault(kind, 0);
    }

    /** Non-fatal notes (bounded list). */
    public List<String> warnings()
    {
        return warnings;
    }

    /** Validation/registration errors (bounded list). */
    public List<String> errors()
    {
        return errors;
    }

    /** True when any report list was cut down to {@link #MAX_REPORT_ENTRIES}. */
    public boolean truncated()
    {
        return truncated;
    }

    public String summary()
    {
        StringBuilder text = new StringBuilder();
        text.append(success ? "applied" : "failed")
                .append(" pack '").append(packId).append('\'');
        if (schemaVersion > 0) text.append(" (schema ").append(schemaVersion).append(')');
        text.append(": ").append(loadedCount(SUBSTANCES)).append(" substance(s), ")
                .append(loadedCount(FUNCTIONAL_GROUPS)).append(" pattern(s), ")
                .append(loadedCount(REACTION_TEMPLATES)).append(" template(s), ")
                .append(loadedCount(REACTIONS)).append(" reaction(s), ")
                .append(loadedCount(ROUTES)).append(" route(s)");
        int v3 = loadedCount(IONIC_REACTIONS) + loadedCount(ELECTROLYTES) + loadedCount(EQUILIBRIA)
                + loadedCount(SANDBOX_TEMPLATES) + loadedCount(CHAINS);
        if (v3 > 0)
            text.append(", ").append(loadedCount(IONIC_REACTIONS)).append(" ionic reaction(s), ")
                    .append(loadedCount(ELECTROLYTES)).append(" electrolyte(s), ")
                    .append(loadedCount(EQUILIBRIA)).append(" equilibrium(s), ")
                    .append(loadedCount(SANDBOX_TEMPLATES)).append(" sandbox template(s), ")
                    .append(loadedCount(CHAINS)).append(" chain(s)");
        int guides = loadedCount(GUIDES);
        if (guides > 0)
            text.append(", ").append(guides).append(" guide(s)");
        if (!removedIds.isEmpty()) text.append(", ").append(removedIds.size()).append(" removed");
        if (!errors.isEmpty())
        {
            text.append(" - ").append(errors.size()).append(" error(s): ")
                    .append(String.join("; ", errors));
            if (truncated) text.append(" (truncated)");
        }
        return text.toString();
    }

    /** Mutable builder; used for single packs and for the aggregated runtime report. */
    public static final class Builder
    {
        private final String packId;
        private PackIdentity identity;
        private int schemaVersion;
        private boolean success = true;
        private final Set<String> appliedSubstanceIds = new LinkedHashSet<>();
        private final Set<String> appliedReactionIds = new LinkedHashSet<>();
        private final Set<String> removedIds = new LinkedHashSet<>();
        private final Map<String, Integer> loadedCounts = new LinkedHashMap<>();
        private final List<String> warnings = new ArrayList<>();
        private final List<String> errors = new ArrayList<>();

        private Builder(String packId)
        {
            this.packId = packId == null || packId.isBlank() ? "<unnamed>" : packId;
        }

        public Builder schemaVersion(int value)
        {
            this.schemaVersion = value;
            return this;
        }

        /** Attaches the resolved identity (its pack id becomes the report pack id). */
        public Builder identity(PackIdentity value)
        {
            this.identity = value;
            return this;
        }

        public Builder success(boolean value)
        {
            this.success = value;
            return this;
        }

        public Builder appliedSubstance(String id)
        {
            if (id != null && !id.isBlank()) appliedSubstanceIds.add(id);
            return this;
        }

        public Builder appliedReaction(String id)
        {
            if (id != null && !id.isBlank()) appliedReactionIds.add(id);
            return this;
        }

        public Builder removed(String id)
        {
            if (id != null && !id.isBlank()) removedIds.add(id);
            return this;
        }

        public Builder count(String kind, int count)
        {
            if (kind == null || kind.isBlank() || count < 0) return this;
            loadedCounts.merge(kind, count, Integer::sum);
            return this;
        }

        public Builder warning(String message)
        {
            if (message != null && !message.isBlank()) warnings.add(message);
            return this;
        }

        public Builder error(String message)
        {
            if (message != null && !message.isBlank())
            {
                errors.add(message);
                success = false;
            }
            return this;
        }

        /** Absorbs another report (used for the aggregated game-startup report). */
        public Builder merge(ContentPackLoadReport other)
        {
            if (other == null) return this;
            if (!other.success()) success = false;
            other.appliedSubstanceIds().forEach(appliedSubstanceIds::add);
            other.appliedReactionIds().forEach(appliedReactionIds::add);
            other.removedIds().forEach(removedIds::add);
            for (Map.Entry<String, Integer> entry : other.loadedCounts().entrySet())
                loadedCounts.merge(entry.getKey(), entry.getValue(), Integer::sum);
            warnings.addAll(other.warnings());
            errors.addAll(other.errors());
            return this;
        }

        public boolean hasErrors()
        {
            return !errors.isEmpty();
        }

        public ContentPackLoadReport build()
        {
            boolean truncated = false;
            List<String> appliedSubstances = bounded(appliedSubstanceIds);
            truncated |= appliedSubstanceIds.size() > MAX_REPORT_ENTRIES;
            List<String> appliedReactions = bounded(appliedReactionIds);
            truncated |= appliedReactionIds.size() > MAX_REPORT_ENTRIES;
            List<String> removed = bounded(removedIds);
            truncated |= removedIds.size() > MAX_REPORT_ENTRIES;
            List<String> warningList = bounded(warnings);
            truncated |= warnings.size() > MAX_REPORT_ENTRIES;
            List<String> errorList = bounded(errors);
            truncated |= errors.size() > MAX_REPORT_ENTRIES;
            return new ContentPackLoadReport(packId, identity, schemaVersion,
                    success && errorList.isEmpty(),
                    appliedSubstances, appliedReactions, removed,
                    Collections.unmodifiableMap(new LinkedHashMap<>(loadedCounts)),
                    warningList, errorList, truncated);
        }

        private static List<String> bounded(java.util.Collection<String> values)
        {
            List<String> out = new ArrayList<>(Math.min(values.size(), MAX_REPORT_ENTRIES));
            for (String value : values)
            {
                if (out.size() >= MAX_REPORT_ENTRIES) break;
                out.add(value);
            }
            return List.copyOf(out);
        }
    }
}
