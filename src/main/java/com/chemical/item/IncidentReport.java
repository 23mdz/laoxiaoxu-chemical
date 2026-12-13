package com.chemical.item;

import com.chemical.chemistry.hazard.ToxicClass;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * P2.8 incident report payload: the frozen state of a vessel in the instant
 * before an accident explosion destroyed it.
 *
 * <p>The data is plain Java plus NBT, so it can be built, serialized and read
 * without a running game (the unit tests do exactly that). The item stack only
 * carries this compound under {@value #NBT_KEY}.</p>
 *
 * <p>The trend curve keeps the last {@value #TREND_WINDOW_SECONDS} s of the
 * device's {@code pressure_kpa} channel, at most
 * {@value #MAX_TREND_POINTS} points, compressed into two parallel typed lists:
 * {@code t} stores the sample time in deciseconds relative to the incident
 * (a {@code short}, so the 60 s window fits with 0.1 s resolution) and
 * {@code p} stores the pressure in hundredths of a kPa (an {@code int}, so a
 * 41 270 kPa reading still fits). A report is about 0.5 kB of NBT even when
 * the curve is full.</p>
 */
public final class IncidentReport
{
    /** Compound tag that holds the whole report inside the item stack. */
    public static final String NBT_KEY = "incident";
    /** Long: game time (ticks) of the detonation. */
    public static final String TIME_KEY = "time";
    public static final String X_KEY = "x";
    public static final String Y_KEY = "y";
    public static final String Z_KEY = "z";
    /** Double: highest pressure seen at or before the detonation, kPa. */
    public static final String PEAK_PRESSURE_KEY = "peak_pressure_kpa";
    /** Int: game tick in which the peak pressure was observed, -1 when below the limit. */
    public static final String OVERPRESSURE_TICK_KEY = "overpressure_tick";
    /** String: apparatus id of the destroyed vessel (registry id for plain machines). */
    public static final String CONTAINER_APPARATUS_KEY = "container_apparatus";
    /** Double: vessel temperature at the detonation, Celsius. */
    public static final String TEMPERATURE_KEY = "temperature_c";
    /** String: substance with the largest volume, or "" when the vessel was empty. */
    public static final String DOMINANT_SUBSTANCE_KEY = "dominant_substance";
    /** Double: pressure limit in force when the report was written, kPa. */
    public static final String LIMIT_KEY = "limit_kpa";
    /** String: {@code ignition}, {@code overpressure} or {@code unknown}. */
    public static final String CAUSE_KEY = "cause";
    /**
     * String: V1.2 toxic class of the dominant substance ({@code corrosive_gas},
     * ... or {@code unknown}). Always written, including {@code unknown}.
     */
    public static final String TOXIC_CLASS_KEY = "toxic_class";
    /**
     * String: V7.1 provenance of the combustion factor that armed the blast
     * ({@code LITERATURE}, {@code ESTIMATED}, {@code MIXED}). Empty on old
     * reports and when no combustion data was used.
     */
    public static final String COMBUSTION_SOURCE_KEY = "combustion_source";
    /** Compound holding the two compressed curve lists. */
    public static final String TREND_KEY = "trend";
    /** Short list: deciseconds relative to the incident (0 = the detonation). */
    public static final String TREND_TIME_KEY = "t";
    /** Int list: pressure in hundredths of a kPa. */
    public static final String TREND_PRESSURE_KEY = "p";

    /** Window of trend history a report copies, seconds. */
    public static final double TREND_WINDOW_SECONDS = 60.0;
    /** Hard cap on stored curve points (2 Hz over the whole window). */
    public static final int MAX_TREND_POINTS = 120;
    /** Points printed by the shift-click view. */
    public static final int RECENT_POINT_COUNT = 10;

    /** One captured pressure sample; {@code seconds} is relative to the incident (<= 0). */
    public record Point(double seconds, double pressureKpa)
    {
    }

    private final long time;
    private final double x;
    private final double y;
    private final double z;
    private final double peakPressureKpa;
    private final int overpressureTick;
    private final String containerApparatus;
    private final double temperatureC;
    private final String dominantSubstance;
    private final double limitKpa;
    private final String cause;
    private final ToxicClass toxicClass;
    private final String combustionSource;
    private final List<Point> trend;

    /**
     * @param time              game time (ticks) of the detonation
     * @param x                 blast centre block centre, world X
     * @param y                 blast centre block centre, world Y
     * @param z                 blast centre block centre, world Z
     * @param peakPressureKpa   highest pressure observed up to the detonation
     * @param overpressureTick  game tick of that peak, or -1 when it stayed below the limit
     * @param containerApparatus apparatus id (or block id) of the destroyed vessel
     * @param temperatureC      vessel temperature at the detonation
     * @param dominantSubstance largest component by volume, "" when empty
     * @param limitKpa          pressure limit in force at capture time
     * @param cause             {@code ignition}, {@code overpressure} or {@code unknown}
     * @param trend             pressure samples in chronological order; the caller may
     *                          pass any length, only the newest
     *                          {@value #MAX_TREND_POINTS} finite samples are kept
     */
    public IncidentReport(long time, double x, double y, double z, double peakPressureKpa,
                          int overpressureTick, String containerApparatus, double temperatureC,
                          String dominantSubstance, double limitKpa, String cause, List<Point> trend)
    {
        this(time, x, y, z, peakPressureKpa, overpressureTick, containerApparatus, temperatureC,
                dominantSubstance, limitKpa, cause, ToxicClass.UNKNOWN, trend);
    }

    /**
     * V1.2 full constructor: the first overload keeps every pre-V1.2 call site
     * source-compatible and defaults the class to {@link ToxicClass#UNKNOWN}.
     *
     * @param toxicClass toxic class of {@code dominantSubstance}, never null
     */
    public IncidentReport(long time, double x, double y, double z, double peakPressureKpa,
                          int overpressureTick, String containerApparatus, double temperatureC,
                          String dominantSubstance, double limitKpa, String cause,
                          ToxicClass toxicClass, List<Point> trend)
    {
        this(time, x, y, z, peakPressureKpa, overpressureTick, containerApparatus, temperatureC,
                dominantSubstance, limitKpa, cause, toxicClass, "", trend);
    }

    /**
     * V7.1 full constructor: {@code combustionSource} records whether the TNT
     * factor came from the literature table, the combustion-heat estimator or a
     * mixture. The previous overloads stay source-compatible and default it to
     * the empty string (reports written before V7.1 read the same way).
     *
     * @param combustionSource {@code LITERATURE}, {@code ESTIMATED},
     *                         {@code MIXED}, or empty when unknown
     */
    public IncidentReport(long time, double x, double y, double z, double peakPressureKpa,
                          int overpressureTick, String containerApparatus, double temperatureC,
                          String dominantSubstance, double limitKpa, String cause,
                          ToxicClass toxicClass, String combustionSource, List<Point> trend)
    {
        this.time = time;
        this.x = finiteOrZero(x);
        this.y = finiteOrZero(y);
        this.z = finiteOrZero(z);
        this.peakPressureKpa = Math.max(0.0, finiteOrZero(peakPressureKpa));
        this.overpressureTick = overpressureTick < 0 ? -1 : overpressureTick;
        this.containerApparatus = containerApparatus == null ? "" : containerApparatus;
        this.temperatureC = finiteOrZero(temperatureC);
        this.dominantSubstance = dominantSubstance == null ? "" : dominantSubstance;
        this.limitKpa = Math.max(0.0, finiteOrZero(limitKpa));
        this.cause = cause == null || cause.isEmpty() ? "unknown" : cause;
        this.toxicClass = toxicClass == null ? ToxicClass.UNKNOWN : toxicClass;
        this.combustionSource = combustionSource == null ? "" : combustionSource.trim();
        this.trend = normalize(trend);
    }

    private static double finiteOrZero(double value)
    {
        return Double.isFinite(value) ? value : 0.0;
    }

    private static List<Point> normalize(List<Point> input)
    {
        if (input == null || input.isEmpty()) return List.of();
        List<Point> kept = new ArrayList<>(Math.min(input.size(), MAX_TREND_POINTS));
        for (Point point : input)
        {
            if (point == null) continue;
            if (!Double.isFinite(point.seconds()) || !Double.isFinite(point.pressureKpa())) continue;
            kept.add(point);
        }
        if (kept.size() > MAX_TREND_POINTS)
            kept = new ArrayList<>(kept.subList(kept.size() - MAX_TREND_POINTS, kept.size()));
        return List.copyOf(kept);
    }

    // ------------------------------------------------------------ reading ----

    public long time()
    {
        return time;
    }

    public double x()
    {
        return x;
    }

    public double y()
    {
        return y;
    }

    public double z()
    {
        return z;
    }

    public double peakPressureKpa()
    {
        return peakPressureKpa;
    }

    /** Game tick of the peak pressure, or -1 when no overpressure was observed. */
    public int overpressureTick()
    {
        return overpressureTick;
    }

    public String containerApparatus()
    {
        return containerApparatus;
    }

    public double temperatureC()
    {
        return temperatureC;
    }

    public String dominantSubstance()
    {
        return dominantSubstance;
    }

    public double limitKpa()
    {
        return limitKpa;
    }

    public String cause()
    {
        return cause;
    }

    /** V1.2 toxic class of the dominant substance; {@link ToxicClass#UNKNOWN} when unclassified. */
    public ToxicClass toxicClass()
    {
        return toxicClass;
    }

    /**
     * V7.1 provenance of the combustion factor: {@code LITERATURE},
     * {@code ESTIMATED}, {@code MIXED}, or empty when the report predates the
     * field or no factor was recorded.
     */
    public String combustionSource()
    {
        return combustionSource;
    }

    /** Immutable pressure curve, oldest sample first. */
    public List<Point> trend()
    {
        return trend;
    }

    public int trendPointCount()
    {
        return trend.size();
    }

    /** True when the peak pressure reached the configured limit. */
    public boolean overpressured()
    {
        return overpressureTick >= 0;
    }

    // ---------------------------------------------------------- NBT codec ----

    /** Writes this report into {@code parent} under {@value #NBT_KEY}. */
    public CompoundTag writeTo(CompoundTag parent)
    {
        if (parent == null) throw new IllegalArgumentException("parent tag must not be null");
        CompoundTag incident = new CompoundTag();
        incident.putLong(TIME_KEY, time);
        incident.putDouble(X_KEY, x);
        incident.putDouble(Y_KEY, y);
        incident.putDouble(Z_KEY, z);
        incident.putDouble(PEAK_PRESSURE_KEY, peakPressureKpa);
        incident.putInt(OVERPRESSURE_TICK_KEY, overpressureTick);
        incident.putString(CONTAINER_APPARATUS_KEY, containerApparatus);
        incident.putDouble(TEMPERATURE_KEY, temperatureC);
        incident.putString(DOMINANT_SUBSTANCE_KEY, dominantSubstance);
        incident.putDouble(LIMIT_KEY, limitKpa);
        incident.putString(CAUSE_KEY, cause);
        incident.putString(TOXIC_CLASS_KEY, toxicClass.key());
        incident.putString(COMBUSTION_SOURCE_KEY, combustionSource);
        incident.put(TREND_KEY, encodeTrend());
        parent.put(NBT_KEY, incident);
        return parent;
    }

    private CompoundTag encodeTrend()
    {
        ListTag times = new ListTag();
        ListTag pressures = new ListTag();
        for (Point point : trend)
        {
            times.add(net.minecraft.nbt.ShortTag.valueOf(
                    (short) clamp(Math.round(point.seconds() * 10.0), Short.MIN_VALUE, Short.MAX_VALUE)));
            pressures.add(net.minecraft.nbt.IntTag.valueOf(
                    (int) clamp(Math.round(point.pressureKpa() * 100.0),
                            Integer.MIN_VALUE, Integer.MAX_VALUE)));
        }
        CompoundTag encoded = new CompoundTag();
        encoded.put(TREND_TIME_KEY, times);
        encoded.put(TREND_PRESSURE_KEY, pressures);
        return encoded;
    }

    private static long clamp(long value, long minimum, long maximum)
    {
        return Math.max(minimum, Math.min(maximum, value));
    }

    /**
     * Reads the report carried by {@code parent}, or {@code null} when the tag
     * holds none (the item is unreadable, e.g. a creative-spawned blank report).
     * A damaged curve is not fatal: the metadata still loads and the curve is
     * simply shorter.
     */
    public static IncidentReport read(CompoundTag parent)
    {
        if (parent == null || !(parent.get(NBT_KEY) instanceof CompoundTag incident)) return null;
        if (!incident.contains(TIME_KEY, Tag.TAG_LONG)) return null;
        if (!incident.contains(X_KEY, Tag.TAG_DOUBLE) || !incident.contains(Y_KEY, Tag.TAG_DOUBLE)
                || !incident.contains(Z_KEY, Tag.TAG_DOUBLE)) return null;
        if (!incident.contains(PEAK_PRESSURE_KEY, Tag.TAG_DOUBLE)) return null;

        List<Point> points = new ArrayList<>();
        CompoundTag encoded = incident.getCompound(TREND_KEY);
        ListTag times = encoded.getList(TREND_TIME_KEY, Tag.TAG_SHORT);
        ListTag pressures = encoded.getList(TREND_PRESSURE_KEY, Tag.TAG_INT);
        int count = Math.min(times.size(), pressures.size());
        for (int index = 0; index < count; index++)
        {
            Tag timeTag = times.get(index);
            Tag pressureTag = pressures.get(index);
            if (!(timeTag instanceof NumericTag t) || !(pressureTag instanceof NumericTag p)) continue;
            points.add(new Point(t.getAsLong() / 10.0, p.getAsLong() / 100.0));
        }
        return new IncidentReport(incident.getLong(TIME_KEY),
                incident.getDouble(X_KEY), incident.getDouble(Y_KEY), incident.getDouble(Z_KEY),
                incident.getDouble(PEAK_PRESSURE_KEY),
                incident.contains(OVERPRESSURE_TICK_KEY, Tag.TAG_INT)
                        ? incident.getInt(OVERPRESSURE_TICK_KEY) : -1,
                incident.getString(CONTAINER_APPARATUS_KEY),
                incident.getDouble(TEMPERATURE_KEY),
                incident.getString(DOMINANT_SUBSTANCE_KEY),
                incident.getDouble(LIMIT_KEY),
                incident.getString(CAUSE_KEY),
                ToxicClass.byKey(incident.getString(TOXIC_CLASS_KEY)).orElse(ToxicClass.UNKNOWN),
                incident.getString(COMBUSTION_SOURCE_KEY),
                points);
    }

    /** Reads the report of {@code stack}, or {@code null} when it carries none. */
    public static IncidentReport read(ItemStack stack)
    {
        if (stack == null || stack.isEmpty() || !stack.hasTag()) return null;
        return read(stack.getTag());
    }

    // --------------------------------------------------------- text views ----

    /**
     * Chat summary: time, position, apparatus, contents, peak pressure,
     * overpressure point and curve size, one line per fact.
     */
    public List<String> summaryLines()
    {
        List<String> lines = new ArrayList<>(8);
        lines.add("Chemical incident report");
        lines.add("  time: tick " + time + " (cause: " + cause + ")");
        lines.add("  position: " + format("%.1f", x) + ", " + format("%.1f", y) + ", "
                + format("%.1f", z));
        lines.add("  apparatus: " + (containerApparatus.isEmpty() ? "unknown" : containerApparatus));
        lines.add("  contents: " + (dominantSubstance.isEmpty() ? "empty" : dominantSubstance)
                + ", " + format("%.1f", temperatureC) + " C");
        lines.add("  toxic class: " + toxicClass.key());
        if (!combustionSource.isEmpty())
            lines.add("  combustion data: " + combustionSource);
        lines.add("  peak pressure: " + format("%.1f", peakPressureKpa) + " kPa (limit "
                + format("%.1f", limitKpa) + " kPa)");
        lines.add(overpressured()
                ? "  overpressure point: tick " + overpressureTick + " ("
                        + format("%.1f", peakPressureKpa) + " kPa)"
                : "  overpressure point: none (stayed below the limit)");
        lines.add("  trend: " + trend.size() + " point(s) over the last "
                + format("%.0f", TREND_WINDOW_SECONDS) + " s");
        return List.copyOf(lines);
    }

    /**
     * Newest-first view of the last {@code count} curve points; the header
     * states how many of the stored points are shown.
     */
    public List<String> recentLines(int count)
    {
        int wanted = Math.max(0, Math.min(count, trend.size()));
        List<String> lines = new ArrayList<>(wanted + 1);
        lines.add("Recent trend (newest first): " + wanted + " of " + trend.size() + " point(s)");
        for (int index = 0; index < wanted; index++)
        {
            Point point = trend.get(trend.size() - 1 - index);
            lines.add("  " + format("%.1f", point.seconds()) + " s  "
                    + format("%.2f", point.pressureKpa()) + " kPa");
        }
        return List.copyOf(lines);
    }

    private static String format(String pattern, double value)
    {
        return String.format(Locale.ROOT, pattern, value);
    }
}
