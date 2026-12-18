package com.chemical.chemistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * V10-04 batch traceability: one entry per finished reaction batch.
 *
 * <p>An entry keeps the reaction id, start/end game ticks and the container
 * mass at start and end. {@link Batch#unaccounted()} is never clamped: a
 * non-zero value is exactly the mass that cannot be explained by output or a
 * visible sink. Entries are bounded to {@link #DEFAULT_CAPACITY}; the oldest
 * entry is dropped and counted in {@link #droppedCount()}.</p>
 */
public final class BatchLedger
{
    public static final int DEFAULT_CAPACITY = 32;
    private static final String NBT_ENTRIES = "entries";
    private static final String NBT_DROPPED = "dropped";

    /** One finished batch. All masses are grams. */
    public record Batch(String reactionId, long startTick, long endTick,
                        double inputMass, double outputMass, double visibleSink)
    {
        public Batch
        {
            if (reactionId == null) reactionId = "";
        }

        /** Mass that is neither output nor a declared visible sink. */
        public double unaccounted()
        {
            return inputMass - outputMass - visibleSink;
        }

        public boolean balanced(double tolerance)
        {
            return Double.isFinite(unaccounted()) && Math.abs(unaccounted()) <= tolerance;
        }

        public String describe()
        {
            return reactionId + " [" + startTick + ".." + endTick + "] in="
                    + String.format(java.util.Locale.ROOT, "%.3f", inputMass)
                    + "g out=" + String.format(java.util.Locale.ROOT, "%.3f", outputMass)
                    + "g unaccounted=" + String.format(java.util.Locale.ROOT, "%.6f", unaccounted()) + "g";
        }
    }

    private final int capacity;
    private final List<Batch> entries = new ArrayList<>();
    private int dropped;
    private double visibleSinkMass;

    public BatchLedger()
    {
        this(DEFAULT_CAPACITY);
    }

    public BatchLedger(int capacity)
    {
        this.capacity = Math.max(1, capacity);
    }

    /** Appends a batch, dropping the oldest entry when the ledger is full. */
    public void add(Batch batch)
    {
        if (batch == null) return;
        if (entries.size() >= capacity)
        {
            entries.remove(0);
            dropped++;
        }
        entries.add(batch);
        if (Double.isFinite(batch.visibleSink())) visibleSinkMass += batch.visibleSink();
    }

    /** Records a batch that declares some mass as a visible sink (overflow/deposit). */
    public void add(String reactionId, long startTick, long endTick,
                    double inputMass, double outputMass, double visibleSink)
    {
        add(new Batch(reactionId, startTick, endTick, inputMass, outputMass, visibleSink));
    }

    public List<Batch> entries()
    {
        return Collections.unmodifiableList(entries);
    }

    public int size()
    {
        return entries.size();
    }

    public int droppedCount()
    {
        return dropped;
    }

    public double visibleSinkMass()
    {
        return visibleSinkMass;
    }

    /** Most recent batch, or null. */
    public Batch last()
    {
        return entries.isEmpty() ? null : entries.get(entries.size() - 1);
    }

    public void clear()
    {
        entries.clear();
        dropped = 0;
        visibleSinkMass = 0.0;
    }

    /** True when every retained batch is mass-balanced within tolerance. */
    public boolean allBalanced(double tolerance)
    {
        for (Batch batch : entries)
        {
            if (!batch.balanced(tolerance)) return false;
        }
        return true;
    }

    public CompoundTag serialize()
    {
        CompoundTag tag = new CompoundTag();
        ListTag list = new ListTag();
        for (Batch batch : entries)
        {
            CompoundTag e = new CompoundTag();
            e.putString("reaction", batch.reactionId());
            e.putLong("start", batch.startTick());
            e.putLong("end", batch.endTick());
            e.putDouble("input", batch.inputMass());
            e.putDouble("output", batch.outputMass());
            e.putDouble("sink", batch.visibleSink());
            list.add(e);
        }
        tag.put(NBT_ENTRIES, list);
        tag.putInt(NBT_DROPPED, dropped);
        return tag;
    }

    public static BatchLedger fromNbt(CompoundTag tag)
    {
        BatchLedger ledger = new BatchLedger();
        if (tag == null) return ledger;
        ListTag list = tag.getList(NBT_ENTRIES, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++)
        {
            CompoundTag e = list.getCompound(i);
            ledger.add(new Batch(
                    e.getString("reaction"),
                    e.getLong("start"),
                    e.getLong("end"),
                    e.getDouble("input"),
                    e.getDouble("output"),
                    e.getDouble("sink")));
        }
        ledger.dropped = Math.max(0, tag.getInt(NBT_DROPPED));
        return ledger;
    }
}
