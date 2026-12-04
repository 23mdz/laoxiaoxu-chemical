package com.chemical.apparatus.flowsheet;

import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToDoubleFunction;

/**
 * Which reaction/product a continuous plant is producing and how its indicators
 * are normalized.
 *
 * <p>Nothing in the flowsheet layer is allowed to know a specific substance:
 * the CSTR derives a spec from the reaction it is actually running and the
 * flashes publish their target-species metrics from it. A spec can also be
 * configured explicitly {@linkplain #of(String, List, Map, String) by hand} or
 * derived {@linkplain #forProduct(String) from a product id} for a plant whose
 * product is known but whose reaction is looked up in the registry.</p>
 *
 * <p>Contract:</p>
 * <ul>
 *   <li>{@code targetProduct} - the indicator product (molar yield, purity);</li>
 *   <li>{@code limitingReactants} - the candidate reactants. The plant's actual
 *       limiting reactant is the one with the smallest {@code initial moles /
 *       stoichiometric coefficient} (see {@link #limitingReactant(Map)});</li>
 *   <li>{@code stoichiometry} - <b>signed</b> coefficients, negative for
 *       reactants and positive for products, normalized so the target product is
 *       {@code +1}. The default derivation uses the shipped reaction amounts
 *       (grams / molar mass) and rounds a coefficient to its integer value when
 *       it is within 2 % of it, so the common "one mole of each participant"
 *       datasets become exactly {@code -1/+1} and leave the published indicators
 *       unchanged.</li>
 * </ul>
 *
 * <p>The default derivation takes the <b>first declared output</b> as the target
 * product (the data files list the principal product first) and every declared
 * input as a candidate limiting reactant; catalysts are not reactants.</p>
 */
public record MetricSpec(String targetProduct,
                         List<String> limitingReactants,
                         Map<String, Double> stoichiometry,
                         @Nullable String sourceReactionId)
{
    /** Coefficient tolerance used when snapping a derived coefficient to an integer. */
    private static final double INTEGER_SNAP_FRACTION = 0.02;

    public MetricSpec
    {
        if (targetProduct == null || targetProduct.isBlank())
            throw new IllegalArgumentException("MetricSpec needs a target product");
        stoichiometry = stoichiometry == null
                ? Map.of() : Map.copyOf(new LinkedHashMap<>(stoichiometry));
        limitingReactants = limitingReactants == null
                ? List.of() : List.copyOf(limitingReactants);
        Double target = stoichiometry.get(targetProduct);
        if (target == null || !(target > 0.0))
            throw new IllegalArgumentException("MetricSpec stoichiometry must contain a positive '"
                    + targetProduct + "' coefficient, got " + target);
        if (Math.abs(target - 1.0) > 1.0e-9)
            throw new IllegalArgumentException("MetricSpec stoichiometry must be normalized to a +1 '"
                    + targetProduct + "' coefficient, got " + target);
    }

    // ---------------------------------------------------------- factories ----

    /** Default spec of a reaction: first output is the target, every input is a reactant. */
    public static MetricSpec fromReaction(Reaction reaction)
    {
        return fromReaction(reaction, null);
    }

    /**
     * Spec of a reaction for an explicit target product (must be one of its
     * outputs). The other outputs, the reactants and their coefficients still
     * come from the same reaction.
     */
    public static MetricSpec fromReaction(Reaction reaction, @Nullable String targetProduct)
    {
        return fromReaction(reaction, targetProduct,
                id -> SubstanceManager.getOrFallback(id).molarMass());
    }

    /**
     * Derivation with an injected molar-mass lookup (unit tests / data packs that
     * do not load the game substance registry).
     *
     * @throws IllegalArgumentException when the reaction has no output, when the
     *         requested target is not an output, or when a participant has no
     *         usable molar mass
     */
    public static MetricSpec fromReaction(Reaction reaction, @Nullable String targetProduct,
                                          ToDoubleFunction<String> molarMassOf)
    {
        if (reaction == null) throw new IllegalArgumentException("reaction is required");
        if (reaction.outputs().isEmpty())
            throw new IllegalArgumentException("reaction '" + reaction.id() + "' has no outputs");
        if (reaction.isOperation())
            throw new IllegalArgumentException("unit operation '" + reaction.id()
                    + "' is not a stoichiometric reaction");
        if (molarMassOf == null) throw new IllegalArgumentException("molar mass lookup is required");
        String target = targetProduct == null || targetProduct.isBlank()
                ? reaction.outputs().get(0).id() : targetProduct;

        LinkedHashMap<String, Double> signed = new LinkedHashMap<>();
        for (Reaction.Amount output : reaction.outputs())
        {
            double coefficient = moles(output, molarMassOf);
            signed.merge(output.id(), coefficient, Double::sum);
        }
        for (Reaction.Amount input : reaction.inputs())
        {
            double coefficient = moles(input, molarMassOf);
            signed.merge(input.id(), -coefficient, Double::sum);
        }
        Double rawTarget = signed.get(target);
        if (rawTarget == null || !(rawTarget > 0.0))
            throw new IllegalArgumentException("reaction '" + reaction.id() + "' does not produce '"
                    + target + "' as an output (outputs=" + reaction.outputs().stream()
                    .map(Reaction.Amount::id).toList() + ")");

        // normalize by the *snapped* target coefficient: a dataset that lists one
        // mole of each participant with rounded grams must become exactly -1/+1,
        // otherwise the published indicators would shift by the data rounding
        double targetScale = snapToInteger(rawTarget);
        if (!(targetScale > 0.0)) targetScale = rawTarget;
        LinkedHashMap<String, Double> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : signed.entrySet())
        {
            normalized.put(entry.getKey(), snapToInteger(entry.getValue()) / targetScale);
        }
        // re-normalize exactly: the target coefficient must be +1 after scoring
        normalized.put(target, 1.0);

        List<String> reactants = new ArrayList<>();
        for (Reaction.Amount input : reaction.inputs())
        {
            if (!reactants.contains(input.id())) reactants.add(input.id());
        }
        return new MetricSpec(target, reactants, normalized, reaction.id());
    }

    /** First non-catalyst reaction in the registry that produces {@code productId}. */
    public static Optional<MetricSpec> forProduct(String productId)
    {
        if (productId == null || productId.isBlank()) return Optional.empty();
        List<Reaction> candidates = new ArrayList<>(ReactionRegistry.reactionsProducing(productId));
        candidates.removeIf(Reaction::isOperation);
        candidates.sort((a, b) -> a.id().compareTo(b.id()));
        for (Reaction reaction : candidates)
        {
            try
            {
                return Optional.of(fromReaction(reaction, productId));
            }
            catch (RuntimeException ignored)
            {
                // try the next reaction that produces the product
            }
        }
        return Optional.empty();
    }

    /**
     * Explicit spec. The stoichiometry is re-normalized to a {@code +1} target
     * coefficient, so callers can pass any consistent set of coefficients.
     */
    public static MetricSpec of(String targetProduct, List<String> limitingReactants,
                                Map<String, Double> signedStoichiometry, @Nullable String source)
    {
        if (signedStoichiometry == null || signedStoichiometry.isEmpty())
            throw new IllegalArgumentException("stoichiometry is required");
        Double rawTarget = signedStoichiometry.get(targetProduct);
        if (rawTarget == null || !(rawTarget > 0.0))
            throw new IllegalArgumentException("stoichiometry must contain a positive coefficient for '"
                    + targetProduct + "'");
        LinkedHashMap<String, Double> normalized = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : signedStoichiometry.entrySet())
        {
            if (entry.getValue() == null || !Double.isFinite(entry.getValue())) continue;
            normalized.put(entry.getKey(), entry.getValue() / rawTarget);
        }
        normalized.put(targetProduct, 1.0);
        return new MetricSpec(targetProduct, limitingReactants, normalized, source);
    }

    private static double moles(Reaction.Amount amount, ToDoubleFunction<String> molarMassOf)
    {
        double molarMass = molarMassOf.applyAsDouble(amount.id());
        if (!(molarMass > 0.0) || !Double.isFinite(molarMass))
            throw new IllegalArgumentException("no molar mass for '" + amount.id() + "'");
        return amount.grams() / molarMass;
    }

    private static double snapToInteger(double value)
    {
        double rounded = Math.rint(value);
        return Math.abs(value - rounded) <= INTEGER_SNAP_FRACTION * Math.max(1.0e-12, Math.abs(value))
                ? rounded : value;
    }

    // ------------------------------------------------------------- access ----

    /** Signed coefficient (reactants negative, products positive); 0 when absent. */
    public double coefficient(String substanceId)
    {
        return stoichiometry.getOrDefault(substanceId, 0.0);
    }

    /** Positive stoichiometric coefficient of the target product (always 1). */
    public double targetCoefficient()
    {
        return coefficient(targetProduct);
    }

    /** Positive coefficient of a reactant as written; 0 when it is not a reactant. */
    public double reactantCoefficient(String substanceId)
    {
        return -Math.min(0.0, coefficient(substanceId));
    }

    /**
     * The plant's limiting reactant: the candidate reactant with the smallest
     * {@code initial moles / coefficient} (the one that would run out first).
     * Falls back to the first candidate when the initial inventory is unavailable.
     */
    public String limitingReactant(@Nullable Map<String, Double> initialMoles)
    {
        String best = null;
        double bestRatio = Double.POSITIVE_INFINITY;
        for (String reactant : limitingReactants)
        {
            double coefficient = reactantCoefficient(reactant);
            if (!(coefficient > 0.0)) continue;
            double initial = initialMoles == null ? 0.0 : initialMoles.getOrDefault(reactant, 0.0);
            double ratio = initial / coefficient;
            if (best == null || ratio < bestRatio)
            {
                best = reactant;
                bestRatio = ratio;
            }
        }
        if (best != null) return best;
        return limitingReactants.isEmpty() ? targetProduct : limitingReactants.get(0);
    }

    /** Human-readable summary for the command/panel. */
    public String describe()
    {
        return String.format(Locale.ROOT, "target=%s limiting=%s reaction=%s",
                targetProduct, String.join(",", limitingReactants),
                sourceReactionId == null ? "custom" : sourceReactionId);
    }

    @Override
    public String toString()
    {
        return "MetricSpec[" + describe() + "]";
    }

    /**
     * Shared per-plant target. One instance is created per compiled flowsheet:
     * the CSTR reports the reaction it runs, the flashes read the spec for their
     * target-species metrics. An explicit {@link #configure(MetricSpec)} wins
     * over the automatic derivation (GUI/command/API hook).
     */
    public static final class Context
    {
        private volatile MetricSpec spec;
        private volatile String observedReactionId;
        private volatile String sourceDevice = "";
        private volatile List<String> catalystIds = List.of();
        private volatile boolean explicit;

        /** The current spec, or null while no reaction has been observed. */
        public MetricSpec spec()
        {
            return spec;
        }

        /** Explicit target, lasting for the lifetime of this compiled plant. */
        public void configure(MetricSpec configured)
        {
            spec = configured;
            explicit = configured != null;
            observedReactionId = configured == null ? null : configured.sourceReactionId();
            sourceDevice = "";
            catalystIds = List.of();
        }

        public boolean isExplicit()
        {
            return explicit;
        }

        /** Catalyst substance ids of the observed reaction (display only). */
        public List<String> catalystIds()
        {
            return catalystIds;
        }

        /**
         * Observes the reactions a reactor currently runs. The first eligible
         * reaction of the first reactor (registry order, deterministic) defines
         * the plant's target unless an explicit spec was configured.
         */
        public void observe(String deviceId, List<Reaction> eligible)
        {
            if (eligible == null || eligible.isEmpty() || explicit) return;
            if (!sourceDevice.isEmpty() && !sourceDevice.equals(deviceId)) return;
            Reaction chosen = eligible.get(0);
            if (chosen.id().equals(observedReactionId)) return;
            MetricSpec derived;
            try
            {
                derived = MetricSpec.fromReaction(chosen);
            }
            catch (RuntimeException ignored)
            {
                return;
            }
            spec = derived;
            observedReactionId = chosen.id();
            sourceDevice = deviceId == null ? "" : deviceId;
            LinkedHashSet<String> catalysts = new LinkedHashSet<>();
            for (Reaction.Catalyst catalyst : chosen.catalystSpecs()) catalysts.add(catalyst.id());
            for (Reaction.Amount catalyst : chosen.catalysts()) catalysts.add(catalyst.id());
            catalystIds = List.copyOf(catalysts);
        }
    }
}
