package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.chemistry.hazard.Confidence;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * V7.2 fertilizer inference: derives elemental N/P/K mass fractions from a
 * substance formula and turns them into a grade, a 0..5 strength tier and a
 * crop-use hint.
 *
 * <p><strong>Problem:</strong> the game ships a single ammonium-nitrate
 * fertiliser item, so "is this substance a fertiliser and how strong is it"
 * would otherwise be hard-coded. This class answers that question for any
 * {@link Substance} that has a parseable formula.</p>
 *
 * <p><strong>Method:</strong> the formula carries the elemental composition;
 * the N/P/K mass fractions are {@code count(element) * atomicMass / molarMass}
 * of that formula (elemental wt%, not N/P2O5/K2O oxide grades). The total
 * N+P+K mass fraction selects the 0..5 strength tier, and the nutrients at or
 * above {@link #MAJOR_NUTRIENT_WT_PERCENT} select the grade:</p>
 *
 * <ul>
 *   <li>at least two major nutrients: {@link Grade#COMPOUND};</li>
 *   <li>one major nutrient: {@link Grade#N_DOMINANT}, {@link Grade#P_DOMINANT}
 *       or {@link Grade#K_DOMINANT};</li>
 *   <li>no major nutrient: {@link Grade#NONE} (trace nutrients keep the
 *       computed total and strength, but there is no dominant grade).</li>
 * </ul>
 *
 * <p><strong>Provenance:</strong> every successful inference is
 * {@link Confidence#ESTIMATED}; a missing/unparseable formula or a formula
 * without N/P/K is {@link Confidence#UNKNOWN} and is never guessed. The crop
 * hint follows the textbook demand pattern: N feeds leafy growth, P feeds
 * roots and flowers/fruit, K feeds fruit quality and stress resistance.</p>
 *
 * <p><strong>Limits:</strong> this is an elemental content estimate. It does
 * not model bioavailability, salt index, pH, compound identity (N2 and nitrate
 * both count as N) or agronomic safety, and the crop hint is not a farming
 * guide. The command output says so explicitly and prints no synthesis
 * guidance.</p>
 */
public final class FertilizerInference
{
    /** Minimum mass fraction (wt%) for a nutrient to count as a major one. */
    public static final double MAJOR_NUTRIENT_WT_PERCENT = 1.0;
    /** Total N+P+K mass-fraction thresholds for strength 5..1 (wt%). */
    private static final double[] STRENGTH_THRESHOLDS = {40.0, 30.0, 20.0, 10.0, 1.0};

    private FertilizerInference()
    {
    }

    /** Nutrient grade derived from the major (>= 1 wt%) nutrients. */
    public enum Grade
    {
        /** One major nutrient, nitrogen. */
        N_DOMINANT,
        /** One major nutrient, phosphorus. */
        P_DOMINANT,
        /** One major nutrient, potassium. */
        K_DOMINANT,
        /** Two or more major nutrients. */
        COMPOUND,
        /** No nutrient reaches the major threshold (trace or none). */
        NONE
    }

    /** The three fertiliser nutrients, in the order the command prints them. */
    public enum Nutrient
    {
        N,
        P,
        K
    }

    /**
     * Crop-use hint for one nutrient: N -> leafy, P -> roots/flowers/fruit,
     * K -> fruit/stress resistance.
     */
    public enum CropUse
    {
        /** Leafy vegetables and vegetative growth (nitrogen). */
        LEAFY("leafy vegetables"),
        /** Root crops (phosphorus). */
        ROOT("root crops"),
        /** Flowers and fruit set (phosphorus). */
        FLOWER_FRUIT("flowers/fruits"),
        /** Fruit quality (potassium). */
        FRUIT("fruiting"),
        /** Stress resistance and ripening (potassium). */
        STRESS("stress resistance");

        private final String label;

        CropUse(String label)
        {
            this.label = label;
        }

        /** Human-readable English label used by the command output. */
        public String label()
        {
            return label;
        }
    }

    /**
     * One inference result.
     *
     * @param substanceId          substance id (empty when unknown)
     * @param formula              formula the estimate used (empty when unknown)
     * @param grade                nutrient grade; {@link Grade#NONE} when no major nutrient
     * @param nitrogenPercent      elemental N mass fraction, wt%
     * @param phosphorusPercent    elemental P mass fraction, wt%
     * @param potassiumPercent     elemental K mass fraction, wt%
     * @param totalNutrientPercent N + P + K mass fraction, wt%
     * @param strength             0..5 fertiliser strength tier
     * @param majorNutrients       nutrients at or above {@link #MAJOR_NUTRIENT_WT_PERCENT},
     *                             strongest first
     * @param cropUses             crop hints derived from the grade
     * @param confidence           {@link Confidence#ESTIMATED} when inferred,
     *                             {@link Confidence#UNKNOWN} when not
     * @param note                 one-line provenance / reason
     */
    public record Profile(String substanceId, String formula, Grade grade,
                          double nitrogenPercent, double phosphorusPercent, double potassiumPercent,
                          double totalNutrientPercent, int strength,
                          List<Nutrient> majorNutrients, List<CropUse> cropUses,
                          Confidence confidence, String note)
    {
        public Profile
        {
            substanceId = substanceId == null ? "" : substanceId;
            formula = formula == null ? "" : formula;
            grade = grade == null ? Grade.NONE : grade;
            confidence = confidence == null ? Confidence.UNKNOWN : confidence;
            majorNutrients = majorNutrients == null ? List.of() : List.copyOf(majorNutrients);
            cropUses = cropUses == null ? List.of() : List.copyOf(cropUses);
            note = note == null ? "" : note;
            if (strength < 0 || strength > 5)
                throw new IllegalArgumentException("fertiliser strength must be 0..5, got " + strength);
            checkFraction("nitrogen", nitrogenPercent);
            checkFraction("phosphorus", phosphorusPercent);
            checkFraction("potassium", potassiumPercent);
            checkFraction("total nutrient", totalNutrientPercent);
        }

        /** True when the fractions were actually inferred (not UNKNOWN). */
        public boolean known()
        {
            return confidence != Confidence.UNKNOWN;
        }

        /** Mass fraction of one nutrient, wt%. */
        public double percentOf(Nutrient nutrient)
        {
            if (nutrient == null) return 0.0;
            return switch (nutrient)
            {
                case N -> nitrogenPercent;
                case P -> phosphorusPercent;
                case K -> potassiumPercent;
            };
        }

        private static void checkFraction(String field, double value)
        {
            if (!Double.isFinite(value) || value < 0.0 || value > 100.0)
                throw new IllegalArgumentException("fertiliser " + field
                        + " fraction must be 0..100 wt%, got " + value);
        }
    }

    /** Infers from a substance; a null substance or blank formula is UNKNOWN. */
    public static Profile infer(Substance substance)
    {
        if (substance == null) return unknown("", "", "no substance");
        return infer(substance.id(), substance.formula());
    }

    /**
     * Infers from an explicit id/formula pair. Used by the command and by tests
     * that do not need a full {@link Substance} record.
     */
    public static Profile infer(String substanceId, String formula)
    {
        String id = substanceId == null ? "" : substanceId;
        String text = formula == null ? "" : formula.trim();
        if (text.isEmpty()) return unknown(id, "", "no formula");

        FormulaParser.Composition composition;
        try
        {
            composition = FormulaParser.parse(text);
        }
        catch (RuntimeException e)
        {
            return unknown(id, text, "formula is not parseable");
        }
        double molarMass = composition.molarMass();
        if (!Double.isFinite(molarMass) || molarMass <= 0.0)
            return unknown(id, text, "formula has no molar mass");

        double nitrogen = percent(composition, "N");
        double phosphorus = percent(composition, "P");
        double potassium = percent(composition, "K");
        if (nitrogen <= 0.0 && phosphorus <= 0.0 && potassium <= 0.0)
            return unknown(id, text, "formula contains no N/P/K");

        double total = nitrogen + phosphorus + potassium;
        List<Nutrient> major = new ArrayList<>(3);
        if (nitrogen >= MAJOR_NUTRIENT_WT_PERCENT) major.add(Nutrient.N);
        if (phosphorus >= MAJOR_NUTRIENT_WT_PERCENT) major.add(Nutrient.P);
        if (potassium >= MAJOR_NUTRIENT_WT_PERCENT) major.add(Nutrient.K);
        major.sort(Comparator.comparingDouble((Nutrient nutrient) ->
                switch (nutrient)
                {
                    case N -> nitrogen;
                    case P -> phosphorus;
                    case K -> potassium;
                }).reversed());

        Grade grade;
        if (major.size() >= 2) grade = Grade.COMPOUND;
        else if (major.size() == 1)
        {
            grade = switch (major.get(0))
            {
                case N -> Grade.N_DOMINANT;
                case P -> Grade.P_DOMINANT;
                case K -> Grade.K_DOMINANT;
            };
        }
        else grade = Grade.NONE;

        int strength = strengthOf(total);
        return new Profile(id, text, grade, nitrogen, phosphorus, potassium, total, strength,
                major, cropsOf(major), Confidence.ESTIMATED,
                "element mass fraction from formula (not agronomic advice)");
    }

    /** Strength tier 0..5 for a total N+P+K mass fraction in wt%. */
    static int strengthOf(double totalNutrientPercent)
    {
        if (!(totalNutrientPercent > 0.0)) return 0;
        for (int i = 0; i < STRENGTH_THRESHOLDS.length; i++)
            if (totalNutrientPercent >= STRENGTH_THRESHOLDS[i]) return 5 - i;
        return 0;
    }

    private static List<CropUse> cropsOf(List<Nutrient> major)
    {
        if (major == null || major.isEmpty()) return List.of();
        LinkedHashSet<CropUse> uses = new LinkedHashSet<>();
        for (Nutrient nutrient : major)
        {
            switch (nutrient)
            {
                case N -> uses.add(CropUse.LEAFY);
                case P ->
                {
                    uses.add(CropUse.ROOT);
                    uses.add(CropUse.FLOWER_FRUIT);
                }
                case K ->
                {
                    uses.add(CropUse.FRUIT);
                    uses.add(CropUse.STRESS);
                }
            }
        }
        return List.copyOf(uses);
    }

    private static double percent(FormulaParser.Composition composition, String element)
    {
        int count = composition.count(element);
        if (count <= 0) return 0.0;
        Double atomicMass = FormulaParser.MASSES.get(element);
        if (atomicMass == null) return 0.0;
        double value = count * atomicMass / composition.molarMass() * 100.0;
        return Double.isFinite(value) ? value : 0.0;
    }

    private static Profile unknown(String substanceId, String formula, String note)
    {
        return new Profile(substanceId, formula, Grade.NONE, 0.0, 0.0, 0.0, 0.0, 0,
                List.of(), List.of(), Confidence.UNKNOWN, note);
    }
}
