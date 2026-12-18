package com.chemical.chemistry;

import com.chemical.api.Substance;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * V11-03: colour coverage report for every substance the mod knows.
 *
 * <p>Every substance is classified by the same rule the renderer uses:
 * authored colour ({@link Source#DIRECT}) when {@link Substance#color()} has a
 * non-zero alpha, an element estimate ({@link Source#ESTIMATED}) when
 * {@link FluidColorEstimator} can infer one, otherwise
 * {@link Source#TRANSPARENT}. Transparent is never guessed into a fake colour:
 * the estimator's "no idea" result stays transparent and is counted as such.
 * </p>
 *
 * <p>{@link #scan(Collection)} is pure data (no Minecraft types) so the
 * shipped 208 substances can be asserted in plain JUnit; {@link #scanAll()}
 * is the live {@link SubstanceManager} view used by content tooling.</p>
 */
public final class FluidColorCoverage
{
    /** How a substance obtained its render colour. */
    public enum Source
    {
        /** Authored colour data with a visible alpha. */
        DIRECT,
        /** No authored colour; the formula estimate produced a visible colour. */
        ESTIMATED,
        /** No authored colour and no estimate: draw nothing. */
        TRANSPARENT
    }

    /** One classified substance. */
    public record Entry(String id, Source source, int argb)
    {
        public Entry
        {
            if (source == null) throw new IllegalArgumentException("source");
            if (id == null) id = "";
        }

        public boolean visible()
        {
            return (argb >>> 24) != 0;
        }
    }

    /**
     * Coverage summary. {@code total} always equals
     * {@code direct + estimated + transparent}; percentages use
     * {@link Locale#ROOT}.
     */
    public record Report(int total, int direct, int estimated, int transparent,
                         List<Entry> entries)
    {
        public Report
        {
            if (total < 0 || direct < 0 || estimated < 0 || transparent < 0)
                throw new IllegalArgumentException("negative coverage count");
            if (direct + estimated + transparent != total)
                throw new IllegalArgumentException("coverage counts do not add up");
            entries = entries == null ? List.of() : List.copyOf(entries);
        }

        public int count(Source source)
        {
            return switch (source)
            {
                case DIRECT -> direct;
                case ESTIMATED -> estimated;
                case TRANSPARENT -> transparent;
            };
        }

        /** Fraction {@code 0..1}; an empty report reports 0. */
        public double fraction(Source source)
        {
            return total == 0 ? 0.0 : count(source) / (double) total;
        }

        public double percent(Source source)
        {
            return fraction(source) * 100.0;
        }

        public List<Entry> of(Source source)
        {
            List<Entry> result = new ArrayList<>();
            for (Entry entry : entries)
                if (entry.source() == source) result.add(entry);
            return List.copyOf(result);
        }

        /** True when every entry is accounted for by the three buckets. */
        public boolean complete()
        {
            return entries.size() == total
                    && total == direct + estimated + transparent;
        }
    }

    private FluidColorCoverage()
    {
    }

    /** Classifies one substance; {@code null} is rejected by the caller. */
    public static Entry classify(Substance substance)
    {
        if (substance == null) throw new IllegalArgumentException("substance");
        FluidColorEstimator.ColorEstimate estimate = FluidColorEstimator.estimate(substance);
        Source source;
        if (!estimate.estimated()) source = Source.DIRECT;
        else if (estimate.visible()) source = Source.ESTIMATED;
        else source = Source.TRANSPARENT;
        return new Entry(substance.id(), source, estimate.argb());
    }

    /**
     * Scans a collection, sorted by substance id and de-duplicated by id.
     * {@code null} elements and a {@code null} collection are ignored.
     */
    public static Report scan(Collection<Substance> substances)
    {
        Map<String, Entry> byId = new TreeMap<>();
        if (substances != null)
        {
            for (Substance substance : substances)
            {
                if (substance == null) continue;
                Entry entry = classify(substance);
                byId.put(entry.id(), entry);
            }
        }
        int direct = 0;
        int estimated = 0;
        int transparent = 0;
        for (Entry entry : byId.values())
        {
            switch (entry.source())
            {
                case DIRECT -> direct++;
                case ESTIMATED -> estimated++;
                case TRANSPARENT -> transparent++;
            }
        }
        return new Report(byId.size(), direct, estimated, transparent,
                new ArrayList<>(byId.values()));
    }

    /** Scans every substance currently loaded in {@link SubstanceManager}. */
    public static Report scanAll()
    {
        return scan(SubstanceManager.all());
    }

    /**
     * One-line human-readable summary, e.g.
     * {@code Fluid colour coverage: 208 substances - DIRECT 208 (100.0%), ...}.
     */
    public static String describe(Report report)
    {
        if (report == null) return "Fluid colour coverage: no report";
        return String.format(Locale.ROOT,
                "Fluid colour coverage: %d substances - DIRECT %d (%.1f%%), "
                        + "ESTIMATED %d (%.1f%%), TRANSPARENT %d (%.1f%%)",
                report.total(),
                report.direct(), report.percent(Source.DIRECT),
                report.estimated(), report.percent(Source.ESTIMATED),
                report.transparent(), report.percent(Source.TRANSPARENT));
    }
}
