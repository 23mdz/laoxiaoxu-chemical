package com.chemical.chemistry;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * V10.5 "no silent loss": an explicit mass ledger for one material operation.
 *
 * <p>The caller books every stream it knows about - inputs, outputs, material
 * still held in the plant (inventory/holdup) and material that visibly left
 * the plant (spill, overflow, deposit) - and then asks
 * {@link #balanced(double)}. Whatever is left over is reported as
 * {@code unaccounted}: it is <b>never</b> silently clamped to zero, balanced
 * away or folded into a category. A negative unaccounted value means more mass
 * was booked out than in (a measurement bug); both signs are reported.</p>
 *
 * <p>Amounts are grams. Entries are keyed by a caller-chosen label so the
 * {@link #describe()} output says <i>which</i> stream holds the mass; a null or
 * blank label becomes {@code unlabelled}. Adding the same label twice sums the
 * amounts. Non-finite and negative amounts are rejected: a negative entry could
 * hide a loss inside a "sink" and defeat the point of the ledger.</p>
 *
 * <p>Pure Java (no Minecraft types) so the balance rule is unit-tested without
 * a server bootstrap.</p>
 */
public final class LossLedger
{
    /** Tolerance of the exact bookkeeping checks in this class (grams). */
    public static final double DEFAULT_TOLERANCE = 1.0e-6;

    private final LinkedHashMap<String, Double> inputs = new LinkedHashMap<>();
    private final LinkedHashMap<String, Double> outputs = new LinkedHashMap<>();
    private final LinkedHashMap<String, Double> inventory = new LinkedHashMap<>();
    private final LinkedHashMap<String, Double> visibleSinks = new LinkedHashMap<>();

    /** Books material that entered the operation (feed, pipe, reaction output). */
    public LossLedger addInput(String label, double grams)
    {
        return add(inputs, label, grams);
    }

    /** Books material that left the operation as a useful/product stream. */
    public LossLedger addOutput(String label, double grams)
    {
        return add(outputs, label, grams);
    }

    /** Books material that is still held inside the plant (holdup, pipe, tank). */
    public LossLedger addInventory(String label, double grams)
    {
        return add(inventory, label, grams);
    }

    /** Books material that visibly left the plant (overflow, spill, deposit). */
    public LossLedger addVisibleSink(String label, double grams)
    {
        return add(visibleSinks, label, grams);
    }

    private LossLedger add(Map<String, Double> entries, String label, double grams)
    {
        if (!Double.isFinite(grams))
            throw new IllegalArgumentException("non-finite mass for '" + label + "': " + grams);
        if (grams < 0.0)
            throw new IllegalArgumentException("negative mass for '" + label + "': " + grams);
        String key = label == null || label.isBlank() ? "unlabelled" : label;
        entries.merge(key, grams, Double::sum);
        return this;
    }

    public double totalInput()
    {
        return total(inputs);
    }

    public double totalOutput()
    {
        return total(outputs);
    }

    public double totalInventory()
    {
        return total(inventory);
    }

    public double totalVisibleSink()
    {
        return total(visibleSinks);
    }

    /**
     * Input minus output, inventory and visible sinks. A non-zero value is the
     * mass the bookkeeping cannot explain; it is reported instead of zeroed.
     */
    public double unaccounted()
    {
        return totalInput() - totalOutput() - totalInventory() - totalVisibleSink();
    }

    /** True when {@code |unaccounted()| <= tolerance}. */
    public boolean balanced(double tolerance)
    {
        if (!Double.isFinite(tolerance) || tolerance < 0.0)
            throw new IllegalArgumentException("invalid tolerance: " + tolerance);
        return Math.abs(unaccounted()) <= tolerance;
    }

    /** True when the ledger balances within {@link #DEFAULT_TOLERANCE}. */
    public boolean balanced()
    {
        return balanced(DEFAULT_TOLERANCE);
    }

    /** Per-label input amounts (insertion order, unmodifiable). */
    public Map<String, Double> inputs()
    {
        return freeze(inputs);
    }

    /** Per-label output amounts (insertion order, unmodifiable). */
    public Map<String, Double> outputs()
    {
        return freeze(outputs);
    }

    /** Per-label inventory amounts (insertion order, unmodifiable). */
    public Map<String, Double> inventory()
    {
        return freeze(inventory);
    }

    /** Per-label visible-sink amounts (insertion order, unmodifiable). */
    public Map<String, Double> visibleSinks()
    {
        return freeze(visibleSinks);
    }

    /**
     * One diagnostic line with every category, its per-label breakdown and the
     * raw {@code unaccounted} remainder, e.g.
     * {@code inputs=120.000000 g [pipe=120.000000] ... unaccounted=20.000000 g
     * balanced=false}. The remainder is always printed, so an unexplained loss
     * is visible in a log/crash report instead of disappearing.
     */
    public String describe()
    {
        return String.format(Locale.ROOT,
                "inputs=%.6f g %s | outputs=%.6f g %s | inventory=%.6f g %s"
                        + " | visible_sinks=%.6f g %s | unaccounted=%.6f g | balanced=%s",
                totalInput(), breakdown(inputs), totalOutput(), breakdown(outputs),
                totalInventory(), breakdown(inventory), totalVisibleSink(),
                breakdown(visibleSinks), unaccounted(), balanced() ? "true" : "false");
    }

    private static double total(Map<String, Double> entries)
    {
        double total = 0.0;
        for (double grams : entries.values()) total += grams;
        return total;
    }

    private static Map<String, Double> freeze(Map<String, Double> entries)
    {
        return Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    private static String breakdown(Map<String, Double> entries)
    {
        StringBuilder builder = new StringBuilder("[");
        for (Map.Entry<String, Double> entry : entries.entrySet())
        {
            if (builder.length() > 1) builder.append(", ");
            builder.append(entry.getKey()).append('=')
                    .append(String.format(Locale.ROOT, "%.6f", entry.getValue()));
        }
        return builder.append(']').toString();
    }
}
