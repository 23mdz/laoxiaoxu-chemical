package com.chemical.block;

import com.chemical.chemistry.AcidityRegistry;
import com.chemical.chemistry.HazardRegistry;
import com.chemical.chemistry.PhCalculator;
import com.chemical.container.IChemicalContainer;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * P3.4-P3.7 pure hazard rules: which puddle a thrown vessel leaves behind,
 * how the puddle hurts entities / armour / blocks at each level, and the
 * mass-conserving acid + base -> salt + water neutralization.
 *
 * <p>This class deliberately touches no Minecraft or Forge class, so
 * {@code HazardPuddleRulesTest} can exercise every rule in a plain JUnit JVM
 * (same contract as {@link HazardRegistry}). The block itself only maps these
 * rules onto block states, damage sources and particles.</p>
 */
public final class HazardPuddleRules
{
    /** The three puddle flavours required by the P3.5 gameplay entry. */
    public enum PuddleType
    {
        ACID,
        FLAMMABLE,
        TOXIC
    }

    /** Puddle chosen for the dominant component of a thrown container. */
    public record PuddleSpec(PuddleType type, int level, String substanceId)
    {
        public boolean isPresent()
        {
            return type != null && level > 0 && substanceId != null;
        }

        public static PuddleSpec none()
        {
            return new PuddleSpec(null, 0, null);
        }
    }

    /**
     * One stoichiometric neutralization step. Product masses always sum to
     * {@code acidConsumed + baseConsumed}; leftovers are reported so a caller
     * can partially neutralize a puddle without losing mass.
     */
    public record Neutralization(String acidId, String baseId,
                                 double acidConsumed, double baseConsumed,
                                 double acidLeft, double baseLeft,
                                 Map<String, Double> products)
    {
        public Neutralization
        {
            products = Collections.unmodifiableMap(new LinkedHashMap<>(products));
        }

        public boolean reacted()
        {
            return acidConsumed > 0.0 && baseConsumed > 0.0;
        }

        /** True when the supplied acid mass was fully consumed. */
        public boolean acidFullyConsumed()
        {
            return reacted() && acidLeft <= 1.0e-9;
        }

        public double consumedMass()
        {
            return acidConsumed + baseConsumed;
        }

        public double productMass()
        {
            double total = 0.0;
            for (double mass : products.values()) total += mass;
            return total;
        }

        static Neutralization none(String acidId, String baseId, double acidMass, double baseMass)
        {
            return new Neutralization(acidId, baseId, 0.0, 0.0,
                    Math.max(0.0, acidMass), Math.max(0.0, baseMass), Map.of());
        }
    }

    /**
     * Stoichiometric recipe: the masses are taken from the mod's own
     * neutralization reactions ({@code data/chemical/reactions/inorganic.json})
     * / rounded molar masses. Products are scaled to exactly the consumed mass,
     * so rounding in the table can never break conservation.
     */
    private record Recipe(double acidGrams, double baseGrams, Map<String, Double> products)
    {
    }

    private static final Map<String, Recipe> RECIPES = new LinkedHashMap<>();

    static
    {
        // HCl + NaOH -> NaCl + H2O
        recipe("hydrochloric_acid", "sodium_hydroxide", 36.5, 40.0, "sodium_chloride", 58.5, "water", 18.0);
        // H2SO4 + 2 NaOH -> Na2SO4 + 2 H2O
        recipe("sulfuric_acid", "sodium_hydroxide", 98.0, 80.0, "sodium_sulfate", 142.0, "water", 36.0);
        // HNO3 + NaOH -> NaNO3 + H2O
        recipe("nitric_acid", "sodium_hydroxide", 63.0, 40.0, "sodium_nitrate", 85.0, "water", 18.0);
        // CH3COOH + NaOH -> CH3COONa + H2O
        recipe("acetic_acid", "sodium_hydroxide", 60.0, 40.0, "sodium_acetate", 82.0, "water", 18.0);
        // C6H5COOH + NaOH -> C6H5COONa + H2O
        recipe("benzoic_acid", "sodium_hydroxide", 122.0, 40.0, "sodium_benzoate", 144.0, "water", 18.0);
        // C7H6O3 + NaOH -> sodium salicylate + H2O
        recipe("salicylic_acid", "sodium_hydroxide", 138.0, 40.0, "sodium_salicylate", 160.0, "water", 18.0);
        // 2 HCl + Ca(OH)2 -> CaCl2 + 2 H2O
        recipe("hydrochloric_acid", "calcium_hydroxide", 73.0, 74.0, "calcium_chloride", 111.0, "water", 36.0);
        // HCl + NH3 -> NH4Cl
        recipe("hydrochloric_acid", "ammonia", 36.5, 17.0, "ammonium_chloride", 53.5);
        // HNO3 + NH3 -> NH4NO3
        recipe("nitric_acid", "ammonia", 63.0, 17.0, "ammonium_nitrate", 80.0);
    }

    private static void recipe(String acidId, String baseId, double acidGrams, double baseGrams,
                               Object... productPairs)
    {
        Map<String, Double> products = new LinkedHashMap<>();
        for (int i = 0; i + 1 < productPairs.length; i += 2)
            products.put((String) productPairs[i], ((Number) productPairs[i + 1]).doubleValue());
        RECIPES.put(key(acidId, baseId), new Recipe(acidGrams, baseGrams, products));
    }

    private static String key(String acidId, String baseId)
    {
        return acidId + "|" + baseId;
    }

    private HazardPuddleRules()
    {
    }

    // -------------------------------------------------------- puddle choice ----

    /**
     * Picks the puddle for the dominant component (largest mass) of a
     * container. The hazard dimension with the highest effective level wins
     * (corrosive ties break to ACID, then FLAMMABLE, then TOXIC). An inert
     * dominant component leaves no puddle.
     */
    public static PuddleSpec select(Map<String, Double> contents)
    {
        if (contents == null || contents.isEmpty()) return PuddleSpec.none();
        String dominant = null;
        double bestMass = 0.0;
        double totalMass = 0.0;
        for (Map.Entry<String, Double> entry : contents.entrySet())
        {
            String id = entry.getKey();
            Double raw = entry.getValue();
            if (id == null || raw == null) continue;
            double mass = raw;
            if (!Double.isFinite(mass) || mass <= 0.0) continue;
            totalMass += mass;
            if (mass > bestMass)
            {
                bestMass = mass;
                dominant = id;
            }
        }
        if (dominant == null || totalMass <= 0.0) return PuddleSpec.none();
        return selectForSubstance(dominant);
    }

    /** Puddle for one substance, or {@link PuddleSpec#none()} when inert. */
    public static PuddleSpec selectForSubstance(String substanceId)
    {
        if (substanceId == null) return PuddleSpec.none();
        int acid = HazardRegistry.level(substanceId, HazardRegistry.Dimension.CORROSIVE);
        int flammable = HazardRegistry.level(substanceId, HazardRegistry.Dimension.FLAMMABLE);
        int toxic = HazardRegistry.level(substanceId, HazardRegistry.Dimension.TOXIC);

        PuddleType type = acid > 0 ? PuddleType.ACID : null;
        int level = acid;
        if (flammable > level)
        {
            level = flammable;
            type = PuddleType.FLAMMABLE;
        }
        if (toxic > level)
        {
            level = toxic;
            type = PuddleType.TOXIC;
        }
        if (type == null || level <= 0) return PuddleSpec.none();
        return new PuddleSpec(type, clampLevel(level), substanceId);
    }

    // ------------------------------------------------------- acid effects ----

    /** Contact damage per acid tick (HazardRegistry corrosive curve). */
    public static double acidContactDamage(int level)
    {
        return HazardRegistry.effect(HazardRegistry.Dimension.CORROSIVE, clampLevel(level)).damageHp();
    }

    /**
     * Armour durability removed per acid tick. The tiered values come from the
     * corrosive curve (0, 0, 1, 3, 6, 12); the sequence is monotonic so a
     * higher puddle level can never be gentler on armour.
     */
    public static int armorDamagePerHit(int level)
    {
        return (int) Math.round(
                HazardRegistry.effect(HazardRegistry.Dimension.CORROSIVE, clampLevel(level)).armorDamage());
    }

    /** Shield durability removed by one acid splash, only meaningful at 4+. */
    public static int shieldDamage(int level)
    {
        int lvl = clampLevel(level);
        return lvl >= 5 ? 200 : lvl >= 4 ? 60 : 0;
    }

    /** Radius in blocks that the acid reaches (0 = contact only). */
    public static int acidRadiusBlocks(int level)
    {
        return (int) Math.ceil(
                HazardRegistry.effect(HazardRegistry.Dimension.CORROSIVE, clampLevel(level)).radiusBlocks());
    }

    /** Chance per random tick that one adjacent block is eaten away. */
    public static double destructionChance(int level)
    {
        return switch (clampLevel(level))
        {
            case 3 -> 0.03;
            case 4 -> 0.08;
            case 5 -> 0.20;
            default -> 0.0;
        };
    }

    /**
     * Whether an acid of this level can dissolve a block.
     *
     * <p>Level 3 eats soft materials (hardness &le; 1.5), level 4 common
     * building materials (hardness &le; 3.0), level 5 everything that is not
     * indestructible (hardness &lt; 0). Metal-like blocks are only attacked
     * from level 5, the P3.6 "5 级含金属" rule.</p>
     */
    public static boolean canCorrodeBlock(int level, float hardness, boolean metalLike)
    {
        int lvl = clampLevel(level);
        if (lvl < 3 || hardness < 0.0f) return false;
        if (metalLike && lvl < 5) return false;
        return switch (lvl)
        {
            case 3 -> hardness <= 1.5f;
            case 4 -> hardness <= 3.0f;
            default -> true;
        };
    }

    // ------------------------------------------------------ toxic effects ----

    /**
     * Poison duration for a toxic puddle, in ticks. The toxic hazard curve
     * gives 4/6/8/10/15 s = 80/120/160/200/300 ticks, strictly increasing.
     */
    public static int poisonDurationTicks(int level)
    {
        return (int) Math.round(
                HazardRegistry.effect(HazardRegistry.Dimension.TOXIC, clampLevel(level)).durationS() * 20.0);
    }

    /** Poison amplifier: I at level 3, II at level 5. */
    public static int poisonAmplifier(int level)
    {
        int lvl = clampLevel(level);
        return lvl >= 5 ? 2 : lvl >= 3 ? 1 : 0;
    }

    public static int toxicRadiusBlocks(int level)
    {
        return (int) Math.ceil(
                HazardRegistry.effect(HazardRegistry.Dimension.TOXIC, clampLevel(level)).radiusBlocks());
    }

    /** Chance per random tick that a toxic puddle loses one level. */
    public static double evaporationChance(int level)
    {
        return 0.02 * clampLevel(level);
    }

    // ------------------------------------------------------ flammable rules ----

    public static int flammableRadiusBlocks(int level)
    {
        return (int) Math.ceil(
                HazardRegistry.effect(HazardRegistry.Dimension.FLAMMABLE, clampLevel(level)).radiusBlocks());
    }

    /** A flammable puddle explodes when lit from level 4 on. */
    public static boolean explodesWhenIgnited(int level)
    {
        return clampLevel(level) >= 4;
    }

    // ------------------------------------------------------- neutralization ----

    /**
     * Acid + base -> salt + water with mass conservation.
     *
     * <p>The limiting reagent decides how much reacts; the product masses are
     * rescaled to the consumed mass so {@code productMass() == consumedMass()}
     * always holds (the same relation as the mod's neutralization reaction
     * data). An unknown acid/base pair is inert and leaves both masses
     * untouched.</p>
     */
    public static Neutralization neutralize(String acidId, double acidMass,
                                            String baseId, double baseMass)
    {
        if (acidId == null || baseId == null || !(acidMass > 0.0) || !(baseMass > 0.0))
            return Neutralization.none(acidId, baseId, acidMass, baseMass);
        Recipe recipe = RECIPES.get(key(acidId, baseId));
        if (recipe == null) return Neutralization.none(acidId, baseId, acidMass, baseMass);

        double factor = Math.min(acidMass / recipe.acidGrams(), baseMass / recipe.baseGrams());
        if (!(factor > 0.0) || !Double.isFinite(factor))
            return Neutralization.none(acidId, baseId, acidMass, baseMass);

        double consumedAcid = recipe.acidGrams() * factor;
        double consumedBase = recipe.baseGrams() * factor;
        double consumedTotal = consumedAcid + consumedBase;

        double rawTotal = 0.0;
        for (double grams : recipe.products().values()) rawTotal += grams;
        Map<String, Double> products = new LinkedHashMap<>();
        if (rawTotal > 0.0)
        {
            double scale = consumedTotal / (rawTotal * factor);
            for (Map.Entry<String, Double> entry : recipe.products().entrySet())
                products.put(entry.getKey(), entry.getValue() * factor * scale);
        }
        double acidLeft = Math.max(0.0, acidMass - consumedAcid);
        double baseLeft = Math.max(0.0, baseMass - consumedBase);
        return new Neutralization(acidId, baseId, consumedAcid, consumedBase,
                acidLeft, baseLeft, products);
    }

    /** True when a recipe exists for the acid/base pair. */
    public static boolean canNeutralize(String acidId, String baseId)
    {
        return acidId != null && baseId != null && RECIPES.containsKey(key(acidId, baseId));
    }

    /**
     * Base ids with a neutralization recipe, ordered by the mass present in the
     * container (largest first). Used to pick which base the player is pouring.
     */
    public static java.util.List<String> baseCandidates(IChemicalContainer container)
    {
        if (container == null) return java.util.List.of();
        java.util.List<Map.Entry<String, Double>> bases = new java.util.ArrayList<>();
        for (String id : container.getContents().keySet())
            if (isBaseSubstance(id)) bases.add(Map.entry(id, container.getMass(id)));
        bases.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        java.util.List<String> ids = new java.util.ArrayList<>(bases.size());
        for (Map.Entry<String, Double> entry : bases) ids.add(entry.getKey());
        return ids;
    }

    /** Whether a substance is basic (flag or acidity table). */
    public static boolean isBaseSubstance(String substanceId)
    {
        if (substanceId == null) return false;
        if (HazardRegistry.hasFlag(substanceId, "base") || HazardRegistry.hasFlag(substanceId, "alkali"))
            return true;
        try
        {
            return AcidityRegistry.get(substanceId).map(AcidityRegistry.Entry::base).orElse(false);
        }
        catch (RuntimeException | LinkageError ignored)
        {
            return false;
        }
    }

    /**
     * Whether the container holds a neutralizer: any base-flagged/acid-table
     * base, or an aqueous solution with pH above 8.
     */
    public static boolean isBasic(IChemicalContainer container)
    {
        if (container == null) return false;
        for (String id : container.getContents().keySet())
            if (isBaseSubstance(id)) return true;
        try
        {
            return PhCalculator.estimate(container).orElse(7.0) > 8.0;
        }
        catch (RuntimeException | LinkageError ignored)
        {
            return false;
        }
    }

    /** The acid chosen for mass bookkeeping when a puddle no longer knows its acid. */
    public static String representativeAcid(int level)
    {
        return clampLevel(level) >= 5 ? "sulfuric_acid" : "hydrochloric_acid";
    }

    /** Acid mass represented by one puddle level, in grams. */
    public static double acidMassForLevel(int level)
    {
        return 100.0 * clampLevel(level);
    }

    /** Clamps a hazard/puddle level into 1..5. */
    public static int clampLevel(int level)
    {
        return Math.max(1, Math.min(HazardRegistry.MAX_LEVEL, level));
    }
}
