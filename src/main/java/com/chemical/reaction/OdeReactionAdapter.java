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

    /**
     * Separator between a reaction id and a channel id in a compiled spec id
     * ({@code reactionId#channelId}). Reserved for channel specs; a legacy
     * reaction id containing {@code #} would collide with a channel spec of the
     * same name, so data ids should not use it.
     */
    public static final String CHANNEL_SEPARATOR = "#";
    /** Suffix of the reverse elementary step of a channel spec (legacy reactions keep {@code _reverse}). */
    public static final String CHANNEL_REVERSE_SUFFIX = "~reverse";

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
    public record OdeResult(double conversion, double dtPerTickK, String primaryId, String primaryChannelId,
                            Map<String, Double> ratesMolPerTick, int rejectedSteps, int minStepHits)
    {
    }

    public static boolean supports(Reaction reaction)
    {
        // P2: every op == "none" reaction carries ODE kinetics; the engine only
        // integrates chemistry through this adapter (no legacy fallback).
        // P3.6-2: a channel reaction carries its kinetics on the channels instead.
        if (reaction == null) return false;
        if (reaction.kinetics() != null && reaction.kinetics().solver() == Reaction.Solver.ODE)
            return true;
        for (Reaction.Channel channel : reaction.channels())
            if (channel.kinetics() != null && channel.kinetics().solver() == Reaction.Solver.ODE)
                return true;
        return false;
    }

    /** Compiled spec id of one channel: {@code reactionId#channelId}. */
    public static String channelSpecId(Reaction reaction, Reaction.Channel channel)
    {
        return reaction.id() + CHANNEL_SEPARATOR + channel.id();
    }

    /**
     * Channels of {@code reaction} that qualify in {@code container} right now,
     * in declaration order. A reaction without channels returns an empty list
     * (its legacy single channel is handled by the caller).
     *
     * <p>Every declared condition must hold: solvent ids present, aqueous pH
     * window, functional groups on the present channel inputs, channel
     * temperature window, catalyst activity/poisoning/regeneration and the
     * dominant phase. Reactant presence (or, for a reversible channel, the
     * whole product side) and the declared assay gates are checked too.</p>
     */
    public static List<Reaction.Channel> eligibleChannels(Reaction reaction, IChemicalContainer container)
    {
        return eligibleChannels(reaction, container, container == null ? 0.0 : container.getTemperature());
    }

    /** Eligible channels evaluated at an explicit temperature (CSTR substep). */
    public static List<Reaction.Channel> eligibleChannels(Reaction reaction, IChemicalContainer container,
                                                          double temperatureC)
    {
        if (reaction == null || container == null || reaction.channels().isEmpty()) return List.of();
        List<Reaction.Channel> eligible = new ArrayList<>();
        for (Reaction.Channel channel : reaction.channels())
            if (channelEligible(channel, container, temperatureC)) eligible.add(channel);
        return eligible;
    }

    /**
     * First eligible channel of {@code reaction} in declaration order, or empty
     * for a legacy single-channel reaction / when no channel qualifies. This is
     * the channel whose conversion drives the batch progress bar.
     */
    public static java.util.Optional<Reaction.Channel> primaryChannel(Reaction reaction,
                                                                      IChemicalContainer container)
    {
        List<Reaction.Channel> channels = eligibleChannels(reaction, container);
        return channels.isEmpty()
                ? java.util.Optional.empty()
                : java.util.Optional.of(channels.get(0));
    }

    /** True when one channel qualifies in the given container/temperature. */
    public static boolean channelEligible(Reaction.Channel channel, IChemicalContainer container,
                                          double temperatureC)
    {
        if (channel == null || container == null) return false;
        if (channel.kinetics() == null || channel.kinetics().solver() != Reaction.Solver.ODE) return false;
        if (!channelConditionsSatisfied(channel.conditions(), channel, container, temperatureC)) return false;
        if (!channel.forwardInputsPresent(container.getContents())
                && !channel.productSidePresent(container.getContents())) return false;
        if (!channelAssayGatesSatisfied(channel, container)) return false;
        for (Reaction.Catalyst catalyst : channel.catalysts())
            if (!catalystPresent(container, catalyst)) return false;
        return true;
    }

    /** Presence gate of a channel catalyst after deactivation (1 % of the declared charge). */
    public static boolean catalystPresent(IChemicalContainer container, Reaction.Catalyst catalyst)
    {
        double threshold = Math.max(1e-9, catalyst.grams() * 0.01);
        return container.getMass(catalyst.id()) > threshold;
    }

    /**
     * Assay gates of a fresh channel charge, mirroring the legacy reaction
     * gates: once any declared product is present the "assay follows
     * composition" model owns purity, so the gates only gate the start.
     */
    private static boolean channelAssayGatesSatisfied(Reaction.Channel channel, IChemicalContainer container)
    {
        for (Reaction.Amount output : channel.outputs())
            if (container.getMass(output.id()) > 1e-12) return true;
        for (Reaction.Amount input : channel.inputs())
        {
            double purity = container.getPurity(input.id());
            if (input.purity() > 0 && purity + 1e-6 < input.purity()) return false;
            if (purity > input.maxPurity() + 1e-6) return false;
        }
        for (Reaction.Catalyst catalyst : channel.catalysts())
            if (catalyst.purity() > 0 && container.getPurity(catalyst.id()) + 1e-6 < catalyst.purity())
                return false;
        return true;
    }

    /**
     * Environment window of one channel. This is the engine/adapter-side
     * screening of P3.6-2: a channel that does not match the current solvent,
     * pH, functional groups, temperature, catalyst state or phase is simply not
     * compiled, so it cannot consume or produce anything.
     */
    private static boolean channelConditionsSatisfied(Reaction.ChannelConditions conditions,
                                                      Reaction.Channel channel,
                                                      IChemicalContainer container,
                                                      double temperatureC)
    {
        Reaction.ChannelConditions cond = conditions == null ? Reaction.ChannelConditions.ANY : conditions;
        if (temperatureC < cond.minTemperature() || temperatureC > cond.maxTemperature()) return false;

        if (!cond.solventIds().isEmpty())
        {
            boolean solventPresent = false;
            for (String solvent : cond.solventIds())
                if (container.getMass(solvent) > 1e-9)
                {
                    solventPresent = true;
                    break;
                }
            if (!solventPresent) return false;
        }

        if (cond.restrictsPh())
        {
            var ph = com.chemical.chemistry.PhCalculator.estimate(container);
            if (ph.isEmpty() || ph.getAsDouble() < cond.minPh() || ph.getAsDouble() > cond.maxPh())
                return false;
        }

        if (cond.phase() != Reaction.ChannelConditions.Phase.ANY
                && dominantPhase(container) != cond.phase()) return false;

        if (!cond.functionalGroups().isEmpty())
        {
            Set<String> present = new LinkedHashSet<>();
            for (Reaction.Amount input : channel.inputs())
            {
                if (container.getMass(input.id()) <= 1e-12) continue;
                var extras = SubstanceManager.extras(input.id());
                if (extras.isPresent()) present.addAll(extras.get().functionalGroups());
            }
            if (!present.containsAll(cond.functionalGroups())) return false;
        }

        boolean poisoned = false;
        for (String poison : cond.poisonIds())
            if (container.getMass(poison) > 1e-9)
            {
                poisoned = true;
                break;
            }
        if (poisoned)
        {
            boolean regenerating = false;
            for (String regeneration : cond.regenerationIds())
                if (container.getMass(regeneration) > 1e-9)
                {
                    regenerating = true;
                    break;
                }
            if (!regenerating) return false;
        }

        if (cond.minCatalystActivity() > 0.0)
            for (Reaction.Catalyst catalyst : channel.catalysts())
            {
                double activity = catalyst.grams() > 0
                        ? container.getMass(catalyst.id()) / catalyst.grams() : 1.0;
                if (activity + 1e-9 < cond.minCatalystActivity()) return false;
            }
        return true;
    }

    /** Dominant aggregation phase of the container (largest total mass), or {@code null} when empty. */
    public static Reaction.ChannelConditions.Phase dominantPhase(IChemicalContainer container)
    {
        if (container == null) return null;
        double liquid = 0, gas = 0, solid = 0;
        for (var entry : container.getContents().entrySet())
        {
            double mass = entry.getValue();
            if (!(mass > 0)) continue;
            switch (SubstanceManager.getOrFallback(entry.getKey()).state())
            {
                case LIQUID -> liquid += mass;
                case GAS -> gas += mass;
                case SOLID -> solid += mass;
            }
        }
        if (liquid <= 0 && gas <= 0 && solid <= 0) return null;
        if (liquid >= gas && liquid >= solid)
        {
            boolean aqueous = container.getMass("water") > 1e-6
                    && liquid >= gas && liquid >= solid;
            return aqueous && liquid > 1e-9
                    ? Reaction.ChannelConditions.Phase.AQUEOUS
                    : Reaction.ChannelConditions.Phase.LIQUID;
        }
        return gas >= solid
                ? Reaction.ChannelConditions.Phase.GAS
                : Reaction.ChannelConditions.Phase.SOLID;
    }

    /**
     * One compiled kinetic step: a legacy reaction or one of its eligible
     * channels. All numbers the kernel needs are captured, so the compile path
     * does not branch on the source type.
     */
    private record Source(String specId, Reaction reaction, Reaction.Channel channel,
                          List<Reaction.Amount> inputs, List<Reaction.Amount> outputs,
                          List<Reaction.Catalyst> catalysts, Reaction.Kinetics kinetics,
                          double enthalpyKj)
    {
        static Source legacy(Reaction reaction)
        {
            return new Source(reaction.id(), reaction, null, reaction.inputs(), reaction.outputs(),
                    reaction.catalystSpecs(), reaction.kinetics(), reaction.enthalpyKj());
        }

        static Source channel(Reaction reaction, Reaction.Channel channel)
        {
            return new Source(channelSpecId(reaction, channel), reaction, channel,
                    channel.inputs(), channel.outputs(), channel.catalysts(),
                    channel.kinetics(), channel.enthalpyKj());
        }

        String reverseSpecId()
        {
            return channel == null ? specId + "_reverse" : specId + CHANNEL_REVERSE_SUFFIX;
        }

        boolean reversible()
        {
            return kinetics != null && kinetics.reversible() && !outputs.isEmpty();
        }
    }

    /**
     * Flattens the eligible ODE reactions into the kinetic steps compiled into
     * the network: one legacy step per reaction without channels, one step per
     * eligible channel otherwise. All steps of the same tick share one network,
     * so the product distribution is decided by their competing rates.
     */
    private static List<Source> sources(IChemicalContainer container, List<Reaction> reactions,
                                        double temperatureC)
    {
        List<Source> sources = new ArrayList<>();
        if (reactions == null) return sources;
        for (Reaction reaction : reactions)
        {
            if (reaction == null) continue;
            if (reaction.channels().isEmpty())
            {
                if (reaction.kinetics() != null && reaction.kinetics().solver() == Reaction.Solver.ODE)
                    sources.add(Source.legacy(reaction));
                continue;
            }
            for (Reaction.Channel channel : eligibleChannels(reaction, container, temperatureC))
                sources.add(Source.channel(reaction, channel));
        }
        return sources;
    }

    /**
     * P3b-4: when the active substance view hides a definition (the internal
     * test official filter), drop every kinetic step that references it instead
     * of compiling a {@link ReactionSpec} with missing species (which would
     * throw in {@link ReactionNetwork}). The remaining steps keep their exact
     * stoichiometry and kinetics; when nothing remains the caller returns
     * {@code null} / an empty map and the engine resets as for any other
     * unsupported reaction. With no active filter installed this is a no-op,
     * so the default path is unchanged.
     */
    private static List<Source> activeSources(List<Source> sources)
    {
        if (sources.isEmpty() || !SubstanceManager.hasActiveExclusionForTests()) return sources;
        List<Source> active = new ArrayList<>(sources.size());
        for (Source source : sources)
            if (allParticipantsActive(source)) active.add(source);
        return active;
    }

    private static boolean allParticipantsActive(Source source)
    {
        for (Reaction.Amount input : source.inputs())
            if (SubstanceManager.get(input.id()).isEmpty()) return false;
        for (Reaction.Amount output : source.outputs())
            if (SubstanceManager.get(output.id()).isEmpty()) return false;
        for (Reaction.Catalyst catalyst : source.catalysts())
            if (SubstanceManager.get(catalyst.id()).isEmpty()) return false;
        Reaction.Kinetics kinetics = source.kinetics();
        if (kinetics != null)
            for (String id : kinetics.orders().keySet())
                if (SubstanceManager.get(id).isEmpty()) return false;
        return true;
    }

    /** Invalidates every cached kernel (data reload). */
    public static void clearCache()
    {
        dataVersion++;
    }

    /**
     * Advances all given ODE reactions by {@link #DT_SECONDS}.
     *
     * <p>Each reaction is compiled as one legacy step (no channels) or as one
     * step per currently eligible channel; every step of the tick shares the
     * same network. Channel gating and the compiled step set are re-evaluated
     * on every call, so a temperature/solvent/pH change can activate or retire
     * a channel between ticks.</p>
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
        if (container == null || reactions == null || reactions.isEmpty() || primary == null) return null;

        List<Source> sources = activeSources(sources(container, reactions, container.getTemperature()));
        if (sources.isEmpty()) return null;
        Source primarySource = primarySource(sources, primary);

        Set<String> ids = new LinkedHashSet<>(container.getContents().keySet());
        for (Source source : sources)
        {
            for (Reaction.Amount input : source.inputs()) ids.add(input.id());
            for (Reaction.Amount output : source.outputs()) ids.add(output.id());
            // catalysts are rate-law species (and deactivate), so they need a slot
            // in the network even when they are not a stoichiometric participant
            for (Reaction.Catalyst catalyst : source.catalysts()) ids.add(catalyst.id());
        }
        ids.removeIf(id -> SubstanceManager.get(id).isEmpty());
        // a one-species network is legitimate: a pseudo reaction such as
        // evaporate_water consumes its only reactant and produces nothing
        if (ids.isEmpty()) return null;

        KernelCache kernel = cache == null ? new KernelCache() : cache;
        String key = kernelKey(ids, sources);
        if (!key.equals(kernel.key)) rebuild(kernel, key, ids, sources);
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

        // limiting-reactant reference for the primary kinetic step (the primary
        // reaction's first eligible channel, else the first compiled step)
        double limiting = Double.POSITIVE_INFINITY;
        int limitingIndex = -1;
        for (Reaction.Amount amount : primarySource.inputs())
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
        // declared output purity as an upper bound when it is lower. Channel
        // outputs use their channel's declaration (declared routes are not
        // honoured by the continuous kernel, exactly like a legacy reaction).
        for (Source source : sources)
            for (Reaction.Amount output : source.outputs())
                if (output.purity() > 0 && container.getPurity(output.id()) > output.purity())
                    container.setPurity(output.id(), output.purity());

        if (injecting) subtractInjected(dosing, input, kernel.index);

        Map<String, Double> rates = new LinkedHashMap<>();
        double[] kernelRates = kernel.solver.lastRates();
        double volume = state.volumeL();
        for (int i = 0; i < kernel.specIds.size() && i < kernelRates.length; i++)
        {
            // kernel rate is mol/(L s); multiply by V and the integration window
            // (DT_SECONDS) to report the extent consumed/produced in this tick
            rates.merge(kernel.specIds.get(i), kernelRates[i] * volume * DT_SECONDS, Double::sum);
        }

        double conversion = 0.0;
        if (limitingReference != null && limitingReference[0] > 0 && limitingIndex >= 0)
        {
            double coefficient = 0;
            for (Reaction.Amount amount : primarySource.inputs())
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
                primarySource.reaction().id(),
                primarySource.channel() == null ? "" : primarySource.channel().id(),
                rates, rk.rejectedSteps(), rk.minStepHits());
    }

    /** Primary kinetic step: the primary reaction's first compiled step, else the first one. */
    private static Source primarySource(List<Source> sources, Reaction primary)
    {
        for (Source source : sources)
            if (source.reaction().id().equals(primary.id())) return source;
        return sources.get(0);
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

        List<Source> sources = activeSources(sources(container, reactions, temperatureK - 273.15));
        if (sources.isEmpty()) return Map.of();

        Set<String> ids = new LinkedHashSet<>(container.getContents().keySet());
        for (Source source : sources)
        {
            for (Reaction.Amount input : source.inputs()) ids.add(input.id());
            for (Reaction.Amount output : source.outputs()) ids.add(output.id());
            for (Reaction.Catalyst catalyst : source.catalysts()) ids.add(catalyst.id());
        }
        ids.removeIf(id -> SubstanceManager.get(id).isEmpty());
        if (ids.isEmpty()) return Map.of();

        KernelCache kernel = cache == null ? new KernelCache() : cache;
        String key = kernelKey(ids, sources);
        if (!key.equals(kernel.key)) rebuild(kernel, key, ids, sources);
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

    /** Identity of a compiled kernel: species set + compiled step set + data version. */
    private static String kernelKey(Set<String> ids, List<Source> sources)
    {
        List<String> sortedIds = new ArrayList<>(ids);
        Collections.sort(sortedIds);
        List<String> sortedSpecs = new ArrayList<>(sources.size());
        for (Source source : sources) sortedSpecs.add(source.specId());
        Collections.sort(sortedSpecs);
        StringBuilder key = new StringBuilder(64);
        key.append(dataVersion).append('|');
        for (String id : sortedIds) key.append(id).append(',');
        key.append('|');
        for (String id : sortedSpecs) key.append(id).append(',');
        return key.toString();
    }

    /** Recompiles species, stoichiometry, solver and scratch state for a new key. */
    private static void rebuild(KernelCache kernel, String key, Set<String> ids, List<Source> sources)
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
        for (Source source : sources)
        {
            ReactionSpec forward = specOf(source, false, index.keySet(), gasIds);
            if (forward != null)
            {
                specs.add(forward);
                specIds.add(source.specId());
            }
            if (source.reversible())
            {
                ReactionSpec reverse = specOf(source, true, index.keySet(), gasIds);
                if (reverse != null)
                {
                    specs.add(reverse);
                    specIds.add(source.reverseSpecId());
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
     * Builds a ReactionSpec from one compiled step (legacy reaction or channel),
     * optionally the reversed elementary step.
     *
     * @param known  species ids compiled into the network; catalyst entries that
     *               do not resolve to a substance are dropped so a bad data pack
     *               cannot break the whole reactor
     * @param gasIds species that use the gas-activity rate law (needed for the
     *               concentration-to-activity equilibrium conversion)
     */
    private static ReactionSpec specOf(Source source, boolean reverse, Set<String> known,
                                       Set<String> gasIds)
    {
        Reaction.Kinetics kinetics = source.kinetics();
        Map<String, Double> reactants = new LinkedHashMap<>();
        Map<String, Double> products = new LinkedHashMap<>();
        for (Reaction.Amount input : source.inputs())
            reactants.merge(input.id(),
                    input.grams() / SubstanceManager.getOrFallback(input.id()).molarMass(), Double::sum);
        for (Reaction.Amount output : source.outputs())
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
        double enthalpy = source.enthalpyKj() * 1000.0;
        Map<String, Double> orders = new LinkedHashMap<>();
        if (!kinetics.orders().isEmpty())
            for (var entry : kinetics.orders().entrySet()) orders.put(entry.getKey(), (double) entry.getValue());
        else
            orders.putAll(reactants);

        // catalyst: a rate-law exponent on a species that stays out of stoich,
        // plus its first-order deactivation (kJ/mol -> J/mol)
        Map<String, Double> catalystOrders = new LinkedHashMap<>();
        Map<String, double[]> deactivations = new LinkedHashMap<>();
        for (Reaction.Catalyst catalyst : source.catalysts())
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
        String id = reverse ? source.reverseSpecId() : source.specId();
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
