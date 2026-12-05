package com.chemical.reaction;

import java.util.List;
import java.util.Map;

/**
 * A data-driven chemical reaction or unit operation.
 *
 * <pre>
 * {
 *   "id": "esterification",
 *   "inputs":  [{"id": "ethanol", "grams": 46.0, "min_purity": 0.8}],
 *   "catalysts": [{"id": "sulfuric_acid", "grams": 1.0, "min_purity": 0.9}],
 *   "vessel_flags": ["REACTOR"], "min_temperature": 60,
 *   "duration_ticks": 1200,
 *   "outputs": [{"id": "ethyl_acetate", "grams": 88.0, "purity": 0.9}],
 *   "kinetics": {"solver": "ode", "rate_constant_per_s": 0.002,
 *                "activation_energy_kj_per_mol": 50,
 *                "reversible": true, "keq": 4.0,
 *                "orders": {"ethanol": 1, "acetic_acid": 1}}
 * }
 * </pre>
 *
 * <p>{@code min_purity} gates a stoichiometric input on its assay (0..1), which
 * is how "concentrated vs dilute acid" and reagent grade are modelled.
 * {@code purity} sets the assay of an output (products are not automatically
 * pure).</p>
 *
 * <p>Output route: {@code container} (default), {@code neighbor} (vessel next
 * door), {@code leak} (into the world / a collecting neighbour).</p>
 *
 * <p>{@code op}: {@code none} (continuous ODE chemistry), {@code filter},
 * {@code extract}, {@code distill}, {@code recrystallize}, {@code dissolve},
 * {@code cool_crystallize}, {@code refine}. The unit operations are not
 * integrated: the engine accumulates their {@code duration_ticks} and runs the
 * operation once per period.</p>
 *
 * <p>Chemistry is integrated continuously by the ODE kernel. {@code kinetics}
 * therefore is mandatory for every {@code op == "none"} entry and must declare
 * {@code solver = "ode"}; a reaction without it is rejected by the registry
 * (the legacy one-shot path no longer exists). {@code enthalpy_kj_per_mol} is
 * the reaction enthalpy as written (kJ/mol, negative is exothermic); the
 * kernel turns it into a heat source.</p>
 *
 * <p><b>Channels (P3.6-2).</b> A reaction may declare an optional
 * {@code channels} array. Every channel carries its own stoichiometry,
 * catalysts, ODE kinetics, enthalpy and an environment window
 * ({@link ChannelConditions}: solvent ids, pH, functional groups, temperature,
 * catalyst activity/poisoning and phase). When channels are declared the
 * top-level {@code inputs}/{@code outputs}/{@code catalysts}/{@code kinetics}
 * must stay empty: the channels are the only kinetic steps, and all channels
 * that qualify at the same time are integrated together in one ODE network so
 * the product distribution is decided by their competing rates (never by a
 * fixed split). A reaction without channels is the legacy single-channel
 * reaction and behaves exactly as before.</p>
 */
public record Reaction(
        String id,
        String nameEn,
        String nameZh,
        String op,
        List<Amount> inputs,
        List<Amount> catalysts,
        List<String> vesselFlags,
        double minTemperature,
        double maxTemperature,
        boolean requiresHeat,
        boolean requiresStir,
        boolean requiresSealed,
        int durationTicks,
        double enthalpyKj,
        Kinetics kinetics,
        Condition conditions,
        List<Amount> outputs,
        int priority,
        List<Catalyst> catalystSpecs,
        List<Channel> channels
)
{
    public Reaction
    {
        catalysts = catalysts == null ? List.of() : List.copyOf(catalysts);
        catalystSpecs = catalystSpecs == null ? List.of() : List.copyOf(catalystSpecs);
        inputs = inputs == null ? List.of() : List.copyOf(inputs);
        outputs = outputs == null ? List.of() : List.copyOf(outputs);
        vesselFlags = vesselFlags == null ? List.of() : List.copyOf(vesselFlags);
        channels = channels == null ? List.of() : List.copyOf(channels);
    }

    /**
     * Pre-P3.6-2 shape without channels: the reaction stays a single-channel
     * entry, so old programmatic call sites keep compiling and behaving the
     * same.
     */
    public Reaction(String id, String nameEn, String nameZh, String op,
                    List<Amount> inputs, List<Amount> catalysts, List<String> vesselFlags,
                    double minTemperature, double maxTemperature,
                    boolean requiresHeat, boolean requiresStir, boolean requiresSealed,
                    int durationTicks, double enthalpyKj, Kinetics kinetics, Condition conditions,
                    List<Amount> outputs, int priority, List<Catalyst> catalystSpecs)
    {
        this(id, nameEn, nameZh, op, inputs, catalysts, vesselFlags, minTemperature, maxTemperature,
                requiresHeat, requiresStir, requiresSealed, durationTicks, enthalpyKj, kinetics,
                conditions, outputs, priority, catalystSpecs, List.of());
    }

    /** True when the reaction declares channels instead of one implicit channel. */
    public boolean hasChannels()
    {
        return !channels.isEmpty();
    }

    /** Integration family. The legacy one-shot engine was removed in P2; only ODE remains. */
    public enum Solver
    {
        ODE
    }

    /**
     * Continuous kinetics of a reaction.
     *
     * @param k0       rate constant at the 298.15 K reference, 1/s
     * @param eaKj     Arrhenius activation energy, kJ/mol
     * @param reversible true when the reverse elementary step runs
     * @param keq      concentration equilibrium constant at 298.15 K
     * @param orders   explicit rate-law exponents by substance id (may be empty)
     * @param solver   integration family, always {@link Solver#ODE}
     */
    public record Kinetics(double k0, double eaKj, boolean reversible, double keq,
                           Map<String, Integer> orders, Solver solver)
    {
        /** Compatibility constructor used by the ODE kernel and content packs. */
        public Kinetics
        {
            orders = orders == null ? Map.of() : Map.copyOf(orders);
            solver = solver == null ? Solver.ODE : solver;
        }
    }

    /**
     * Optional pH / pressure window in which the reaction can run. Absent means
     * "any pH / any pressure".
     */
    public record Condition(double minPh, double maxPh, double minPressureKpa, double maxPressureKpa)
    {
    }

    /** {@code purity} = required minimum assay for inputs/catalysts, result assay for outputs; {@code maxPurity} bounds inputs. */
    public record Amount(String id, double grams, double purity, double maxPurity, String route)
    {
    }

    /**
     * One catalyst charge with optional deactivation kinetics (JSON fields
     * {@code deactivation_rate_per_s}, {@code deactivation_energy_kj_per_mol},
     * {@code rate_order}).
     *
     * <p>The ODE kernel multiplies the reaction rate by {@code C_cat^rateOrder}
     * and decays the charge first-order, {@code dn/dt = -k_d(T) C V} with
     * {@code k_d(T) = deactivationRatePerS * exp(-Ea/R (1/T - 1/298.15))}
     * anchored at the 298.15 K reference (same anchoring as the reaction
     * rate constant).</p>
     *
     * @param id                     substance id
     * @param grams                  charge mass (g)
     * @param purity                 minimum assay (0..1)
     * @param deactivationRatePerS   first-order deactivation rate at 298.15 K (1/s)
     * @param deactivationEaKj       activation energy of the deactivation (kJ/mol)
     * @param rateOrder              rate-law exponent of the catalyst concentration
     */
    public record Catalyst(String id, double grams, double purity,
                           double deactivationRatePerS, double deactivationEaKj, int rateOrder)
    {
        /** Defaults applied when the JSON entry omits the optional fields. */
        public static final double DEFAULT_DEACTIVATION_RATE_PER_S = 1.0e-5;
        public static final double DEFAULT_DEACTIVATION_EA_KJ = 80.0;
        public static final int DEFAULT_RATE_ORDER = 1;

        /** Stable catalyst: no declared deactivation uses the (negligible) data default. */
        public Catalyst(String id, double grams, double purity)
        {
            this(id, grams, purity, DEFAULT_DEACTIVATION_RATE_PER_S,
                    DEFAULT_DEACTIVATION_EA_KJ, DEFAULT_RATE_ORDER);
        }
    }

    /** Catalyst spec by substance id, or null when the reaction does not use it. */
    public Catalyst catalystSpec(String substanceId)
    {
        for (Catalyst catalyst : catalystSpecs)
            if (catalyst.id().equals(substanceId)) return catalyst;
        return null;
    }

    /**
     * True when every forward input is present in {@code masses} (substance id
     * to grams). The ODE kernel derives the rate from concentrations, so the
     * legacy purity gate is deliberately not applied here.
     */
    public boolean forwardInputsPresent(Map<String, Double> masses)
    {
        for (Amount input : inputs)
            if (massOf(masses, input.id()) <= 1e-12) return false;
        return true;
    }

    /**
     * True when a reversible reaction can be driven from its product side:
     * every declared output is present, so the reverse elementary step has its
     * reactants. The forward rate is then zero (its reactants are absent) until
     * the reverse step has produced them.
     */
    public boolean productSidePresent(Map<String, Double> masses)
    {
        if (kinetics == null || !kinetics.reversible() || outputs.isEmpty()) return false;
        for (Amount output : outputs)
            if (massOf(masses, output.id()) <= 1e-12) return false;
        return true;
    }

    private static double massOf(Map<String, Double> masses, String substanceId)
    {
        if (masses == null) return 0.0;
        Double mass = masses.get(substanceId);
        return mass == null ? 0.0 : mass;
    }

    public boolean requiresFlag(String flag)
    {
        return vesselFlags.contains(flag);
    }

    /** True for the seven unit operations (op != none), which run on their own tick path. */
    public boolean isOperation()
    {
        return op != null && !"none".equalsIgnoreCase(op);
    }

    /**
     * One independent reaction channel of a multi-channel reaction.
     *
     * <p>A channel is self-contained: its own stoichiometry
     * ({@code inputs}/{@code outputs}), catalyst charge, ODE kinetics, enthalpy
     * and environment window. Channels of the same reaction do not inherit
     * each other's data; the parent reaction only contributes the shared
     * vessel/flag/gross-temperature gates. Two channels may consume the same
     * substrate and produce different products, or feed each other (an
     * intermediate produced by one channel is a valid input of another).</p>
     *
     * <p>Channel data is compiled into the same ODE network as a normal
     * reaction: each eligible channel becomes its own kinetic step, so the
     * observed product distribution follows the rate laws. Nothing in this
     * record fixes a selectivity.</p>
     *
     * <p>JSON shape (the parent reaction must then leave
     * {@code inputs}/{@code outputs}/{@code catalysts}/{@code kinetics} out):</p>
     *
     * <pre>
     * "channels": [
     *   {
     *     "id": "acid", "name_en": "Acid channel", "name_zh": "酸通道",
     *     "inputs":  [{"id": "ethanol", "grams": 46.0}],
     *     "outputs": [{"id": "ethene", "grams": 28.0},
     *                 {"id": "water", "grams": 18.0}],
     *     "catalysts": [{"id": "sulfuric_acid", "grams": 1.0}],
     *     "kinetics": {"solver": "ode", "rate_constant_per_s": 0.01,
     *                  "activation_energy_kj_per_mol": 90,
     *                  "orders": {"ethanol": 1}},
     *     "enthalpy_kj_per_mol": 45.0,
     *     "conditions": {"solvents": ["water"], "ph_range": [0, 3],
     *                    "functional_groups": ["hydroxyl"],
     *                    "temperature_c": [120, 220],
     *                    "min_catalyst_activity": 0.25,
     *                    "poison_ids": ["sulfur"], "regeneration_ids": ["hydrogen"],
     *                    "phase": "aqueous"}
     *   }
     * ]
     * </pre>
     */
    public record Channel(
            String id,
            String nameEn,
            String nameZh,
            List<Amount> inputs,
            List<Amount> outputs,
            List<Catalyst> catalysts,
            Kinetics kinetics,
            double enthalpyKj,
            ChannelConditions conditions
    )
    {
        public Channel
        {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("channel id must not be blank");
            nameEn = nameEn == null || nameEn.isBlank() ? id : nameEn;
            nameZh = nameZh == null || nameZh.isBlank() ? nameEn : nameZh;
            inputs = inputs == null ? List.of() : List.copyOf(inputs);
            outputs = outputs == null ? List.of() : List.copyOf(outputs);
            catalysts = catalysts == null ? List.of() : List.copyOf(catalysts);
            conditions = conditions == null ? ChannelConditions.ANY : conditions;
        }

        /** True when the channel's reverse elementary step may run. */
        public boolean reversible()
        {
            return kinetics != null && kinetics.reversible();
        }

        /** True when every forward input of the channel is present in {@code masses}. */
        public boolean forwardInputsPresent(Map<String, Double> masses)
        {
            for (Amount input : inputs)
                if (massOf(masses, input.id()) <= 1e-12) return false;
            return true;
        }

        /** True when a reversible channel has its whole product side present. */
        public boolean productSidePresent(Map<String, Double> masses)
        {
            if (!reversible() || outputs.isEmpty()) return false;
            for (Amount output : outputs)
                if (massOf(masses, output.id()) <= 1e-12) return false;
            return true;
        }

        /** Mass of one batch of the channel's declared products, grams. */
        public double totalOutputGrams()
        {
            double total = 0;
            for (Amount output : outputs) total += output.grams();
            return total;
        }
    }

    /**
     * Environment window of one channel. Absent values impose no constraint:
     * the {@link #ANY} instance behaves like a legacy single-channel reaction
     * whose conditions are decided by the parent reaction only.
     *
     * <p>Semantics (all declared items must hold at the same time):</p>
     * <ul>
     *   <li>{@code solventIds}: at least one of these substances is present in
     *       the vessel (a declared solvent medium);</li>
     *   <li>{@code minPh}/{@code maxPh}: aqueous pH window (a channel with a
     *       real window never qualifies in a non-aqueous system);</li>
     *   <li>{@code functionalGroups}: every tag is declared (as
     *       {@code functional_groups}) on at least one channel input that is
     *       present, so a channel can require e.g. an aromatic substrate;</li>
     *   <li>{@code minTemperature}/{@code maxTemperature}: extra temperature
     *       window, degrees Celsius, intersected with the parent reaction's;</li>
     *   <li>{@code minCatalystActivity}: minimum remaining fraction (0..1) of
     *       every declared channel catalyst charge (deactivation-aware);</li>
     *   <li>{@code poisonIds}/{@code regenerationIds}: a present poison blocks
     *       the channel unless one of the regeneration substances is present
     *       (channel-level catalyst poisoning/regeneration);</li>
     *   <li>{@code phase}: dominant phase of the vessel contents must match
     *       ({@code AQUEOUS} = liquid phase with water present).</li>
     * </ul>
     */
    public record ChannelConditions(
            List<String> solventIds,
            double minPh,
            double maxPh,
            List<String> functionalGroups,
            double minTemperature,
            double maxTemperature,
            double minCatalystActivity,
            List<String> poisonIds,
            List<String> regenerationIds,
            Phase phase
    )
    {
        /** Dominant phase a channel can require. */
        public enum Phase
        {
            ANY,
            LIQUID,
            GAS,
            SOLID,
            AQUEOUS
        }

        /** Lowest possible temperature in degrees Celsius (an unset lower bound). */
        public static final double MIN_TEMPERATURE_C = -273.15;
        /** Highest possible temperature in degrees Celsius (an unset upper bound). */
        public static final double MAX_TEMPERATURE_C = Double.MAX_VALUE;

        /** Neutral window: no solvent/pH/functional-group/temperature/phase constraint. */
        public static final ChannelConditions ANY = new ChannelConditions(
                List.of(), 0.0, 14.0, List.of(), MIN_TEMPERATURE_C, MAX_TEMPERATURE_C,
                0.0, List.of(), List.of(), Phase.ANY);

        public ChannelConditions
        {
            solventIds = solventIds == null ? List.of() : List.copyOf(solventIds);
            functionalGroups = functionalGroups == null ? List.of() : List.copyOf(functionalGroups);
            poisonIds = poisonIds == null ? List.of() : List.copyOf(poisonIds);
            regenerationIds = regenerationIds == null ? List.of() : List.copyOf(regenerationIds);
            phase = phase == null ? Phase.ANY : phase;
        }

        /** True when a non-trivial pH window is declared. */
        public boolean restrictsPh()
        {
            return minPh > 0.0 || maxPh < 14.0;
        }

        /** True when a non-trivial temperature window is declared. */
        public boolean restrictsTemperature()
        {
            return minTemperature > MIN_TEMPERATURE_C || maxTemperature < MAX_TEMPERATURE_C;
        }
    }
}
