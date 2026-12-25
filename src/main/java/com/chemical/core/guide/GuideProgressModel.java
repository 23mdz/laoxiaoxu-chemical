package com.chemical.core.guide;

import com.chemical.core.save.SaveData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Pure in-memory model of one player's guide progress plus its save encoding
 * (ADR-001 D6, §8.2/§8.5).
 *
 * <p>The class contains no Minecraft types. The game loads it from the player's
 * persistent NBT through a {@link SaveData} adapter and the migration registry
 * ({@link GuideProgressCodec}); unit tests use {@link com.chemical.core.save.MapSaveData}.
 * Every operation that mutates the model enforces the P2b bounds: at most
 * {@link #MAX_ENTRIES} entries, pages in {@code [0, pageCount)}, bounded ids
 * and a strictly validated action. The server never trusts client flags: the
 * action decides which fields change.</p>
 *
 * <p>Write algorithm (ADR-001 §8.5):</p>
 * <ol>
 *   <li>an op id equal to the entry's {@code last_op_id} is an idempotent retry
 *       returning the current entry without writing;</li>
 *   <li>{@code base_revision == revision} accepts the page/flags, increments
 *       the revision only when state really changed and records the op id;</li>
 *   <li>{@code base_revision != revision} is a conflict: {@code last_page} is
 *       not applied, {@code completed}/{@code skipped} use monotonic OR and
 *       the current server entry is returned. The op id is not recorded, so a
 *       retry still reports the conflict;</li>
 *   <li>an explicit {@link GuideAction#RESET} on a current base clears page and
 *       flags; a reset on a stale base never clears newer state.</li>
 * </ol>
 */
public final class GuideProgressModel
{
    /** Maximum progress entries per player (ADR-001 §8.2 bound). */
    public static final int MAX_ENTRIES = 256;
    /** Maximum guide pages; matches {@code ContentPackGuide.MAX_PAGES}. */
    public static final int MAX_PAGE = 128;

    public static final String ENTRIES = "entries";
    public static final String LEGACY_IMPORT_DONE = "legacy_import_done";
    public static final String PACK_ID = "pack_id";
    public static final String GUIDE_ID = "guide_id";
    public static final String GUIDE_VERSION = "guide_version";
    public static final String REVISION = "revision";
    public static final String LAST_PAGE = "last_page";
    public static final String COMPLETED = "completed";
    public static final String SKIPPED = "skipped";
    public static final String LAST_OP_ID = "last_op_id";

    /** One authorized legacy-local entry candidate (already page-checked). */
    public record LegacyEntry(GuideProgressKey key, int lastPage, boolean completed, boolean skipped)
    {
        public LegacyEntry
        {
            if (key == null) throw new IllegalArgumentException("legacy entry key is required");
            if (lastPage < 0) throw new IllegalArgumentException("legacy last_page must be >= 0");
        }
    }

    /** Result of one update. {@code changed} is true when the model must be saved. */
    public record ApplyResult(GuideAckStatus status, GuideProgressEntry entry, boolean changed)
    {
    }

    /** Result of one legacy import batch. */
    public record ImportResult(int imported, int skipped, boolean changed, boolean alreadyDone)
    {
    }

    private final Map<GuideProgressKey, GuideProgressEntry> entries = new LinkedHashMap<>();
    private boolean legacyImportDone;
    private boolean readOnly;

    public synchronized boolean isReadOnly()
    {
        return readOnly;
    }

    /** Marks the model read-only (migration failure, future version, corrupt data). */
    public synchronized void markReadOnly()
    {
        readOnly = true;
    }

    public synchronized GuideProgressEntry entry(GuideProgressKey key)
    {
        if (key == null) return GuideProgressEntry.EMPTY;
        return entries.getOrDefault(key, GuideProgressEntry.EMPTY);
    }

    public synchronized int size()
    {
        return entries.size();
    }

    public synchronized boolean legacyImportDone()
    {
        return legacyImportDone;
    }

    /** Unmodifiable snapshot of the stored entries in insertion order. */
    public synchronized Map<GuideProgressKey, GuideProgressEntry> entries()
    {
        return Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    /**
     * Applies one player update after the caller has authorized the key and
     * supplied the server-side page count.
     */
    public synchronized ApplyResult apply(GuideProgressKey key, int pageCount, int baseRevision,
                                         String opId, GuideAction action, int lastPage,
                                         boolean completed, boolean skipped)
    {
        if (readOnly || key == null || action == null || !GuideProgressKey.isValidOpId(opId)
                || baseRevision < 0 || pageCount < 1 || pageCount > MAX_PAGE
                || lastPage < 0 || lastPage >= pageCount)
            return new ApplyResult(GuideAckStatus.INVALID, GuideProgressEntry.EMPTY, false);

        GuideProgressEntry current = entries.getOrDefault(key, GuideProgressEntry.EMPTY);

        // 1. idempotent retry: the same op id never applies twice
        if (!current.lastOpId().isEmpty() && current.lastOpId().equals(opId))
            return new ApplyResult(GuideAckStatus.OK, current, false);

        if (!validAction(action, pageCount, lastPage, completed, skipped))
            return new ApplyResult(GuideAckStatus.INVALID, current, false);

        boolean absent = !entries.containsKey(key);
        if (absent && entries.size() >= MAX_ENTRIES)
            return new ApplyResult(GuideAckStatus.INVALID, GuideProgressEntry.EMPTY, false);

        // 2/3. stale base: merge flags monotonically, never apply the page
        if (baseRevision != current.revision())
        {
            boolean nextCompleted = current.completed() || action == GuideAction.COMPLETE;
            boolean nextSkipped = current.skipped() || action == GuideAction.SKIP;
            boolean flagsChanged = nextCompleted != current.completed()
                    || nextSkipped != current.skipped();
            if (!flagsChanged)
                return new ApplyResult(GuideAckStatus.CONFLICT, current, false);
            if (current.revision() == Integer.MAX_VALUE)
                return new ApplyResult(GuideAckStatus.INVALID, current, false);
            GuideProgressEntry merged = new GuideProgressEntry(
                    current.revision() + 1, current.lastPage(), nextCompleted, nextSkipped,
                    current.lastOpId());
            entries.put(key, merged);
            return new ApplyResult(GuideAckStatus.CONFLICT, merged, true);
        }

        // 4. current base: the action decides the new state
        int nextLastPage = current.lastPage();
        boolean nextCompleted = current.completed();
        boolean nextSkipped = current.skipped();
        switch (action)
        {
            case PAGE -> nextLastPage = lastPage;
            case COMPLETE ->
            {
                nextLastPage = lastPage;
                nextCompleted = true;
            }
            case SKIP ->
            {
                nextLastPage = lastPage;
                nextSkipped = true;
            }
            case RESET ->
            {
                nextLastPage = 0;
                nextCompleted = false;
                nextSkipped = false;
            }
        }
        boolean stateChanged = nextLastPage != current.lastPage()
                || nextCompleted != current.completed()
                || nextSkipped != current.skipped();
        if (stateChanged && current.revision() == Integer.MAX_VALUE)
            return new ApplyResult(GuideAckStatus.INVALID, current, false);
        int revision = stateChanged ? current.revision() + 1 : current.revision();
        GuideProgressEntry updated = new GuideProgressEntry(
                revision, nextLastPage, nextCompleted, nextSkipped, opId);
        entries.put(key, updated);
        return new ApplyResult(GuideAckStatus.OK, updated, true);
    }

    /**
     * One-time import of legacy local progress. Existing server entries are
     * never overwritten and a second non-empty batch is refused. The caller
     * must have authorized each key and validated its page range.
     */
    public synchronized ImportResult importLegacy(List<LegacyEntry> candidates)
    {
        if (candidates == null || candidates.isEmpty())
            return new ImportResult(0, 0, false, legacyImportDone);
        if (readOnly)
            return new ImportResult(0, candidates.size(), false, legacyImportDone);
        if (legacyImportDone)
            return new ImportResult(0, candidates.size(), false, true);

        int imported = 0;
        int skipped = 0;
        for (LegacyEntry candidate : candidates)
        {
            if (candidate == null)
            {
                skipped++;
                continue;
            }
            if (entries.containsKey(candidate.key()))
            {
                skipped++;
                continue;
            }
            if (entries.size() >= MAX_ENTRIES)
            {
                skipped++;
                continue;
            }
            if (candidate.lastPage() == 0 && !candidate.completed() && !candidate.skipped())
            {
                // nothing worth importing; the guide starts at its default state
                skipped++;
                continue;
            }
            entries.put(candidate.key(), new GuideProgressEntry(
                    1, candidate.lastPage(), candidate.completed(), candidate.skipped(), ""));
            imported++;
        }
        legacyImportDone = true;
        return new ImportResult(imported, skipped, true, false);
    }

    // ---------------------------------------------------------------- save view

    /**
     * Reads a migrated (current-version) compound into this model. The target
     * state is left untouched and {@code false} is returned for any structural
     * or range violation; callers then keep the original tag read-only.
     */
    public synchronized boolean readFrom(SaveData data)
    {
        if (data == null) return false;
        int version = data.getInt(com.chemical.core.save.SaveSchema.VERSION_KEY, -1);
        if (version != GuideProgressCodec.DATA_VERSION) return false;

        List<SaveData> rawEntries = data.getCompoundList(ENTRIES);
        if (rawEntries.size() > MAX_ENTRIES) return false;
        Map<GuideProgressKey, GuideProgressEntry> parsed = new LinkedHashMap<>();
        for (SaveData raw : rawEntries)
        {
            if (raw == null || !raw.has(PACK_ID) || !raw.has(GUIDE_ID) || !raw.has(GUIDE_VERSION))
                return false;
            GuideProgressKey key;
            GuideProgressEntry entry;
            try
            {
                key = new GuideProgressKey(raw.getString(PACK_ID, ""), raw.getString(GUIDE_ID, ""),
                        raw.getInt(GUIDE_VERSION, 0));
                int lastPage = raw.getInt(LAST_PAGE, 0);
                if (lastPage < 0 || lastPage >= MAX_PAGE) return false;
                entry = new GuideProgressEntry(raw.getInt(REVISION, 0), lastPage,
                        raw.getBoolean(COMPLETED, false), raw.getBoolean(SKIPPED, false),
                        raw.getString(LAST_OP_ID, ""));
            }
            catch (IllegalArgumentException e)
            {
                return false;
            }
            if (parsed.containsKey(key)) return false;
            parsed.put(key, entry);
        }
        boolean importDone = data.getBoolean(LEGACY_IMPORT_DONE, false);
        entries.clear();
        entries.putAll(parsed);
        legacyImportDone = importDone;
        return true;
    }

    /**
     * Writes this model into {@code data}. {@code compounds} creates child
     * compounds compatible with the target adapter ({@code MapSaveData::new}
     * in tests, an {@code NbtSaveData} factory in game).
     *
     * @return false when the model is read-only
     */
    public synchronized boolean writeTo(SaveData data, Supplier<? extends SaveData> compounds)
    {
        if (readOnly || data == null || compounds == null) return false;
        data.putInt(com.chemical.core.save.SaveSchema.VERSION_KEY, GuideProgressCodec.DATA_VERSION);
        List<SaveData> list = new ArrayList<>(entries.size());
        for (Map.Entry<GuideProgressKey, GuideProgressEntry> item : entries.entrySet())
        {
            SaveData child = Objects.requireNonNull(compounds.get(), "compound factory returned null");
            GuideProgressKey key = item.getKey();
            GuideProgressEntry entry = item.getValue();
            child.putString(PACK_ID, key.packId());
            child.putString(GUIDE_ID, key.guideId());
            child.putInt(GUIDE_VERSION, key.guideVersion());
            child.putInt(REVISION, entry.revision());
            child.putInt(LAST_PAGE, entry.lastPage());
            child.putBoolean(COMPLETED, entry.completed());
            child.putBoolean(SKIPPED, entry.skipped());
            child.putString(LAST_OP_ID, entry.lastOpId());
            list.add(child);
        }
        data.putCompoundList(ENTRIES, list);
        data.putBoolean(LEGACY_IMPORT_DONE, legacyImportDone);
        return true;
    }

    private static boolean validAction(GuideAction action, int pageCount, int lastPage,
                                       boolean completed, boolean skipped)
    {
        return switch (action)
        {
            case PAGE -> true;
            case COMPLETE -> completed && !skipped && lastPage == pageCount - 1;
            case SKIP -> skipped && !completed;
            case RESET -> !completed && !skipped && lastPage == 0;
        };
    }
}
