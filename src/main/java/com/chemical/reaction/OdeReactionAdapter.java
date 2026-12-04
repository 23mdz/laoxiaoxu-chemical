package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.ThermoRegistry;
import com.chemical.container.IChemicalContainer;
import com.chemical.sim.ChemSolver;
import com.chemical.sim.Derivatives;
import com.chemical.sim.RateModel;
import com.chemical.sim.ReactionNetwork;
import com.chemical.sim.ReactionSpec;
import com.chemical.sim.Rk4Solver;
import com.chemical.sim.SimState;
import com.chemical.sim.SimulationInput;
import com.chemical.sim.Species;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Adapter between the Minecraft container and the pure simulation kernel.
 *
 * <p>It assembles <b>all</b> eligible ODE reactions into one dense network and
 * integrates them together, so main and side reactions advance simultaneously
 * and each rate can be mapped back to its reaction id for the panel. The
 * dropping funnel contributes a continuous source term through
 * {@link SimulationInput#setInjection(int, double, double)}; its reservoir is
 * not dripped into the container by the block entity any more.</p>
 *
 * <p>All unit conversions happen here: grams -> mol, mL -> L, °C -> K, and
 * result rates back to mol/tick. The kernel itself has no Minecraft types.</p>
 *
 * <p>The compiled kernel (species list, stoichiometric matrix, solver and its
 * scratch arrays) is cached per reactor and rebuilt only when the set of
 * species or reactions changes. Rebuilding it on every step cost roughly two
 * orders of magnitude more than the integration itself.</p>
 */
public final class OdeReactionAdapter
{
    /** Integration window per engine tick (10 game ticks = 0.5 s). */
    public static final double DT_SECONDS = 0.5;
    private static final double TICKS_PER_SECOND = 20.0;
    private static final double AMBIENT_K = com.chemical.ChemConstants.STANDARD_TEMPERATURE_K;
    private static final double HEAT_LOSS_W_PER_K = 1.5;
    private static final double EXCHANGER_UA_W_PER_K = 200.0;

    private OdeReactionAdapter()
    {
    }

    /** Compiled kernel for one reactor; reused until the content set changes. */
    public static final class KernelCache
    {
        String key;
        List<Species> species;
        Map<String, Integer> index;
        List<String> specIds;
        SimState state;
        SimulationInput input;
        ChemSolver solver;
        /** Compiled network/solver scratch for the derivative-only rate API. */
        ReactionNetwork network;
        Derivatives derivatives;
        double[] rateMoles;
        double[] rateDerivatives;
    }

    /** Bumped by {@link #clearCache()} so a data reload invalidates every kernel. */
    private static volatile int dataVersion;

    /** Per-step result for diagnostics / panel. */
    public record OdeResult(double conversion, double dtPerTickK, String primaryId,
                            Map<String, Double> ratesMolPerTick, int rejectedSteps, int minStepHits)
    {
    }

    public static boolean supports(Reaction reaction)
    {
        // P2: every op == "none" reaction carries ODE kinetics; the engine only
        // integrates chemistry through this adapter (no legacy fallback)
        return reaction.kinetics() != null
                && reaction.kinetics().solver() == Reaction.Solver.ODE;
    }

    /** Invalidates every cached kernel (data reload). */
    public static void clearCache()
    {
        dataVersion++;
    }

    /**
     * Advances all given ODE reactions by {@link #DT_SECONDS}.
     *
     * @param container   reactor contents
     * @param reactions   eligible ODE reactions (already gated by flags/temperature/conditions)
     * @param primary     the reaction whose conversion drives the progress bar
     * @param heaterPowerW machine/heater power
     * @param coolantTempK coolant inlet temperature
     * @param coolantFlowLps coolant flow
     * @param dosing      dropping-funnel reservoir, may be null
     * @param doseMlPerTick funnel rate
     * @param limitingReference one-element array holding the initial limiting moles (diagnostic)
     * @param cache       reactor-owned kernel cache (may be null for one-off calls)
     */
    public static OdeResult step(IChemicalContainer container, List<Reaction> reactions, Reaction primary,
                                 double heaterPowerW, double coolantTempK, double coolantFlowLps,
                                 IChemicalContainer dosing, double doseMlPerTick,
                                 double[] limitingReference, KernelCache cache)
    {
        if (reactions.isEmpty() || primary == null) return null;

        Set<String> ids = new LinkedHashSet<>(container.getContents().keySet());
        for (Reaction reaction : reactions)
        {
            for (Reaction.Amount input : reaction.inputs()) ids.add(input.id());
            for (Reaction.Amount output : reaction.outputs()) ids.add(output.id());
            // catalysts are rate-law species (and deactivate), so they need a slot
            // in the network even when they are not a stoichiometric participant
            for (Reaction.Catalyst catalyst : reaction.catalystSpecs()) ids.add(catalyst.id());
        }
        ids.removeIf(id -> SubstanceManager.get(id).isEmpty());
        // a one-species network is legitimate: a pseudo reaction such as
        // evaporate_water consumes its only reactant and produces nothing
        if (ids.isEmpty()) return null;

        KernelCache kernel = cache == null ? new KernelCache() : cache;
        String key = kernelKey(ids, reactions);
        if (!key.equals(kernel.key)) rebuild(kernel, key, ids, reactions);
        if (kernel.solver == null) return null;

        SimState state = kernel.state;
        state.setVolumeL(Math.max(0.001, container.getTotalVolume() / 1000.0));
        for (var entry : kernel.index.entrySet())
        {
            Substance substance = SubstanceManager.getOrFallback(entry.getKey());
            double grams = container.getMass(entry.getKey());
            state.setMoles(entry.getValue(), substance.molarMass() > 0 ? grams / substance.molarMass() : 0);
        }
        state.setTemperatureK(container.getTemperature() + 273.15);
        double beforeT = state.temperatureK();

        SimulationInput input = kernel.input;
        input.clear();
        input.setHeaterPowerW(Math.max(0, heaterPowerW));
        input.setAmbientTemperatureK(AMBIENT_K);
        input.setHeatLossWPerK(HEAT_LOSS_W_PER_K);
        input.setCoolantInletTemperatureK(coolantTempK);
        input.setCoolantFlowLPerS(coolantFlowLps);
        input.setHeatExchangerUAWPerK(EXCHANGER_UA_W_PER_K);
        // pressure coupling: the container is the source of truth for the extra
        // pressure (an adjacent compressor writes it while the vessel is sealed);
        // the gas pressure carried by the contents themselves is added by
        // Derivatives from n R T / V
        input.setPressureBoostKpa(Math.max(0.0, container.getPressureBoostKpa()));

        boolean injecting = dosing != null && doseMlPerTick > 0 && !dosing.isEmpty();
        if (injecting)
            fillInjection(input, dosing, doseMlPerTick, container, kernel.index);

        // limiting-reactant reference for the primary reaction
        double limiting = Double.POSITIVE_INFINITY;
        int limitingIndex = -1;
        for (Reaction.Amount amount : primary.inputs())
        {
            Integer slot = kernel.index.get(amount.id());
            if (slot == null) continue;
            int i = slot;
            double coefficient = amount.grams() / SubstanceManager.getOrFallback(amount.id()).molarMass();
            if (coefficient <= 0) continue;
            double batches = state.moles(i) / coefficient;
            if (batches < limiting)
            {
                limiting = batches;
                limitingIndex = i;
            }
        }
        if (limitingReference != null && limitingReference[0] <= 0 && Double.isFinite(limiting))
            limitingReference[0] = Math.max(0, limiting);

        kernel.solver.step(state, input, DT_SECONDS);
        double afterT = state.temperatureK();

        // write the continuous state back into the game container (purity preserved)
        for (var entry : kernel.index.entrySet())
        {
            String id = entry.getKey();
            double purity = container.getPurity(id);
            double current = container.getMass(id);
            if (current > 1e-12) container.extract(id, current);
            double target = state.moles(entry.getValue()) * SubstanceManager.getOrFallback(id).molarMass();
            if (target > 1e-12)
            {
                container.insert(id, target);
                container.setPurity(id, purity);
            }
        }
        container.setTemperature(com.chemical.ChemConstants.clampTemperature(
                state.temperatureK() - com.chemical.ChemConstants.KELVIN_OFFSET));
        // output assay: the ODE state does not carry purity, so apply the
        // declared output purity as an upper bound when it is lower
        for (Reaction reaction : reactions)
            for (Reaction.Amount output : reaction.outputs())
                if (output.purity() > 0 && container.getPurity(output.id()) > output.purity())
                    container.setPurity(output.id(), output.purity());

        if (injecting) subtractInjected(dosing, input, kernel.index);

        Map<String, Double> rates = new LinkedHashMap<>();
        double[] kernelRates = kernel.solver.lastRates();
        double volume = state.volumeL();
        for (int i = 0; i < kernel.specIds.size() && i < kernelRates.length; i++)
        {
            // kernel rate is mol/(L s); multiply by V and 0.05 s/tick
            rates.merge(kernel.specIds.get(i), kernelRates[i] * volume * 0.05, Double::sum);
        }

        double conversion = 0.0;
        if (limitingReference != null && limitingReference[0] > 0 && limitingIndex >= 0)
        {
            double coefficient = 0;
            for (Reaction.Amount amount : primary.inputs())
            {
                if (kernel.index.get(amount.id()) == limitingIndex)
                {
                    coefficient = amount.grams() / SubstanceManager.getOrFallback(amount.id()).molarMass();
                    break;
                }
            }
            if (coefficient > 0)
            {
                double remaining = state.moles(limitingIndex) / coefficient;
                conversion = Math.max(0.0, Math.min(1.0, 1.0 - remaining / limitingReference[0]));
            }
        }

        Rk4Solver rk = (Rk4Solver) kernel.solver.solver();
        return new OdeResult(conversion, (afterT - beforeT) * (1.0 / DT_SECONDS) * 0.05,
                primary.id(), rates, rk.rejectedSteps(), rk.minStepHits());
    }

    /**
     * Derivative-only evaluation of the same compiled ODE network: returns the
     * <strong>net species production rates in mol/s</strong> at the given
     * temperature and pressure, without advancing any state.
     *
     * <p>This is the hook the continuous unit operations (CSTR) use to obtain
     * reaction rates at a substep state without duplicating the kernel: the
     * eligible reaction list is compiled exactly like
     * {@link #step(IChemicalContainer, List, Reaction, double, double, double,
     * IChemicalContainer, double, double[], KernelCache)} (reversible pairs,
     * catalysts, deactivation and gas-activity pressure coupling all included).
     * Nothing is written back into {@code container}; the caller owns the
     * integration.</p>
     *
     * <p>The container supplies the molar amounts (through mass) and the liquid
     * volume used for concentrations. The catalyst deactivation terms are part
     * of the returned rate, so a CSTR holdup ages its catalyst too.</p>
     *
     * @param container         current composition source (read-only here)
     * @param reactions         eligible ODE reactions, already gated by the caller
     * @param temperatureK      evaluation temperature, K
     * @param pressureBoostKpa  extra pressure from a compressor, kPa (>= 0)
     * @param cache             caller-owned compiled kernel (may be null)
     * @return species id -&gt; net production rate, mol/s (empty when nothing runs)
     */
    public static Map<String, Double> ratesMolPerSecond(IChemicalContainer container,
                                                        List<Reaction> reactions,
                                                        double temperatureK,
                                                        double pressureBoostKpa,
                                                        KernelCache cache)
    {
        if (container == null || reactions == null || reactions.isEmpty()) return Map.of();
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0) return Map.of();

        Set<String> ids = new LinkedHashSet<>(container.getContents().keySet());
        for (Reaction reaction : reactions)
        {
            for (Reaction.Amount input : reaction.inputs()) ids.add(input.id());
            for (Reaction.Amount output : reaction.outputs()) ids.add(output.id());
            for (Reaction.Catalyst catalyst : reaction.catalystSpecs()) ids.add(catalyst.id());
        }
        ids.removeIf(id -> SubstanceManager.get(id).isEmpty());
        if (ids.isEmpty()) return Map.of();

        KernelCache kernel = cache == null ? new KernelCache() : cache;
        String key = kernelKey(ids, reactions);
        if (!key.equals(kernel.key)) rebuild(kernel, key, ids, reactions);
        if (kernel.solver == null || kernel.network == null) return Map.of();

        double volumeL = Math.max(0.001, container.getTotalVolume() / 1000.0);
        double[] moles = kernel.rateMoles;
        java.util.Arrays.fill(moles, 0.0);
        for (var entry : kernel.index.entrySet())
        {
            double grams = container.getMass(entry.getKey());
            Substance substance = SubstanceManager.getOrFallback(entry.getKey());
            moles[entry.getValue()] = substance.molarMass() > 0 ? grams / substance.molarMass() : 0.0;
        }

        SimulationInput input = kernel.input;
        input.clear();
        input.setHeaterPowerW(0.0);
        input.setAmbientTemperatureK(AMBIENT_K);
        input.setHeatLossWPerK(0.0);
        input.setCoolantInletTemperatureK(AMBIENT_K);
        input.setCoolantFlowLPerS(0.0);
        input.setHeatExchangerUAWPerK(0.0);
        input.setPressureBoostKpa(Math.max(0.0, pressureBoostKpa));

        double[] dMoles = kernel.rateDerivatives;
        kernel.derivatives.evaluate(kernel.network, moles, temperatureK, volumeL, input, dMoles);

        String[] speciesIds = kernel.network.speciesIds();
        Map<String, Double> rates = new LinkedHashMap<>();
        for (int index = 0; index < speciesIds.length && index < dMoles.length; index++)
        {
            double rate = dMoles[index];
            if (!Double.isFinite(rate) || rate == 0.0) continue;
            rates.put(speciesIds[index], rate);
        }
        return rates;
    }

    /** Identity of a compiled kernel: species set + reaction set + data version. */
    private static String kernelKey(Set<String> ids, List<Reaction> reactions)
    {
        List<String> sortedIds = new ArrayList<>(ids);
        Collections.sort(sortedIds);
        List<String> sortedReactions = new ArrayList<>(reactions.size());
        for (Reaction reaction : reactions) sortedReactions.add(reaction.id());
        Collections.sort(sortedReactions);
        StringBuilder key = new StringBuilder(64);
        key.append(dataVersion).append('|');
        for (String id : sortedIds) key.append(id).append(',');
        key.append('|');
        for (String id : sortedReactions) key.append(id).append(',');
        return key.toString();
    }

    /** Recompiles species, stoichiometry, solver and scratch state for a new key. */
    private static void rebuild(KernelCache kernel, String key, Set<String> ids, List<Reaction> reactions)
    {
        kernel.key = key;
        kernel.solver = null;
        List<String> sortedIds = new ArrayList<>(ids);
        Collections.sort(sortedIds);
        List<Species> species = new ArrayList<>(sortedIds.size());
        Map<String, Integer> index = new LinkedHashMap<>();
        for (String id : sortedIds)
        {
            Substance substance = SubstanceManager.getOrFallback(id);
            double cpMass = ThermoRegistry.specificHeat(id, substance.state());
            species.add(new Species(id, substance.molarMass(),
                    Math.max(1e-6, cpMass * substance.molarMass()),
                    substance.state() == SubstanceState.GAS));
            index.put(id, index.size());
        }
        List<ReactionSpec> specs = new ArrayList<>();
        List<String> specIds = new ArrayList<>();
        Set<String> gasIds = new LinkedHashSet<>();
        for (Species compiled : species)
            if (compiled.gas()) gasIds.add(compiled.id());
        for (Reaction reaction : reactions)
        {
            ReactionSpec forward = specOf(reaction, false, index.keySet(), gasIds);
            if (forward != null)
            {
                specs.add(forward);
                specIds.add(reaction.id());
            }
            if (reaction.kinetics().reversible() && !reaction.outputs().isEmpty())
            {
                ReactionSpec reverse = specOf(reaction, true, index.keySet(), gasIds);
                if (reverse != null)
                {
                    specs.add(reverse);
                    specIds.add(reaction.id() + "_reverse");
                }
            }
        }
        if (specs.isEmpty()) return;
        ReactionNetwork network = new ReactionNetwork(species, specs);
        ChemSolver solver = new ChemSolver(network,
                new Rk4Solver(network.speciesCount(), network.reactionCount()));
        kernel.species = species;
        kernel.index = index;
        kernel.specIds = specIds;
        kernel.solver = solver;
        kernel.state = solver.newState(1.0);
        kernel.input = solver.newInput();
        // derivative-only scratch (rates API); never used by the integrator path
        kernel.network = network;
        kernel.derivatives = new Derivatives(network.speciesCount(), network.reactionCount());
        kernel.rateMoles = new double[network.speciesCount()];
        kernel.rateDerivatives = new double[network.speciesCount()];
    }

    /**
     * Builds a ReactionSpec from the JSON reaction, optionally the reversed
     * elementary step.
     *
     * @param known  species ids compiled into the network; catalyst entries that
     *               do not resolve to a substance are dropped so a bad data pack
     *               cannot break the whole reactor
     * @param gasIds species that use the gas-activity rate law (needed for the
     *               concentration-to-activity equilibrium conversion)
     */
    private static ReactionSpec specOf(Reaction reaction, boolean reverse, Set<String> known,
                                       Set<String> gasIds)
    {
        Reaction.Kinetics kinetics = reaction.kinetics();
        Map<String, Double> reactants = new LinkedHashMap<>();
        Map<String, Double> products = new LinkedHashMap<>();
        for (Reaction.Amount input : reaction.inputs())
            reactants.merge(input.id(),
                    input.grams() / SubstanceManager.getOrFallback(input.id()).molarMass(), Double::sum);
        for (Reaction.Amount output : reaction.outputs())
            products.merge(output.id(),
                    output.grams() / SubstanceManager.getOrFallback(output.id()).molarMass(), Double::sum);
        // a pseudo reaction (evaporation / drying) has no products: it only
        // consumes its inputs, so products may be empty. A source reaction with
        // no reactants is still rejected (its rate law would be constant).
        if (reactants.isEmpty()) return null;
        if (reverse && products.isEmpty()) return null;

        // net gas moles of the forward step, needed to convert the data K_c into
        // the activity-based equilibrium constant the kernel reproduces
        double deltaNuGas = 0;
        for (var entry : reactants.entrySet())
            if (gasIds.contains(entry.getKey())) deltaNuGas -= entry.getValue();
        for (var entry : products.entrySet())
            if (gasIds.contains(entry.getKey())) deltaNuGas += entry.getValue();

        double eaJ = kinetics.eaKj() * 1000.0;
        double pre = kinetics.k0() * Math.exp(eaJ
                / (com.chemical.ChemConstants.GAS_CONSTANT * 298.15));
        double enthalpy = reaction.enthalpyKj() * 1000.0;
        Map<String, Double> orders = new LinkedHashMap<>();
        if (!kinetics.orders().isEmpty())
            for (var entry : kinetics.orders().entrySet()) orders.put(entry.getKey(), (double) entry.getValue());
        else
            orders.putAll(reactants);

        // catalyst: a rate-law exponent on a species that stays out of stoich,
        // plus its first-order deactivation (kJ/mol -> J/mol)
        Map<String, Double> catalystOrders = new LinkedHashMap<>();
        Map<String, double[]> deactivations = new LinkedHashMap<>();
        for (Reaction.Catalyst catalyst : reaction.catalystSpecs())
        {
            if (!known.contains(catalyst.id())) continue;
            if (catalyst.rateOrder() > 0)
                catalystOrders.put(catalyst.id(), (double) catalyst.rateOrder());
            if (catalyst.deactivationRatePerS() > 0)
                deactivations.put(catalyst.id(), new double[]{catalyst.deactivationRatePerS(),
                        catalyst.deactivationEaKj() * 1000.0});
        }

        if (reverse)
        {
            // The data equilibrium constant is anchored at the same 298.15 K
            // reference as the pre-factor above, so Van't Hoff gives
            //   K(T) = keq * exp(-dH/R * (1/T - 1/298.15)).
            // Dividing the pre-factor by keq alone would imply
            // K(T) = keq * exp(-dH/(R*T)) (wrong by exp(-dH/(R*298.15)) at T);
            // the reference-temperature factor below anchors the reverse rate.
            //
            // keq in the data is concentration based (K_c), but the kernel uses
            // the dimensionless activity a_i = x_i P/P0 for gas species, so the
            // constant the two rate constants must reproduce is
            //   K_a = K_c * (R*T0/P0)^deltaNuGas
            // (about 24.47 L/mol per net gas mole at T0 = 298.15 K, P0 = 1 atm).
            // Without the conversion a reversible gas reaction would balance at
            // the concentration ratio instead of the activity ratio, which is
            // the whole point of the pressure coupling.
            double dataKeq = kinetics.keq() > 0 ? kinetics.keq() : 1e-6;
            double keq = RateModel.gasActivityKeq(dataKeq, deltaNuGas, 298.15);
            pre = pre / keq
                    * Math.exp(-enthalpy / (com.chemical.ChemConstants.GAS_CONSTANT * 298.15));
            eaJ = eaJ - enthalpy;
            enthalpy = -enthalpy;
            // the reverse rate law is first order in the (forward) products;
            // explicit forward-reactant orders must not leak into it
            Map<String, Double> reverseOrders = new LinkedHashMap<>();
            for (var entry : products.entrySet())
            {
                Integer explicit = kinetics.orders().get(entry.getKey());
                reverseOrders.put(entry.getKey(),
                        explicit != null ? explicit.doubleValue() : entry.getValue());
            }
            orders = reverseOrders;
            Map<String, Double> swap = reactants;
            reactants = products;
            products = swap;
        }
        if (!Double.isFinite(pre))
        {
            // a data pack with Ea in J instead of kJ would make the pre-factor
            // infinite and poison every state with Inf/NaN: cap it instead
            pre = 1e6;
        }
        if (pre <= 0) pre = 1e-30;
        String id = reaction.id() + (reverse ? "_reverse" : "");
        return new ReactionSpec(id, reactants, products, orders, pre, eaJ, enthalpy,
                catalystOrders, deactivations);
    }

    /** Fills the kernel source terms from the funnel reservoir and its rate. */
    private static void fillInjection(SimulationInput input, IChemicalContainer dosing, double doseMlPerTick,
                                      IChemicalContainer container, Map<String, Integer> index)
    {
        double totalVolume = Math.max(1e-6, dosing.getTotalVolume());
        double litreRate = doseMlPerTick * TICKS_PER_SECOND / 1000.0; // L/s of mixture
        double temperatureK = dosing.getTemperature() + 273.15;
        for (var entry : dosing.getContents().entrySet())
        {
            String id = entry.getKey();
            Integer speciesIndex = index.get(id);
            if (speciesIndex == null) continue;
            Substance substance = SubstanceManager.getOrFallback(id);
            double density = substance.density() > 0 ? substance.density() : 1.0;
            double volumeFraction = (entry.getValue() / density) / totalVolume;
            double volumeRateLps = litreRate * volumeFraction;
            double molPerSecond = volumeRateLps * density / substance.molarMass();
            double cap = entry.getValue() / substance.molarMass() / DT_SECONDS;
            input.setInjection(speciesIndex, Math.max(0, Math.min(molPerSecond, cap)), temperatureK);
        }
    }

    /** Removes the actually injected moles from the funnel reservoir (mass conserving). */
    private static void subtractInjected(IChemicalContainer dosing, SimulationInput input,
                                         Map<String, Integer> index)
    {
        for (var entry : index.entrySet())
        {
            int speciesIndex = entry.getValue();
            double injected = input.injectionMolPerS()[speciesIndex] * DT_SECONDS;
            if (injected <= 1e-12) continue;
            Substance substance = SubstanceManager.getOrFallback(entry.getKey());
            double grams = Math.min(dosing.getMass(entry.getKey()), injected * substance.molarMass());
            if (grams > 0) dosing.extract(entry.getKey(), grams);
        }
    }
}
