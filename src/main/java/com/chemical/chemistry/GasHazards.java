package com.chemical.chemistry;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * P3.8 / P3.9 / P3.11: the pure-Java hazard math for gas leaks and reaction
 * accidents.
 *
 * <p>Every rule here reads {@link HazardRegistry} (levels + per-level effect
 * curves) and is deliberately free of Minecraft types, so the headless JUnit
 * suite can assert the rules without a bootstrap. The world-facing application
 * (damage, potion effects, sound, particles) lives in
 * {@code ReactionEngine.GasEffects}; the engine feeds it the records computed
 * here.</p>
 *
 * <p>The hazard dimensions are always derived from the substance id, never
 * from a hard-coded reaction or substance name: a reaction that happens to
 * produce chlorine triggers the toxic accident because chlorine is annotated
 * toxic level 5, and a twin reaction producing nitrogen triggers nothing.</p>
 */
public final class GasHazards
{
    /** P3.11: one second of sizzle warning before the accident effect starts. */
    public static final int WARNING_TICKS = 20;
    /** The warning starts when the sealed pressure reaches 90 % of the limit. */
    public static final double WARNING_PRESSURE_FRACTION = 0.9;
    /** Product masses below this are numerical noise, not an accident source. */
    public static final double MIN_ACCIDENT_GRAMS = 1.0e-6;
    /** Inventory items that adsorb toxic gas (P3.8). */
    public static final List<String> CARBON_ADSORBENTS = List.of("activated_carbon", "charcoal");
    /** Dimensions that can trigger an interaction accident (P3.9). */
    public static final List<HazardRegistry.Dimension> ACCIDENT_DIMENSIONS =
            List.of(HazardRegistry.Dimension.TOXIC,
                    HazardRegistry.Dimension.CORROSIVE,
                    HazardRegistry.Dimension.FLAMMABLE);

    private GasHazards()
    {
    }

    // ------------------------------------------------------------- P3.8 ----

    /** Server-policy level of one dimension for a substance, 0 when inert. */
    public static int level(String substanceId, HazardRegistry.Dimension dimension)
    {
        return HazardRegistry.level(substanceId, dimension);
    }

    /** Inhalation radius in blocks; grows with the toxic level (1.5..6 blocks). */
    public static int inhalationRadiusBlocks(int level)
    {
        return radiusCeiling(HazardRegistry.Dimension.TOXIC, level);
    }

    /** Corrosive cloud radius in blocks; 0 at level 1 (contact only). */
    public static int corrosiveRadiusBlocks(int level)
    {
        return radiusCeiling(HazardRegistry.Dimension.CORROSIVE, level);
    }

    /** Flammable cloud radius in blocks; 0 at level 1. */
    public static int flammableRadiusBlocks(int level)
    {
        return radiusCeiling(HazardRegistry.Dimension.FLAMMABLE, level);
    }

    /** Poison duration in ticks of one toxic level, before carbon adsorption. */
    public static int poisonDurationTicks(int level)
    {
        return (int) Math.round(seconds(HazardRegistry.Dimension.TOXIC, level) * 20.0);
    }

    /**
     * Poison amplifier matching the toxic curve: 0 below level 3, I at 3-4,
     * II at 5 (the same mapping {@code HazardPuddleRules} uses).
     */
    public static int poisonAmplifier(int level)
    {
        int clamped = clamp(level);
        return clamped >= 5 ? 2 : clamped >= 3 ? 1 : 0;
    }

    /**
     * True when an item id (with or without namespace) is activated carbon or
     * charcoal. Both are accepted so vanilla charcoal works out of the box.
     */
    public static boolean isAdsorbent(String itemId)
    {
        if (itemId == null) return false;
        String path = itemId.trim().toLowerCase(Locale.ROOT);
        int colon = path.indexOf(':');
        if (colon >= 0) path = path.substring(colon + 1);
        return CARBON_ADSORBENTS.contains(path);
    }

    /**
     * One resolved inhalation outcome.
     *
     * @param level         effective toxic level after adsorption (0 = inert)
     * @param radiusBlocks  cloud radius in blocks
     * @param durationTicks poison duration in ticks (0 = no poison)
     * @param amplifier     poison amplifier (0..2)
     * @param damageHp      magic damage of the exposure, HP
     * @param adsorbed      true when carbon removed one level / half the duration
     */
    public record Inhalation(int level, int radiusBlocks, int durationTicks,
                             int amplifier, double damageHp, boolean adsorbed)
    {
        public boolean isToxic()
        {
            return durationTicks > 0;
        }
    }

    /**
     * P3.8 adsorption rule, explicit: activated carbon / charcoal in the
     * offhand or inventory lowers the toxic level by one <em>and</em> halves
     * the poison duration of the original level; at level 1 the poison is
     * fully adsorbed (level 0, no effect).
     */
    public static Inhalation inhalation(String gasId, boolean carbon)
    {
        int base = HazardRegistry.level(gasId, HazardRegistry.Dimension.TOXIC);
        if (base <= 0) return new Inhalation(0, 0, 0, 0, 0.0, false);
        int effective = carbon ? Math.max(0, base - 1) : base;
        int duration = carbon
                ? (int) Math.ceil(poisonDurationTicks(base) * 0.5)
                : poisonDurationTicks(base);
        if (effective <= 0) duration = 0;
        return new Inhalation(effective, inhalationRadiusBlocks(effective), duration,
                poisonAmplifier(effective), damage(HazardRegistry.Dimension.TOXIC, effective), carbon);
    }

    // ------------------------------------------------------------- P3.9 ----

    /**
     * One hazard row of a freshly produced substance.
     *
     * @param substanceId  produced substance
     * @param dimension    hazard dimension that fired
     * @param level        effective level 1..5
     * @param grams        net production this step, grams
     * @param damageHp     damage of the dimension's curve at this level
     * @param radiusBlocks effect radius of the curve
     * @param durationTicks duration of the curve in ticks
     */
    public record Accident(String substanceId, HazardRegistry.Dimension dimension, int level,
                           double grams, double damageHp, double radiusBlocks, int durationTicks)
    {
        public int radiusCeiling()
        {
            return (int) Math.ceil(radiusBlocks);
        }
    }

    /** True when the substance carries at least one accident dimension. */
    public static boolean carriesAccidentHazard(String substanceId)
    {
        for (HazardRegistry.Dimension dimension : ACCIDENT_DIMENSIONS)
        {
            int level = HazardRegistry.level(substanceId, dimension);
            if (level > 0 && !HazardRegistry.effect(dimension, level).isNone()) return true;
        }
        return false;
    }

    /**
     * Accident rows for the produced substances, highest level first. The
     * trigger comes from the product ids and {@link HazardRegistry} only, so
     * the same code fires for chlorine, hydrogen sulfide, hydrogen, sulfuric
     * acid, ... without naming any of them.
     */
    public static List<Accident> accidents(Map<String, Double> producedGrams)
    {
        if (producedGrams == null || producedGrams.isEmpty()) return List.of();
        List<Accident> accidents = new ArrayList<>();
        for (Map.Entry<String, Double> entry : producedGrams.entrySet())
        {
            String id = entry.getKey();
            Double raw = entry.getValue();
            if (id == null || raw == null || !Double.isFinite(raw) || raw < MIN_ACCIDENT_GRAMS) continue;
            for (HazardRegistry.Dimension dimension : ACCIDENT_DIMENSIONS)
            {
                int level = HazardRegistry.level(id, dimension);
                if (level <= 0) continue;
                HazardRegistry.Effect effect = HazardRegistry.effect(dimension, level);
                if (effect.isNone()) continue;
                accidents.add(new Accident(id, dimension, level, raw, effect.damageHp(),
                        effect.radiusBlocks(), (int) Math.round(effect.durationS() * 20.0)));
            }
        }
        accidents.sort((a, b) ->
        {
            int byLevel = Integer.compare(b.level(), a.level());
            if (byLevel != 0) return byLevel;
            int byDamage = Double.compare(b.damageHp(), a.damageHp());
            if (byDamage != 0) return byDamage;
            int byId = a.substanceId().compareTo(b.substanceId());
            if (byId != 0) return byId;
            return a.dimension().compareTo(b.dimension());
        });
        return List.copyOf(accidents);
    }

    // ------------------------------------------------------------ P3.11 ----

    /**
     * V1.2: the toxic class a 1 s warning should name. It is the class of the
     * imminent hazardous product with the highest toxic level (ties broken by
     * substance id, so the pick is deterministic).
     *
     * @param substanceId produced substance id
     * @param toxicClass  classifier class
     * @param level       effective toxic level
     */
    public record ImminentToxic(String substanceId, com.chemical.chemistry.hazard.ToxicClass toxicClass,
                                int level)
    {
    }

    /**
     * Picks the most toxic imminent product so the warning and the incident
     * report can name its class. Empty when no positive-gram product carries a
     * toxic level (including the server-policy switch).
     */
    public static java.util.Optional<ImminentToxic> imminentToxic(Map<String, Double> imminentProducts)
    {
        if (imminentProducts == null || imminentProducts.isEmpty()) return java.util.Optional.empty();
        ImminentToxic best = null;
        for (Map.Entry<String, Double> entry : imminentProducts.entrySet())
        {
            String id = entry.getKey();
            Double grams = entry.getValue();
            if (id == null || grams == null || !Double.isFinite(grams) || grams <= 0.0) continue;
            int level = HazardRegistry.level(id, HazardRegistry.Dimension.TOXIC);
            if (level <= 0) continue;
            if (best == null || level > best.level()
                    || (level == best.level() && id.compareTo(best.substanceId()) < 0))
                best = new ImminentToxic(id, HazardRegistry.toxicClass(id), level);
        }
        return java.util.Optional.ofNullable(best);
    }

    /**
     * P3.11 imminent-accident check: the sealed pressure is within 10 % of the
     * limit, or the reaction network is about to emit a hazardous product.
     *
     * @param pressureKpa       current pressure (0 for an open vessel)
     * @param pressureLimitKpa  configured limit
     * @param imminentProducts  declared products of the eligible reactions, grams
     */
    public static boolean warningRequired(double pressureKpa, double pressureLimitKpa,
                                          Map<String, Double> imminentProducts)
    {
        if (Double.isFinite(pressureKpa) && Double.isFinite(pressureLimitKpa) && pressureLimitKpa > 0
                && pressureKpa >= pressureLimitKpa * WARNING_PRESSURE_FRACTION)
            return true;
        if (imminentProducts == null || imminentProducts.isEmpty()) return false;
        for (Map.Entry<String, Double> entry : imminentProducts.entrySet())
        {
            Double grams = entry.getValue();
            if (grams == null || !(grams > 0)) continue;
            for (HazardRegistry.Dimension dimension : ACCIDENT_DIMENSIONS)
                if (HazardRegistry.level(entry.getKey(), dimension) > 0) return true;
        }
        return false;
    }

    // ----------------------------------------------------------- helpers ----

    private static int clamp(int level)
    {
        return Math.max(0, Math.min(HazardRegistry.MAX_LEVEL, level));
    }

    private static int radiusCeiling(HazardRegistry.Dimension dimension, int level)
    {
        if (clamp(level) == 0) return 0;
        return (int) Math.ceil(HazardRegistry.effect(dimension, clamp(level)).radiusBlocks());
    }

    private static double seconds(HazardRegistry.Dimension dimension, int level)
    {
        return HazardRegistry.effect(dimension, clamp(level)).durationS();
    }

    private static double damage(HazardRegistry.Dimension dimension, int level)
    {
        return HazardRegistry.effect(dimension, clamp(level)).damageHp();
    }
}
