package com.chemical.apparatus.flowsheet;

import com.chemical.chemistry.ChallengeMode;
import com.chemical.chemistry.SubstanceManager;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * The four plant indicators of a continuous line, computed generically from a
 * {@link MetricSpec} and the model state. No substance id is hard-coded: the
 * target product and the limiting reactant both come from the spec.
 *
 * <p>Bases (all molar unless noted):</p>
 * <ul>
 *   <li><b>single-pass conversion</b> X<sub>sp</sub> = 1 - (limiting reactant in
 *       the reactor outlet) / (limiting reactant in the reactor feed), using the
 *       solved flow rates of every feed/outlet edge;</li>
 *   <li><b>overall conversion</b> X<sub>ov</sub> = (limiting reactant charged -
 *       limiting reactant left in the plant) / charged. This is the reaction
 *       progress of the whole battery and is independent of the target product
 *       (the stoichiometric coefficient cancels), matching the per-pass basis;</li>
 *   <li><b>molar yield</b> Y = (target product in the product stream / its
 *       coefficient) / (limiting reactant charged / its coefficient); mass yield
 *       is target-product grams / limiting-reactant grams charged;</li>
 *   <li><b>selectivity</b> S = (target formed / target coefficient) / (limiting
 *       reactant consumed / its coefficient), i.e. stoichiometrically
 *       normalized;</li>
 *   <li><b>purity</b> (mass) = target product mass / total product mass.</li>
 * </ul>
 *
 * <p>For the ethyl-acetate reaction (all coefficients exactly 1) this reduces to
 * the original formulas: eta_acetate formed / ethanol charged / ethanol
 * consumed.</p>
 */
public record PlantIndicators(
        String targetProduct,
        String limitingReactant,
        double targetCoefficient,
        double limitingCoefficient,
        double singlePassConversion,
        double overallConversion,
        double yieldMolar,
        double yieldMass,
        double selectivity,
        double purityByMass,
        double limitingChargedMol,
        double limitingLeftMol,
        double convertedLimitingMol,
        double targetFormedMol,
        double productTargetMol,
        double productTargetGrams,
        double productTotalGrams)
{
    /**
     * @param spec          plant target/normalization
     * @param initialMoles  every species charged into the plant (mol), used for
     *                      the limiting-reactant choice and the overall basis
     * @param currentMoles  every species still in the plant (mol)
     * @param reactorFeed   molar flow rates (mol/s) entering the reactor
     * @param reactorOutlet molar flow rates (mol/s) leaving the reactor
     * @param productMoles  composition of the collected product stream (mol)
     * @param molarMass     molar-mass lookup (g/mol)
     */
    public static PlantIndicators compute(MetricSpec spec,
                                          Map<String, Double> initialMoles,
                                          Map<String, Double> currentMoles,
                                          Map<String, Double> reactorFeed,
                                          Map<String, Double> reactorOutlet,
                                          Map<String, Double> productMoles,
                                          ToDoubleFunction<String> molarMassOf)
    {
        if (spec == null) throw new IllegalArgumentException("a MetricSpec is required");
        if (molarMassOf == null) throw new IllegalArgumentException("a molar-mass lookup is required");
        Map<String, Double> initial = initialMoles == null ? Map.of() : initialMoles;
        Map<String, Double> current = currentMoles == null ? Map.of() : currentMoles;
        Map<String, Double> feed = reactorFeed == null ? Map.of() : reactorFeed;
        Map<String, Double> outlet = reactorOutlet == null ? Map.of() : reactorOutlet;
        Map<String, Double> product = productMoles == null ? Map.of() : productMoles;
        // V6 challenge mode: the production penalty scales the whole collected
        // product stream, so yield and purity stay mutually consistent with what
        // the line actually recovered. Off (the default) leaves it untouched.
        double challengeYield = ChallengeMode.yieldFactor();
        if (Math.abs(challengeYield - 1.0) > 1.0e-12)
            product = scaledProduct(product, challengeYield);

        String target = spec.targetProduct();
        String limiting = spec.limitingReactant(initial);
        double targetCoefficient = positive(spec.targetCoefficient());
        double limitingCoefficient = positive(spec.reactantCoefficient(limiting));

        double limitingCharged = Math.max(0.0, initial.getOrDefault(limiting, 0.0));
        double limitingLeft = Math.max(0.0, current.getOrDefault(limiting, 0.0));
        double converted = limitingCharged - limitingLeft;
        double basis = limitingCoefficient > 0.0 ? limitingCharged / limitingCoefficient : 0.0;

        double feedFlow = Math.max(0.0, feed.getOrDefault(limiting, 0.0));
        double outletFlow = Math.max(0.0, outlet.getOrDefault(limiting, 0.0));
        double singlePass = feedFlow > 1.0e-12 ? 1.0 - outletFlow / feedFlow : 0.0;

        double overall = basis > 0.0 ? (converted / limitingCoefficient) / basis : 0.0;
        double targetFormed = current.getOrDefault(target, 0.0) - initial.getOrDefault(target, 0.0);
        double selectivity = converted > 1.0e-12
                ? (targetFormed / targetCoefficient) / (converted / limitingCoefficient) : 0.0;

        double productTarget = Math.max(0.0, product.getOrDefault(target, 0.0));
        double yieldMolar = basis > 0.0 ? (productTarget / targetCoefficient) / basis : 0.0;
        double targetGrams = productTarget * molarMassOf.applyAsDouble(target);
        double totalGrams = 0.0;
        for (Map.Entry<String, Double> entry : product.entrySet())
        {
            double moles = entry.getValue() == null ? 0.0 : entry.getValue();
            if (!(moles > 0.0)) continue;
            totalGrams += moles * molarMassOf.applyAsDouble(entry.getKey());
        }
        double limitingMass = limitingCharged * molarMassOf.applyAsDouble(limiting);
        double yieldMass = limitingMass > 1.0e-12 ? targetGrams / limitingMass : 0.0;
        double purity = totalGrams > 1.0e-12 ? targetGrams / totalGrams : 0.0;

        return new PlantIndicators(target, limiting, targetCoefficient, limitingCoefficient,
                singlePass, overall, yieldMolar, yieldMass, selectivity, purity,
                limitingCharged, limitingLeft, converted, targetFormed,
                productTarget, targetGrams, totalGrams);
    }

    /** Convenience overload using the game substance registry for molar masses. */
    public static PlantIndicators compute(MetricSpec spec,
                                          Map<String, Double> initialMoles,
                                          Map<String, Double> currentMoles,
                                          Map<String, Double> reactorFeed,
                                          Map<String, Double> reactorOutlet,
                                          Map<String, Double> productMoles)
    {
        return compute(spec, initialMoles, currentMoles, reactorFeed, reactorOutlet, productMoles,
                id -> SubstanceManager.getOrFallback(id).molarMass());
    }

    /**
     * V6: scales every collected product amount by {@code factor}; null values
     * become zero instead of throwing, so a damaged snapshot stays readable.
     */
    private static Map<String, Double> scaledProduct(Map<String, Double> product, double factor)
    {
        if (product.isEmpty()) return product;
        Map<String, Double> scaled = new LinkedHashMap<>(product.size());
        for (Map.Entry<String, Double> entry : product.entrySet())
        {
            double moles = entry.getValue() == null ? 0.0 : entry.getValue();
            if (!(moles > 0.0)) continue;
            scaled.put(entry.getKey(), moles * factor);
        }
        return scaled;
    }

    private static double positive(double coefficient)
    {
        return coefficient > 0.0 && Double.isFinite(coefficient) ? coefficient : 1.0;
    }

    /** One-line summary for the log/command. */
    public String describe()
    {
        return String.format(java.util.Locale.ROOT,
                "Xsp=%.4f Xov=%.4f Y=%.4f S=%.4f P=%.4f (target=%s limiting=%s)",
                singlePassConversion, overallConversion, yieldMolar, selectivity,
                purityByMass, targetProduct, limitingReactant);
    }

    /** Null-safe helper for log lines that may not have a measurement yet. */
    public static String describeOrNone(@Nullable PlantIndicators indicators)
    {
        return indicators == null ? "none" : indicators.describe();
    }
}
