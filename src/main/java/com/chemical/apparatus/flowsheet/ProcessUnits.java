package com.chemical.apparatus.flowsheet;

import com.chemical.api.Substance;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.chemistry.ChallengeBook;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.thermo.impl.SinglePhaseFlashException;
import com.chemical.core.unitop.impl.CstrDevice;
import com.chemical.core.unitop.impl.AbsorberDevice;
import com.chemical.core.unitop.impl.CompressorDevice;
import com.chemical.core.unitop.impl.ElectrolyzerDevice;
import com.chemical.core.unitop.impl.RoasterDevice;
import com.chemical.core.unitop.impl.GasSeparationDevice;
import com.chemical.core.unitop.impl.FlashDrumDevice;
import com.chemical.core.unitop.impl.HeatExchangerDevice;
import com.chemical.core.unitop.impl.HeaterDevice;
import com.chemical.core.unitop.pfr.PfrDevice;
import com.chemical.core.unitop.pfr.PfrResult;
import com.chemical.core.unitop.distillation.DistillationColumnDevice;
import com.chemical.core.unitop.distillation.DistillationDiagnostics;
import com.chemical.core.unitop.distillation.DistillationResult;
import com.chemical.core.unitop.separation.CrystallizerDevice;
import com.chemical.core.unitop.separation.DryerDevice;
import com.chemical.core.unitop.separation.ExtractorDevice;
import com.chemical.core.unitop.separation.SimpleDryerModel;
import com.chemical.core.unitop.separation.TableSolubilityModel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Minecraft adapters of the P3.4 unit operations used by the continuous blocks.
 *
 * <p>Every unit maps the world device's face ports (named after the block face:
 * {@code north}, {@code up}, ...) onto the frozen core port names and delegates
 * the physics to the pure-Java device. The core devices stay Minecraft-free;
 * the only thing added here is stream aggregation/splitting, unit settings from
 * the block entity and the player-visible metric/status panel.</p>
 *
 * <p>Port conventions (documented for the player and the GUI):</p>
 * <ul>
 *   <li>CSTR: every connected face is a feed; every other connected face is an
 *       overflow outlet (the reactor is well mixed, so outlet composition is
 *       the holdup composition);</li>
 *   <li>flash drum: the {@code up} face is the vapour outlet, every other
 *       outlet is liquid; all inlets are the feed;</li>
 *   <li>heat exchanger / heater: all inlets are the process stream, all outlets
 *       are the process outlet; the HX utility side is the block's coolant
 *       setting (shell side), not a flowsheet stream;</li>
 *   <li>storage tank: generic storage behaviour (holdup + scheduled design
 *       flow), no unit attached.</li>
 * </ul>
 */
final class ProcessUnits
{
    private ProcessUnits()
    {
    }

    // ------------------------------------------------------------ factory ----

    static ProcessUnit create(ContinuousProcessBlockEntity be)
    {
        return create(be, new MetricSpec.Context());
    }

    /**
     * @param targets the plant's shared target context (one per compiled
     *                flowsheet): the reactor publishes the reaction it runs and
     *                the separation units read the target from it
     */
    static ProcessUnit create(ContinuousProcessBlockEntity be, MetricSpec.Context targets)
    {
        return switch (be.deviceKind())
        {
            case CSTR -> new Cstr(be, targets);
            case FLASH -> new Flash(be, targets);
            case HEAT_EXCHANGER -> new Exchanger(be);
            case HEATER -> new Heater(be);
            case COMPRESSOR -> new Compressor(be);
            case ABSORBER -> new Absorber(be);
            case GAS_SEPARATION -> new GasSeparation(be);
            case ROASTER -> new Roaster(be);
            case ELECTROLYZER -> new Electrolyzer(be);
            case TANK -> null;
            case PFR -> new Pfr(be, targets);
            case EXTRACTOR -> new Extractor(be);
            case CRYSTALLIZER -> new Crystallizer(be, targets);
            case DRYER -> new Dryer(be, targets);
            case DISTILLATION -> new Distillation(be, targets);
        };
    }

    // ------------------------------------------------------------- helpers ----

    /** Moles of every component of an inventory (target/limiting lookups). */
    static Map<String, Double> inventoryMoles(ArrayInventory inventory)
    {
        Map<String, Double> moles = new LinkedHashMap<>();
        for (SpeciesId species : inventory.components())
        {
            double amount = inventory.amount(species);
            if (amount > 0.0) moles.put(species.value(), amount);
        }
        return moles;
    }

    /** Moles per second of every component of a stream. */
    static Map<String, Double> streamMoles(MaterialStream stream)
    {
        Map<String, Double> moles = new LinkedHashMap<>();
        if (stream == null) return moles;
        for (SpeciesId species : stream.components())
        {
            double flow = stream.molarFlow(species);
            if (flow > 0.0 && Double.isFinite(flow)) moles.put(species.value(), flow);
        }
        return moles;
    }

    /** Mole fraction of one component of a stream (0 when the stream is empty). */
    static double moleFraction(MaterialStream stream, String substanceId)
    {
        double total = stream == null ? 0.0 : stream.totalMolarFlow();
        if (!(total > 0.0)) return 0.0;
        return stream.molarFlow(new SpeciesId(substanceId)) / total;
    }

    /** Merges every connected input stream into one core stream. */
    static ArrayMaterialStream merge(WorldFlowDevice device,
                                     Map<String, MaterialStream> inputs,
                                     ArrayMaterialStream target) throws DeviceException
    {
        target.clear();
        double totalFlow = 0.0;
        double temperatureFlow = 0.0;
        double pressure = Double.POSITIVE_INFINITY;
        Phase phase = null;
        for (MaterialStream stream : inputs.values())
        {
            if (stream == null) continue;
            double streamTemperature = stream.temperatureK();
            if (!Double.isFinite(streamTemperature) || streamTemperature <= 0.0)
                throw new DeviceException(device.id(), "NON_FINITE_INPUT",
                        "device '" + device.id() + "' received a non-positive temperature");
            double streamPressure = stream.pressurePa();
            if (!Double.isFinite(streamPressure) || streamPressure < 0.0)
                throw new DeviceException(device.id(), "NON_FINITE_INPUT",
                        "device '" + device.id() + "' received an invalid pressure");
            pressure = Math.min(pressure, streamPressure);
            if (phase == null) phase = stream.phase();
            for (SpeciesId species : stream.components())
            {
                double flow = stream.molarFlow(species);
                if (!Double.isFinite(flow) || flow < 0.0)
                    throw new DeviceException(device.id(), "NON_FINITE_INPUT",
                            "device '" + device.id() + "' received an invalid flow of " + species);
                if (flow == 0.0) continue;
                target.addMolarFlow(species, flow);
                totalFlow += flow;
                temperatureFlow += flow * streamTemperature;
            }
        }
        double temperatureK = totalFlow > 0.0 ? temperatureFlow / totalFlow : 298.15;
        target.setTemperatureK(temperatureK);
        target.setPressurePa(Double.isFinite(pressure) ? pressure : 101_325.0);
        target.setPhase(phase == null ? Phase.LIQUID : phase);
        return target;
    }

    /** Splits one outlet stream over the device's connected output ports. */
    static void distribute(WorldFlowDevice device, DeviceContext context, MaterialStream out)
    {
        Map<String, MutableMaterialStream> outputs = context.outputStreams();
        if (outputs.isEmpty()) return;
        Map<String, Double> weights = new LinkedHashMap<>();
        double totalWeight = 0.0;
        for (String port : outputs.keySet())
        {
            double weight = context.parameters()
                    .getOrDefault(WorldFlowDevice.DESIGN_FLOW_PARAMETER + port, 0.0);
            if (!Double.isFinite(weight) || weight < 0.0) weight = 0.0;
            weights.put(port, weight);
            totalWeight += weight;
        }
        for (Map.Entry<String, MutableMaterialStream> entry : outputs.entrySet())
        {
            double share = totalWeight > 0.0
                    ? weights.getOrDefault(entry.getKey(), 0.0) / totalWeight
                    : 1.0 / outputs.size();
            MutableMaterialStream stream = entry.getValue();
            stream.clear();
            if (share <= 0.0) continue;
            for (SpeciesId species : out.components())
            {
                double flow = out.molarFlow(species);
                if (flow <= 0.0 || !Double.isFinite(flow)) continue;
                stream.addMolarFlow(species, flow * share);
            }
            stream.setTemperatureK(out.temperatureK());
            stream.setPressurePa(out.pressurePa());
            stream.setPhase(out.phase());
        }
    }

    /** Writes a computed outlet stream into named ports; the rest are zeroed. */
    static void route(DeviceContext context, Map<String, MaterialStream> routed)
    {
        for (Map.Entry<String, MutableMaterialStream> entry : context.outputStreams().entrySet())
        {
            MutableMaterialStream stream = entry.getValue();
            stream.clear();
            MaterialStream source = routed.get(entry.getKey());
            if (source == null) continue;
            for (SpeciesId species : source.components())
            {
                double flow = source.molarFlow(species);
                if (flow > 0.0 && Double.isFinite(flow)) stream.setMolarFlow(species, flow);
            }
            stream.setTemperatureK(source.temperatureK());
            stream.setPressurePa(source.pressurePa());
            stream.setPhase(source.phase());
        }
    }

    static Map<String, String> panel(Object... pairs)
    {
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        for (int index = 0; index + 1 < pairs.length; index += 2)
            values.put(String.valueOf(pairs[index]), String.valueOf(pairs[index + 1]));
        return values;
    }

    static String format(double value, int decimals)
    {
        return String.format(java.util.Locale.ROOT, "%." + decimals + "f", value);
    }

    static List<String> errorLines(DeviceException exception)
    {
        List<String> lines = new ArrayList<>(1);
        lines.add(exception.diagnosticCode() + ": " + exception.getMessage());
        return lines;
    }

    // ------------------------------------------------- P3.5 port helpers ----

    static double molarMass(String id)
    {
        double mass = SubstanceManager.getOrFallback(id).molarMass();
        return mass > 1.0e-9 ? mass : 1.0;
    }

    /** Total mass flow of a stream in grams per second. */
    static double massFlowGramsPerSecond(MaterialStream stream)
    {
        if (stream == null) return 0.0;
        double grams = 0.0;
        for (SpeciesId species : stream.components())
        {
            double flow = stream.molarFlow(species);
            if (flow > 0.0 && Double.isFinite(flow)) grams += flow * molarMass(species.value());
        }
        return grams;
    }

    /** Lower-case face name of the block's front, {@code north} without a facing property. */
    static String facingName(ContinuousProcessBlockEntity owner)
    {
        net.minecraft.world.level.block.state.BlockState state = owner.getBlockState();
        if (state.hasProperty(com.chemical.block.P35ProcessBlock.FACING))
            return state.getValue(com.chemical.block.P35ProcessBlock.FACING).getName();
        return "north";
    }

    /** First preferred port that actually exists, else {@code null}. */
    static String pickPort(Collection<String> available, String... preferred)
    {
        for (String candidate : preferred)
            if (candidate != null && available.contains(candidate)) return candidate;
        return null;
    }

    /** First preferred input face that carries an edge, else the first sorted input. */
    static String firstInputPort(WorldFlowDevice flow, String... preferred)
    {
        Collection<String> inputs = flow.inputEdges().keySet();
        String picked = pickPort(inputs, preferred);
        if (picked != null) return picked;
        for (String port : new TreeSet<>(inputs)) return port;
        return null;
    }

    /** Input streams of every port except {@code excluded}. */
    static Map<String, MaterialStream> streamsExcept(DeviceContext context, String excluded)
    {
        Map<String, MaterialStream> selected = new LinkedHashMap<>();
        for (Map.Entry<String, MaterialStream> entry : context.inputStreams().entrySet())
        {
            if (entry.getKey().equals(excluded)) continue;
            selected.put(entry.getKey(), entry.getValue());
        }
        return selected;
    }

    /** Fill level of the world container, percent (GUI level bar). */
    static double levelPercent(ContinuousProcessBlockEntity owner)
    {
        int capacity = owner.getContainer().getCapacity();
        if (capacity <= 0) return 0.0;
        return 100.0 * owner.getContainer().getTotalVolume() / capacity;
    }

    /** Mole-fraction map of a stream (component id -> fraction). */
    static Map<String, Double> streamFractions(MaterialStream stream)
    {
        Map<String, Double> fractions = new LinkedHashMap<>();
        double total = stream == null ? 0.0 : stream.totalMolarFlow();
        if (!(total > 0.0) || stream == null) return fractions;
        for (SpeciesId species : stream.components())
        {
            double flow = stream.molarFlow(species);
            if (flow > 0.0) fractions.put(species.value(), flow / total);
        }
        return fractions;
    }

    /**
     * Tier-1 liquid-liquid extractor support. The world extractor carries one
     * explicit distribution coefficient K, so a component only has extraction
     * data when it is a known condensed substance (a permanent gas cannot be
     * split by the liquid-liquid model). There is no per-species LLE table: the
     * configured K is the device's data and auto mode must never guess a
     * solute for which the model has no phase pair.
     */
    static boolean hasExtractionData(String substanceId)
    {
        if (substanceId == null || substanceId.isBlank()) return false;
        Substance substance;
        try
        {
            substance = SubstanceManager.getOrFallback(substanceId);
        }
        catch (RuntimeException exception)
        {
            return false;
        }
        return substance != null && substance.molarMass() > 0.0 && !substance.state().isGas();
    }

    /**
     * Deterministic auto solute of the extractor. It deliberately ignores the
     * plant target context: that target describes the reaction an upstream
     * reactor runs and must never override a separator's own configuration.
     *
     * <p>Candidates are feed components that are not the dominant carrier, do
     * not already belong to the solvent stream (they would not leave the feed
     * phase) and have tier-1 extraction data. The smallest mole fraction (the
     * trace impurity a separation stage removes) wins.</p>
     */
    static String autoSolute(MaterialStream feed, MaterialStream solvent)
    {
        Map<String, Double> fractions = streamFractions(feed);
        if (fractions.isEmpty()) return null;
        String carrier = dominantComponent(feed);
        Map<String, Double> solventFractions = streamFractions(solvent);
        String best = null;
        double bestFraction = Double.POSITIVE_INFINITY;
        for (Map.Entry<String, Double> entry : fractions.entrySet())
        {
            String substanceId = entry.getKey();
            if (substanceId.equals(carrier) || entry.getValue() <= 0.0) continue;
            if (solventFractions.containsKey(substanceId)) continue;
            if (!hasExtractionData(substanceId)) continue;
            if (entry.getValue() < bestFraction)
            {
                bestFraction = entry.getValue();
                best = substanceId;
            }
        }
        return best;
    }

    /** Largest mole-fraction component (the carrier/solvent of a separation feed). */
    static String dominantComponent(MaterialStream feed)
    {
        Map<String, Double> fractions = streamFractions(feed);
        String best = null;
        double bestFraction = -1.0;
        for (Map.Entry<String, Double> entry : fractions.entrySet())
        {
            if (entry.getValue() > bestFraction)
            {
                bestFraction = entry.getValue();
                best = entry.getKey();
            }
        }
        return best;
    }

    /** Least volatile component of a wet feed (the moisture a dryer can evaporate). */
    static String mostVolatileComponent(MaterialStream feed)
    {
        String best = null;
        double bestBoiling = Double.POSITIVE_INFINITY;
        for (SpeciesId species : feed.components())
        {
            if (!(feed.molarFlow(species) > 0.0)) continue;
            double boiling = SubstanceManager.getOrFallback(species.value()).boilingC();
            if (!Double.isFinite(boiling)) continue;
            if (boiling < bestBoiling)
            {
                bestBoiling = boiling;
                best = species.value();
            }
        }
        if (best != null) return best;
        return dominantComponent(feed);
    }

    /** Shared bundled solubility tables (loaded once, also used by the crystalliser). */
    private static volatile TableSolubilityModel solubility;

    static TableSolubilityModel solubility()
    {
        TableSolubilityModel local = solubility;
        if (local == null)
        {
            synchronized (ProcessUnits.class)
            {
                local = solubility;
                if (local == null)
                {
                    local = TableSolubilityModel.loadBundled();
                    solubility = local;
                }
            }
        }
        return local;
    }

    // ---------------------------------------------------------------- CSTR ----

    static final class Cstr implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final MetricSpec.Context targets;
        private final WorldCstrReactionModel model = new WorldCstrReactionModel();
        private final ArrayMaterialStream feed = new ArrayMaterialStream();
        private final ArrayMaterialStream outlet = new ArrayMaterialStream();
        /** Last evaluated holdup for the /chemical display (not physics). */
        private final Map<String, Double> lastHoldupMoles = new LinkedHashMap<>();
        private CstrDevice device;

        Cstr(ContinuousProcessBlockEntity owner, MetricSpec.Context targets)
        {
            this.owner = owner;
            this.targets = targets == null ? new MetricSpec.Context() : targets;
        }

        private CstrDevice device(WorldFlowDevice flow)
        {
            if (device == null)
                device = new CstrDevice(flow.id(), ThermoAdapters.enthalpy(),
                        ThermoAdapters.energyBalance(), model);
            return device;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            ArrayInventory holdup = flow.holdup();
            model.setHeated(owner.setting(ContinuousProcessBlockEntity.CONTROLLER_MAX_W) > 0.0);
            model.setStirred(true);
            model.setSealed(true);
            model.setPressureBoostKpa(Math.max(0.0, owner.pressurePa() - 101_325.0) / 1000.0);

            merge(flow, context.inputStreams(), feed);
            outlet.clear();
            LinkedHashMap<String, Double> parameters = new LinkedHashMap<>();
            parameters.put(CstrDevice.PARAMETER_HEAT_DUTY, controllerDutyW(holdup, feed));
            parameters.put(CstrDevice.PARAMETER_OVERFLOW, 1.0);
            parameters.put(CstrDevice.PARAMETER_PRESSURE, owner.pressurePa());
            Map<String, MaterialStream> inputs = feed.totalMolarFlow() > 0.0
                    ? Map.of("in", feed) : Map.of();
            try
            {
                device(flow).evaluate(new DeviceContext(flow.id(), context.dtSeconds(), inputs,
                        Map.of("out", outlet), holdup, parameters));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode()),
                        errorLines(exception));
                throw exception;
            }
            // the reaction the reactor actually runs defines the plant target;
            // nothing here knows a substance id
            targets.observe(flow.id(), model.lastEligibleReactions());
            distribute(flow, context, outlet);
            publish(holdup, feed, outlet);
        }

        /**
         * Isothermal duty controller. The tier-2 enthalpy basis is sensible-only
         * (the game substance data has no formation enthalpy), so a reaction
         * produces a spurious heat-capacity term proportional to
         * {@code deltaCp*(T-Tref)}. A CSTR is normally run isothermal, so the
         * controller feeds forward the previous step's reaction and feed
         * sensible heat and adds a P term; the reactor then holds its setpoint
         * instead of being dragged by the tier-2 artefact.
         */
        private double controllerDutyW(ArrayInventory holdup, MaterialStream feed)
        {
            double maximum = Math.max(0.0, owner.setting(ContinuousProcessBlockEntity.CONTROLLER_MAX_W));
            if (maximum <= 0.0) return 0.0;
            double temperatureK = holdup.temperatureK();
            double heatCapacity;
            try
            {
                heatCapacity = ThermoAdapters.energyBalance().heatCapacityJPerK(holdup);
            }
            catch (RuntimeException exception)
            {
                heatCapacity = 0.0;
            }
            double reactionW = 0.0;
            for (Map.Entry<String, Double> entry : model.lastRatesMolPerSecond().entrySet())
            {
                if (entry.getValue() == 0.0) continue;
                reactionW += entry.getValue() * molarEnthalpy(entry.getKey(), holdup.phase(), temperatureK);
            }
            double feedSensibleW = 0.0;
            for (SpeciesId species : feed.components())
            {
                double flow = feed.molarFlow(species);
                if (!(flow > 0.0)) continue;
                feedSensibleW += flow * (molarEnthalpy(species.value(), feed.phase(), feed.temperatureK())
                        - molarEnthalpy(species.value(), holdup.phase(), temperatureK));
            }
            double feedbackW = heatCapacity * (owner.targetTemperatureK() - temperatureK);
            double duty = reactionW - feedSensibleW + feedbackW;
            return Math.max(-maximum, Math.min(maximum, duty));
        }

        private static double molarEnthalpy(String species, Phase phase, double temperatureK)
        {
            return ThermoAdapters.enthalpy().molarEnthalpyJPerMol(new SpeciesId(species), phase,
                    temperatureK, 101_325.0);
        }

        private void publish(ArrayInventory holdup, MaterialStream in, MaterialStream out)
        {
            MetricSpec spec = targets.spec();
            Map<String, Double> feedMoles = streamMoles(in);
            lastHoldupMoles.clear();
            lastHoldupMoles.putAll(inventoryMoles(holdup));
            String target = spec == null ? "" : spec.targetProduct();
            String limiting = spec == null ? "" : spec.limitingReactant(feedMoles);
            double targetRate = spec == null ? 0.0
                    : model.lastRatesMolPerSecond().getOrDefault(target, 0.0);
            double catalyst = catalystMass(holdup);
            double heatCapacity = 0.0;
            try
            {
                heatCapacity = ThermoAdapters.energyBalance().heatCapacityJPerK(holdup);
            }
            catch (RuntimeException ignored)
            {
                // reported through the heat_capacity metric being zero
            }
            // V10.4: single-pass conversion of the limiting reactant; 0 when
            // the plant has no limiting reactant (or no feed).
            double conversion = conversion(limiting, in, out);
            LinkedHashMap<String, String> metrics = new LinkedHashMap<>(panel(
                    "temperature_k", format(holdup.temperatureK(), 2),
                    "target_k", format(owner.targetTemperatureK(), 2),
                    "pressure_kpa", format(holdup.pressurePa() / 1000.0, 1),
                    "holdup_mol", format(holdup.totalAmount(), 4),
                    "feed_mol_s", format(in.totalMolarFlow(), 4),
                    "feed_k", format(in.temperatureK(), 2),
                    "outlet_mol_s", format(out.totalMolarFlow(), 4),
                    "target_species", target,
                    "limiting_reactant", limiting,
                    "target_flow_mol_s", format(targetRate, 6),
                    "reactions", model.lastEligibleReactions().size(),
                    "catalyst_g", format(catalyst, 2),
                    "heat_capacity_j_k", format(heatCapacity, 1),
                    "duty_w", format(controllerDutyW(holdup, in), 1)));
            metrics.put("conversion_sp", format(conversion, 4));
            owner.publish("running", metrics, List.of());
            observeConversion(conversion);
        }

        /**
         * V10.4 single-pass conversion: {@code 1 - outlet limiting moles /
         * feed limiting moles}, clamped to 0..1. 0 when there is no limiting
         * reactant (no feed, no target reaction or a limiting species absent
         * from the feed), so a partially configured unit can never fake a
         * completed challenge.
         */
        private static double conversion(String limiting, MaterialStream in, MaterialStream out)
        {
            if (limiting == null || limiting.isBlank()) return 0.0;
            double feed = in.molarFlow(new SpeciesId(limiting));
            if (!(feed > 0.0) || !Double.isFinite(feed)) return 0.0;
            double outlet = out.molarFlow(new SpeciesId(limiting));
            if (!Double.isFinite(outlet)) return 0.0;
            return Math.max(0.0, Math.min(1.0, 1.0 - outlet / feed));
        }

        /** V10.4: the reading feeds the dimension's challenge book. */
        private void observeConversion(double conversion)
        {
            net.minecraft.world.level.Level level = owner.getLevel();
            if (level == null) return;
            ChallengeBook.forDimension(level.dimension().location().toString())
                    .observeConversion(conversion, level.getGameTime());
        }

        /** Total mass of the catalysts declared by the observed reaction. */
        private double catalystMass(ArrayInventory holdup)
        {
            double grams = 0.0;
            for (String catalyst : targets.catalystIds()) grams += holderMass(holdup, catalyst);
            return grams;
        }

        private double holderMass(ArrayInventory holdup, String species)
        {
            SpeciesId id = new SpeciesId(species);
            double mol = holdup.amount(id);
            return mol * SubstanceManager.getOrFallback(species).molarMass();
        }

        @Override
        public void commit(WorldFlowDevice flow)
        {
            flow.container().setTemperature(Math.max(0.0,
                    flow.holdup().temperatureK() - 273.15));
        }

        @Override
        public String describe()
        {
            MetricSpec spec = targets.spec();
            return "cstr " + (spec == null ? "target=none"
                    : "target=" + spec.targetProduct() + " limiting="
                    + spec.limitingReactant(lastHoldupMoles))
                    + " reactions=" + model.lastEligibleReactions().size()
                    + " rates=" + model.lastRatesMolPerSecond().size();
        }
    }

    // --------------------------------------------------------------- FLASH ----

    static final class Flash implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final MetricSpec.Context targets;
        private final ArrayMaterialStream feed = new ArrayMaterialStream();
        private final ArrayMaterialStream vleFeed = new ArrayMaterialStream();
        private final ArrayMaterialStream nonVolatile = new ArrayMaterialStream();
        private final ArrayMaterialStream vapour = new ArrayMaterialStream();
        private final ArrayMaterialStream liquid = new ArrayMaterialStream();
        private FlashDrumDevice device;
        /** Last flash was single phase: "vapour"/"liquid", null for two phases. */
        private String singlePhaseState;
        /**
         * Mass routed by the last evaluation of the current fixed step. A
         * recycle solver evaluates the unit more than once per step; the
         * cumulative totals are rebuilt from the base plus the latest step,
         * never double counted.
         */
        private double stepVapourMass;
        private double stepLiquidMass;
        private double stepFeedMass;
        private double stepNonVolatileMass;
        private double vapourMassTotal;
        private double liquidMassTotal;
        private double feedMassTotal;
        private double nonVolatileMassTotal;
        private int accumulatedStep = -1;
        private double vapourMassBase;
        private double liquidMassBase;
        private double feedMassBase;
        private double nonVolatileMassBase;

        Flash(ContinuousProcessBlockEntity owner, MetricSpec.Context targets)
        {
            this.owner = owner;
            this.targets = targets == null ? new MetricSpec.Context() : targets;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, context.inputStreams(), feed);
            int ordinal = flow.stepOrdinal();
            beginAccounting(ordinal);
            if (!(feed.totalMolarFlow() > 0.0))
            {
                stepVapourMass = 0.0;
                stepLiquidMass = 0.0;
                stepFeedMass = 0.0;
                stepNonVolatileMass = 0.0;
                applyAccounting();
                owner.publish("idle", panel("feed_mol_s", "0",
                        "vapour_total_g", format(vapourMassTotal, 3),
                        "liquid_total_g", format(liquidMassTotal, 3)), List.of());
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                return;
            }
            String vapourPort = vapourPort(context);
            vapour.clear();
            liquid.clear();
            // The VLE dataset only covers a handful of species. Species without
            // Antoine data (mineral acid, catalyst, ...) are non-volatile: they
            // leave with the liquid instead of failing the whole flash.
            vleFeed.clear();
            nonVolatile.clear();
            double vleFlow = 0.0;
            for (SpeciesId species : feed.components())
            {
                double componentFlow = feed.molarFlow(species);
                if (!(componentFlow > 0.0) || !Double.isFinite(componentFlow)) continue;
                if (ThermoAdapters.hasVleData(species.value()))
                {
                    vleFeed.setMolarFlow(species, componentFlow);
                    vleFlow += componentFlow;
                }
                else
                {
                    nonVolatile.setMolarFlow(species, componentFlow);
                }
            }
            copyState(feed, vleFeed, feed.phase());
            copyState(feed, nonVolatile, Phase.LIQUID);
            MetricSpec spec = targets.spec();
            String target = spec == null ? "" : spec.targetProduct();
            double feedTargetFraction = spec == null ? 0.0 : moleFraction(feed, target);
            singlePhaseState = null;
            try
            {
                if (vleFlow > 0.0)
                {
                    if (device == null) device = new FlashDrumDevice(flow.id(), ThermoAdapters.vle());
                    Map<String, MutableMaterialStream> outputs = Map.of(
                            "vapour", vapour, "liquid", liquid);
                    LinkedHashMap<String, Double> parameters = new LinkedHashMap<>();
                    parameters.put(FlashDrumDevice.PARAMETER_TEMPERATURE, owner.targetTemperatureK());
                    parameters.put(FlashDrumDevice.PARAMETER_PRESSURE, owner.pressurePa());
                    device.evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                            Map.of("feed", vleFeed), outputs, flow.holdup(), parameters));
                    SinglePhaseFlashException.State state = device.lastSinglePhaseState();
                    if (state != null)
                    {
                        singlePhaseState = state == SinglePhaseFlashException.State.SUPERHEATED_VAPOUR
                                ? "vapour" : "liquid";
                    }
                }
            }
            catch (DeviceException exception)
            {
                List<String> lines = new ArrayList<>(errorLines(exception));
                lines.add("feed: T=" + format(feed.temperatureK(), 2) + " K, target="
                        + (spec == null ? "none" : target)
                        + ", z(target)=" + format(feedTargetFraction, 4) + ", flow="
                        + format(feed.totalMolarFlow(), 4)
                        + " mol/s, non-volatile=" + format(nonVolatile.totalMolarFlow(), 4) + " mol/s");
                owner.publish("error", panel("error", exception.diagnosticCode(),
                        "feed_k", format(feed.temperatureK(), 2),
                        "z_target", format(feedTargetFraction, 4)), lines);
                throw exception;
            }
            for (SpeciesId species : nonVolatile.components())
            {
                double componentFlow = nonVolatile.molarFlow(species);
                if (componentFlow > 0.0 && Double.isFinite(componentFlow))
                    liquid.addMolarFlow(species, componentFlow);
            }
            if (vleFlow <= 0.0)
            {
                liquid.setTemperatureK(owner.targetTemperatureK());
                liquid.setPressurePa(owner.pressurePa());
                liquid.setPhase(Phase.LIQUID);
            }
            LinkedHashMap<String, MaterialStream> routed = new LinkedHashMap<>();
            if (vapourPort != null) routed.put(vapourPort, vapour);
            for (String port : context.outputStreams().keySet())
                if (!port.equals(vapourPort)) routed.put(port, liquid);
            route(context, routed);

            stepVapourMass = massOfStream(vapour, context.dtSeconds());
            stepLiquidMass = massOfStream(liquid, context.dtSeconds());
            stepFeedMass = massOfStream(feed, context.dtSeconds());
            stepNonVolatileMass = massOfStream(nonVolatile, context.dtSeconds());
            applyAccounting();
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("temperature_k", format(vapour.temperatureK(), 2));
            values.put("pressure_kpa", format(owner.pressurePa() / 1000.0, 1));
            values.put("feed_mol_s", format(feed.totalMolarFlow(), 5));
            values.put("vapour_mol_s", format(vapour.totalMolarFlow(), 5));
            values.put("liquid_mol_s", format(liquid.totalMolarFlow(), 5));
            values.put("vapour_fraction", format(feed.totalMolarFlow() > 0
                    ? vapour.totalMolarFlow() / feed.totalMolarFlow() : 0.0, 4));
            // generic target rows: the plant's MetricSpec decides which species is
            // the product, this unit only reports its split across the outlets
            if (spec != null)
            {
                values.put("target_species", target);
                values.put("z_target", format(moleFraction(feed, target), 4));
                values.put("y_target", format(moleFraction(vapour, target), 4));
                values.put("x_target", format(moleFraction(liquid, target), 4));
            }
            // composition of every VLE-capable component, dominant first. The
            // keys are derived from the species id, so nothing is hard-coded;
            // the P3.4-B flash test reads z_ethanol/y_ethanol/x_ethanol, which
            // are still produced (now as overall mole fractions).
            List<SpeciesId> vleSpecies = new ArrayList<>();
            for (SpeciesId species : feed.components())
                if (ThermoAdapters.hasVleData(species.value())) vleSpecies.add(species);
            vleSpecies.sort((first, second) ->
                    Double.compare(feed.molarFlow(second), feed.molarFlow(first)));
            for (SpeciesId species : vleSpecies)
            {
                values.put("z_" + species.value(), format(moleFraction(feed, species.value()), 4));
                values.put("y_" + species.value(), format(moleFraction(vapour, species.value()), 4));
                values.put("x_" + species.value(), format(moleFraction(liquid, species.value()), 4));
            }
            values.put("nonvolatile_mol_s", format(nonVolatile.totalMolarFlow(), 5));
            values.put("nonvolatile_total_g", format(nonVolatileMassTotal, 3));
            values.put("feed_total_g", format(feedMassTotal, 2));
            values.put("vapour_total_g", format(vapourMassTotal, 2));
            values.put("liquid_total_g", format(liquidMassTotal, 2));
            List<String> flashDiagnostics = new ArrayList<>();
            if (singlePhaseState != null)
            {
                values.put("single_phase", singlePhaseState);
                flashDiagnostics.add("FLASH_SINGLE_PHASE: feed is entirely "
                        + ("vapour".equals(singlePhaseState) ? "superheated vapour" : "subcooled liquid")
                        + "; all material is routed to the " + singlePhaseState + " outlet");
            }
            owner.publish("flashed", values, flashDiagnostics);
        }

        private static void copyState(MaterialStream source, MutableMaterialStream target, Phase phase)
        {
            target.setTemperatureK(source.temperatureK());
            target.setPressurePa(source.pressurePa());
            target.setPhase(phase);
        }

        private void beginAccounting(int ordinal)
        {
            if (ordinal == accumulatedStep) return;
            accumulatedStep = ordinal;
            vapourMassBase = vapourMassTotal;
            liquidMassBase = liquidMassTotal;
            feedMassBase = feedMassTotal;
            nonVolatileMassBase = nonVolatileMassTotal;
        }

        private void applyAccounting()
        {
            vapourMassTotal = vapourMassBase + stepVapourMass;
            liquidMassTotal = liquidMassBase + stepLiquidMass;
            feedMassTotal = feedMassBase + stepFeedMass;
            nonVolatileMassTotal = nonVolatileMassBase + stepNonVolatileMass;
        }

        private static double massOfStream(MaterialStream stream, double dtSeconds)
        {
            double grams = 0.0;
            for (SpeciesId species : stream.components())
            {
                double flow = stream.molarFlow(species);
                if (flow <= 0.0) continue;
                grams += flow * dtSeconds
                        * SubstanceManager.getOrFallback(species.value()).molarMass();
            }
            return grams;
        }

        /** The {@code up} face is the vapour outlet; without one the vapour vents. */
        private static String vapourPort(DeviceContext context)
        {
            return context.outputStreams().containsKey("up") ? "up" : null;
        }

        @Override
        public String describe()
        {
            MetricSpec spec = targets.spec();
            return "flash " + (spec == null ? "target=none" : "target=" + spec.targetProduct())
                    + " feed=" + format(feed.totalMolarFlow(), 3) + " mol/s vented="
                    + format(vapourMassTotal, 1) + " g";
        }
    }

    // --------------------------------------------------------- HEAT SERVERS ----

    static final class Exchanger implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final ArrayMaterialStream hotIn = new ArrayMaterialStream();
        private final ArrayMaterialStream coldIn = new ArrayMaterialStream();
        private final ArrayMaterialStream hotOut = new ArrayMaterialStream();
        private final ArrayMaterialStream coldOut = new ArrayMaterialStream();

        Exchanger(ContinuousProcessBlockEntity owner)
        {
            this.owner = owner;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, context.inputStreams(), hotIn);
            double coldFlow = owner.coolantFlowLps();
            if (!(hotIn.totalMolarFlow() > 0.0) || !(coldFlow > 0.0))
            {
                owner.publish("idle", panel("hot_mol_s", format(hotIn.totalMolarFlow(), 4),
                        "coolant_l_s", format(coldFlow, 2)), List.of());
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                return;
            }
            coldIn.clear();
            coldIn.setTemperatureK(owner.coolantTemperatureK());
            coldIn.setPressurePa(101_325.0);
            coldIn.setPhase(Phase.LIQUID);
            // utility water: volumetric flow -> molar flow (1 kg/L, 18.015 g/mol)
            coldIn.setMolarFlow(new SpeciesId("water"), coldFlow * 1000.0 / 18.015);
            hotOut.clear();
            coldOut.clear();

            // UA guard: the LMTD duty solve has no solution once the duty would
            // cool the hot outlet below the cold inlet (a temperature cross).
            // A real condenser is sized so that this never happens; cap the UA
            // at a fraction of the hot-side capacity flow instead of letting the
            // solve fail on a fictitious area.
            double hotCapacityWPerK = 0.0;
            for (SpeciesId species : hotIn.components())
            {
                double componentFlow = hotIn.molarFlow(species);
                if (componentFlow > 0.0)
                    hotCapacityWPerK += componentFlow * ThermoAdapters.molarHeatCapacity(species.value(),
                            hotIn.phase());
            }
            double ua = owner.uaWPerK();
            if (hotCapacityWPerK > 0.0) ua = Math.min(ua, 0.25 * hotCapacityWPerK);

            Map<String, MutableMaterialStream> outputs = Map.of(
                    "hot_out", hotOut, "cold_out", coldOut);
            try
            {
                new HeatExchangerDevice(flow.id(), ThermoAdapters.enthalpy(), ua)
                        .evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                                Map.of("hot_in", hotIn, "cold_in", coldIn), outputs,
                                flow.holdup(), Map.of()));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode()),
                        errorLines(exception));
                throw exception;
            }
            distribute(flow, context, hotOut);
            double duty = enthalpyFlow(hotIn) - enthalpyFlow(hotOut);
            owner.publish("cooling", panel(
                    "hot_in_k", format(hotIn.temperatureK(), 2),
                    "hot_out_k", format(hotOut.temperatureK(), 2),
                    "cold_in_k", format(coldIn.temperatureK(), 2),
                    "cold_out_k", format(coldOut.temperatureK(), 2),
                    "duty_w", format(duty, 1),
                    "ua_w_per_k", format(ua, 1),
                    "coolant_l_s", format(coldFlow, 2)), List.of());
        }

        private static double enthalpyFlow(MaterialStream stream)
        {
            double total = 0.0;
            for (SpeciesId species : stream.components())
            {
                double flow = stream.molarFlow(species);
                if (flow <= 0.0) continue;
                total += flow * ThermoAdapters.molarHeatCapacity(species.value(), stream.phase())
                        * (stream.temperatureK() - 298.15);
            }
            return total;
        }

        @Override
        public String describe()
        {
            return "hx ua=" + format(owner.uaWPerK(), 1) + " W/K";
        }
    }

    static final class Heater implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final ArrayMaterialStream in = new ArrayMaterialStream();
        private final ArrayMaterialStream out = new ArrayMaterialStream();

        Heater(ContinuousProcessBlockEntity owner)
        {
            this.owner = owner;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, context.inputStreams(), in);
            out.clear();
            if (!(in.totalMolarFlow() > 0.0))
            {
                owner.publish("idle", panel("in_mol_s", "0", "duty_w",
                        format(owner.heatDutyW(), 1)), List.of());
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                return;
            }
            try
            {
                new HeaterDevice(flow.id(), ThermoAdapters.enthalpy(), owner.heatDutyW())
                        .evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                                Map.of("in", in), Map.of("out", out), flow.holdup(),
                                Map.of(HeaterDevice.PARAMETER_DUTY, owner.heatDutyW())));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode()),
                        errorLines(exception));
                throw exception;
            }
            distribute(flow, context, out);
            owner.publish("heating", panel(
                    "in_k", format(in.temperatureK(), 2),
                    "out_k", format(out.temperatureK(), 2),
                    "duty_w", format(owner.heatDutyW(), 1),
                    "flow_mol_s", format(in.totalMolarFlow(), 4)), List.of());
        }

        @Override
        public String describe()
        {
            return "heater duty=" + format(owner.heatDutyW(), 0) + " W";
        }
    }

    // ---------------------------------------------------------- compressor ----

    /**
     * Gas compressor: every connected inlet is the gas feed, every connected
     * outlet gets the compressed gas (the flowsheet port names stay face-based;
     * the core device sees the {@code gas_in}/{@code gas_out} convention). The
     * gas phase is forced on the aggregated stream because this block is a gas
     * service device. The core {@link CompressorDevice} supplies the isentropic
     * temperature rise, the pressure ratio and the shaft power; the GUI settings
     * mirror its parameters.
     */
    static final class Compressor implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final ArrayMaterialStream in = new ArrayMaterialStream();
        private final ArrayMaterialStream out = new ArrayMaterialStream();

        Compressor(ContinuousProcessBlockEntity owner)
        {
            this.owner = owner;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, context.inputStreams(), in);
            in.setPhase(Phase.GAS);
            out.clear();
            if (!(in.totalMolarFlow() > 0.0))
            {
                owner.publish("idle", panel("in_mol_s", "0",
                        "ratio", format(owner.pressureRatio(), 2)), List.of());
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                return;
            }

            Map<String, Double> parameters = new LinkedHashMap<>();
            parameters.put(CompressorDevice.PARAMETER_PRESSURE_RATIO, owner.pressureRatio());
            parameters.put(CompressorDevice.PARAMETER_ISENTROPIC_EFFICIENCY,
                    owner.isentropicEfficiency());
            parameters.put(CompressorDevice.PARAMETER_CP, owner.cpJPerMolK());
            parameters.put(CompressorDevice.PARAMETER_GAMMA, owner.gamma());
            parameters.put(CompressorDevice.PARAMETER_POWER, owner.compressorPowerW());
            CompressorDevice device = new CompressorDevice(flow.id());
            try
            {
                device.evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                        Map.of(CompressorDevice.PORT_GAS_IN, in),
                        Map.of(CompressorDevice.PORT_GAS_OUT, out),
                        flow.holdup(), parameters));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode()),
                        errorLines(exception));
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                throw exception;
            }
            distribute(flow, context, out);
            owner.publish("compressing", panel(
                    "ratio", format(owner.pressureRatio(), 2),
                    "efficiency_pct", format(owner.isentropicEfficiency() * 100.0, 0),
                    "inlet_k", format(in.temperatureK(), 2),
                    "outlet_k", format(out.temperatureK(), 2),
                    "outlet_kpa", format(out.pressurePa() / 1000.0, 1),
                    "power_w", format(device.lastPowerW(), 1),
                    "in_mol_s", format(in.totalMolarFlow(), 4)), List.of());
        }

        @Override
        public String describe()
        {
            return "compressor r=" + format(owner.pressureRatio(), 2)
                    + " eta=" + format(owner.isentropicEfficiency(), 2);
        }
    }

    // -------------------------------------------------------------- absorber ----

    /**
     * Packed gas absorber: GAS input streams are the gas feed, LIQUID/AQUEOUS
     * input streams are the solvent feed. The {@code up} face is the offgas
     * outlet (vented when not connected, like the flash drum); every other
     * output face carries the rich liquid. The core {@link AbsorberDevice}
     * transfers one solute species; the block's {@code solute} setting selects
     * it, otherwise the dominant gas component is used and published so the
     * choice is never hidden.
     */
    static final class Absorber implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final ArrayMaterialStream gasIn = new ArrayMaterialStream();
        private final ArrayMaterialStream solventIn = new ArrayMaterialStream();
        private final ArrayMaterialStream offgas = new ArrayMaterialStream();
        private final ArrayMaterialStream richLiquid = new ArrayMaterialStream();

        Absorber(ContinuousProcessBlockEntity owner)
        {
            this.owner = owner;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, byPhase(context.inputStreams(), true), gasIn);
            gasIn.setPhase(Phase.GAS);
            merge(flow, byPhase(context.inputStreams(), false), solventIn);
            solventIn.setPhase(Phase.LIQUID);
            offgas.clear();
            richLiquid.clear();

            SpeciesId solute = chooseSolute(gasIn);
            if (solute == null || !(gasIn.totalMolarFlow() > 0.0)
                    || !(solventIn.totalMolarFlow() > 0.0))
            {
                owner.publish("idle", panel("gas_mol_s", format(gasIn.totalMolarFlow(), 5),
                        "solvent_mol_s", format(solventIn.totalMolarFlow(), 5)), List.of());
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                return;
            }

            Map<String, Double> parameters = new LinkedHashMap<>();
            parameters.put(AbsorberDevice.PARAMETER_HENRY_CONSTANT, owner.henryConstant());
            parameters.put(AbsorberDevice.PARAMETER_KLA_PER_S, owner.klaPerSecond());
            parameters.put(AbsorberDevice.PARAMETER_CONTACT_VOLUME, owner.contactVolumeM3());
            parameters.put(AbsorberDevice.PARAMETER_LIQUID_GAS_RATIO, owner.liquidGasRatio());
            parameters.put(AbsorberDevice.PARAMETER_PRESSURE, owner.pressurePa());
            AbsorberDevice device = new AbsorberDevice(flow.id(), solute);
            try
            {
                device.evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                        Map.of(AbsorberDevice.PORT_GAS_IN, gasIn,
                                AbsorberDevice.PORT_SOLVENT_IN, solventIn),
                        Map.of(AbsorberDevice.PORT_OFFGAS, offgas,
                                AbsorberDevice.PORT_RICH_LIQUID, richLiquid),
                        flow.holdup(), parameters));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode(),
                        "solute", solute.value()), errorLines(exception));
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                throw exception;
            }

            LinkedHashMap<String, MaterialStream> routed = new LinkedHashMap<>();
            if (context.outputStreams().containsKey("up")) routed.put("up", offgas);
            for (String port : context.outputStreams().keySet())
                if (!"up".equals(port)) routed.put(port, richLiquid);
            route(context, routed);

            AbsorberDevice.Result result = device.lastResult();
            double saturation = solventIn.totalMolarFlow() > 0.0
                    ? Math.max(0.0, Math.min(1.0,
                            result.absorbedMolPerSecond() / solventIn.totalMolarFlow()))
                    : 0.0;
            owner.publish("absorbing", panel(
                    "solute", solute.value(),
                    "absorbed_mol_s", format(result.absorbedMolPerSecond(), 6),
                    "gas_mol_s", format(gasIn.totalMolarFlow(), 5),
                    "solvent_mol_s", format(solventIn.totalMolarFlow(), 5),
                    "offgas_mol_s", format(offgas.totalMolarFlow(), 5),
                    "offgas_solute_frac", format(moleFraction(offgas, solute.value()), 4),
                    "pressure_drop_pa", format(result.pressureDropPa(), 1),
                    "offgas_kpa", format(result.offgasPressurePa() / 1000.0, 1),
                    "saturation", format(saturation, 4),
                    "equilibrium_mol_m3", format(result.equilibriumConcentrationMolPerM3(), 4)),
                    List.of());
        }

        private SpeciesId chooseSolute(MaterialStream gas)
        {
            String configured = owner.solute();
            if (!configured.isEmpty())
            {
                SpeciesId requested = new SpeciesId(configured);
                if (gas.molarFlow(requested) > 0.0) return requested;
            }
            SpeciesId dominant = null;
            double bestFlow = -1.0;
            for (SpeciesId species : gas.components())
            {
                double flow = gas.molarFlow(species);
                if (flow > bestFlow)
                {
                    bestFlow = flow;
                    dominant = species;
                }
            }
            return dominant;
        }

        /** Keeps the inputs whose stream phase is (or is not) gas. */
        private static Map<String, MaterialStream> byPhase(Map<String, MaterialStream> inputs,
                                                           boolean gas)
        {
            Map<String, MaterialStream> filtered = new LinkedHashMap<>();
            for (Map.Entry<String, MaterialStream> entry : inputs.entrySet())
            {
                MaterialStream stream = entry.getValue();
                if (stream == null) continue;
                if ((stream.phase() == Phase.GAS) == gas) filtered.put(entry.getKey(), stream);
            }
            return filtered;
        }

        @Override
        public String describe()
        {
            return "absorber H=" + format(owner.henryConstant(), 2)
                    + " kla=" + format(owner.klaPerSecond(), 3)
                    + " L/G=" + format(owner.liquidGasRatio(), 2);
        }
    }

    // ------------------------------------------------------- gas separation ----

    /**
     * Adsorptive gas separation (PSA/TSA) block adapter.
     *
     * <p>Every connected input face merges into the GAS feed. Outlet faces are
     * mapped by convention: {@code up} is the A-rich regenerated product,
     * {@code down} is the B-rich raffinate and every other connected outlet is
     * the purge vent (when only two outlets are wired, no vent is routed). The
     * two species come from the feed: the block's {@code solute} setting pins
     * species A when present, otherwise the two largest gas components are
     * used and published, so the choice is never hidden. The core
     * {@link GasSeparationDevice} owns the competitive Langmuir model; this
     * adapter only maps faces and publishes composition, selectivity,
     * saturation and regeneration energy.</p>
     */
    static final class GasSeparation implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final ArrayMaterialStream feed = new ArrayMaterialStream();
        private final ArrayMaterialStream productA = new ArrayMaterialStream();
        private final ArrayMaterialStream productB = new ArrayMaterialStream();
        private final ArrayMaterialStream vent = new ArrayMaterialStream();

        GasSeparation(ContinuousProcessBlockEntity owner)
        {
            this.owner = owner;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, context.inputStreams(), feed);
            feed.setPhase(Phase.GAS);
            productA.clear();
            productB.clear();
            vent.clear();

            SpeciesId[] pair = choosePair(feed);
            if (pair == null || !(feed.totalMolarFlow() > 0.0))
            {
                owner.publish("idle", panel("feed_mol_s", format(feed.totalMolarFlow(), 5),
                        "mode", "gas separation"), List.of(
                        "need at least two gas components, got " + feed.components()));
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                return;
            }
            SpeciesId speciesA = pair[0];
            SpeciesId speciesB = pair[1];

            Map<String, Double> parameters = new LinkedHashMap<>();
            parameters.put(GasSeparationDevice.PARAMETER_ADSORBENT_MASS, owner.adsorbentMassKg());
            parameters.put(GasSeparationDevice.PARAMETER_QMAX, owner.qmaxMolPerKg());
            parameters.put(GasSeparationDevice.PARAMETER_AFFINITY_A, owner.affinityAPaInv());
            parameters.put(GasSeparationDevice.PARAMETER_AFFINITY_B, owner.affinityBPaInv());
            parameters.put(GasSeparationDevice.PARAMETER_PRESSURE, owner.pressurePa());
            parameters.put(GasSeparationDevice.PARAMETER_TEMPERATURE, owner.targetTemperatureK());
            parameters.put(GasSeparationDevice.PARAMETER_REGENERATION_ENERGY,
                    owner.regenerationEnergyJPerMol());
            GasSeparationDevice device = new GasSeparationDevice(flow.id(), speciesA, speciesB);
            try
            {
                device.evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                        Map.of(GasSeparationDevice.PORT_FEED, feed),
                        Map.of(GasSeparationDevice.PORT_PRODUCT_A, productA,
                                GasSeparationDevice.PORT_PRODUCT_B, productB,
                                GasSeparationDevice.PORT_VENT, vent),
                        flow.holdup(), parameters));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode(),
                        "species_a", speciesA.value(), "species_b", speciesB.value()),
                        errorLines(exception));
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                throw exception;
            }

            LinkedHashMap<String, MaterialStream> routed = new LinkedHashMap<>();
            Collection<String> ports = context.outputStreams().keySet();
            String aPort = pickPort(ports, "up", "north", "south", "east", "west", "down");
            String bPort = pickPort(ports, "down", "east", "west", "north", "south", "up");
            if (aPort != null) routed.put(aPort, productA);
            if (bPort != null && !bPort.equals(aPort)) routed.put(bPort, productB);
            for (String port : ports)
                if (!routed.containsKey(port)) routed.put(port, vent);
            route(context, routed);

            GasSeparationDevice.Result result = device.lastResult();
            owner.publish("separating", panel(
                    "species_a", speciesA.value(),
                    "species_b", speciesB.value(),
                    "feed_mol_s", format(feed.totalMolarFlow(), 6),
                    "product_a_mol_s", format(productA.totalMolarFlow(), 6),
                    "product_b_mol_s", format(productB.totalMolarFlow(), 6),
                    "vent_mol_s", format(vent.totalMolarFlow(), 6),
                    "selectivity_a", format(result.selectivity().getOrDefault(speciesA, 0.0), 4),
                    "selectivity_b", format(result.selectivity().getOrDefault(speciesB, 0.0), 4),
                    "saturation", format(result.saturation(), 4),
                    "adsorbent_mass_kg", format(owner.adsorbentMassKg(), 3),
                    "qmax_mol_per_kg", format(owner.qmaxMolPerKg(), 4),
                    "regen_energy_j", format(result.regenerationEnergyJ(), 1),
                    "pressure_kpa", format(owner.pressurePa() / 1000.0, 1)),
                    List.of());
        }

        /**
         * Species A is the configured {@code solute} when the feed carries it,
         * otherwise the largest component; species B is the largest remaining
         * component. {@code null} means the feed cannot be separated.
         */
        private SpeciesId[] choosePair(MaterialStream gas)
        {
            String configured = owner.solute();
            SpeciesId preferred = null;
            if (!configured.isEmpty())
            {
                SpeciesId requested = new SpeciesId(configured);
                if (gas.molarFlow(requested) > 0.0) preferred = requested;
            }
            SpeciesId largest = null;
            double largestFlow = -1.0;
            for (SpeciesId species : gas.components())
            {
                double flow = gas.molarFlow(species);
                if (flow > largestFlow)
                {
                    largestFlow = flow;
                    largest = species;
                }
            }
            SpeciesId speciesA = preferred != null ? preferred : largest;
            SpeciesId speciesB = null;
            double bestFlow = 0.0;
            for (SpeciesId species : gas.components())
            {
                if (species.equals(speciesA)) continue;
                double flow = gas.molarFlow(species);
                if (flow > bestFlow)
                {
                    bestFlow = flow;
                    speciesB = species;
                }
            }
            if (speciesA == null || speciesB == null || !(bestFlow > 0.0)) return null;
            return new SpeciesId[] {speciesA, speciesB};
        }

        @Override
        public String describe()
        {
            return "gas separation qmax=" + format(owner.qmaxMolPerKg(), 3)
                    + " mol/kg mass=" + format(owner.adsorbentMassKg(), 2) + " kg";
        }
    }

    // --------------------------------------------------------------- roaster ----

    /**
     * Solids roaster: SOLID input streams are the carbonate feed, GAS input
     * streams are the atmosphere. The {@code up} face is the offgas outlet
     * (vented when not connected, like the flash drum); every other output face
     * carries the roasted solids. The core {@link RoasterDevice} decomposes one
     * carbonate to oxide + gas product (default limestone calcination); its
     * kinetics use the block's temperature, residence time / holdup, segment
     * count, Arrhenius A/Ea and O2 partial pressure.
     */
    static final class Roaster implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final ArrayMaterialStream solidIn = new ArrayMaterialStream();
        private final ArrayMaterialStream gasIn = new ArrayMaterialStream();
        private final ArrayMaterialStream solidOut = new ArrayMaterialStream();
        private final ArrayMaterialStream offgas = new ArrayMaterialStream();

        Roaster(ContinuousProcessBlockEntity owner)
        {
            this.owner = owner;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, byPhase(context.inputStreams(), true), gasIn);
            gasIn.setPhase(Phase.GAS);
            merge(flow, byPhase(context.inputStreams(), false), solidIn);
            solidIn.setPhase(Phase.SOLID);
            solidOut.clear();
            offgas.clear();

            if (!(solidIn.totalMolarFlow() > 0.0))
            {
                owner.publish("idle", panel(
                        "temperature_k", format(owner.targetTemperatureK(), 2),
                        "gas_mol_s", format(gasIn.totalMolarFlow(), 5)), List.of(
                        "no solid carbonate feed"));
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                return;
            }

            Map<String, Double> parameters = new LinkedHashMap<>();
            parameters.put(RoasterDevice.PARAMETER_TEMPERATURE, owner.targetTemperatureK());
            parameters.put(RoasterDevice.PARAMETER_RESIDENCE, owner.roasterResidenceS());
            parameters.put(RoasterDevice.PARAMETER_SEGMENT_COUNT, (double) owner.segmentCount());
            parameters.put(RoasterDevice.PARAMETER_O2_PARTIAL, owner.o2PartialPressurePa());
            parameters.put(RoasterDevice.PARAMETER_RATE_CONSTANT, owner.roasterRateConstantPerS());
            parameters.put(RoasterDevice.PARAMETER_ACTIVATION_ENERGY,
                    owner.roasterActivationEnergyJPerMol());
            parameters.put(RoasterDevice.PARAMETER_SOLIDS_HOLDUP, owner.solidsHoldupMol());
            RoasterDevice device = new RoasterDevice(flow.id());
            try
            {
                device.evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                        Map.of(RoasterDevice.PORT_SOLID_IN, solidIn,
                                RoasterDevice.PORT_GAS_IN, gasIn),
                        Map.of(RoasterDevice.PORT_SOLID_OUT, solidOut,
                                RoasterDevice.PORT_OFFGAS, offgas),
                        flow.holdup(), parameters));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode(),
                        "temperature_k", format(owner.targetTemperatureK(), 2),
                        "carbonate_species", device.carbonate().value()), errorLines(exception));
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                throw exception;
            }

            LinkedHashMap<String, MaterialStream> routed = new LinkedHashMap<>();
            if (context.outputStreams().containsKey("up")) routed.put("up", offgas);
            for (String port : context.outputStreams().keySet())
                if (!"up".equals(port)) routed.put(port, solidOut);
            route(context, routed);

            RoasterDevice.Result result = device.lastResult();
            String gasProduct = device.gasProduct().value();
            owner.publish("roasting", panel(
                    "conversion", format(result.conversion(), 4),
                    "rate_constant_per_s", format(result.rateConstantPerSecond(), 3),
                    "residence_time_s", format(result.residenceTimeS(), 1),
                    "segments", Integer.toString(result.segmentCount()),
                    "decomposed_mol_s", format(result.decomposedMolPerSecond(), 6),
                    "temperature_k", format(result.temperatureK(), 2),
                    "o2_partial_pa", format(result.oxygenPartialPressurePa(), 1),
                    "solids_holdup_mol", format(result.solidsHoldupMol(), 3),
                    "carbonate_species", device.carbonate().value(),
                    "oxide_species", device.oxide().value(),
                    "gas_product", gasProduct,
                    "co2_offgas_mol_s",
                    format(offgas.molarFlow(device.gasProduct()), 6),
                    "co2_offgas_frac", format(moleFraction(offgas, gasProduct), 4),
                    "solids_out_mol_s", format(solidOut.totalMolarFlow(), 6)), List.of());
        }

        /** Keeps the inputs whose stream phase is (or is not) gas. */
        private static Map<String, MaterialStream> byPhase(Map<String, MaterialStream> inputs,
                                                           boolean gas)
        {
            Map<String, MaterialStream> filtered = new LinkedHashMap<>();
            for (Map.Entry<String, MaterialStream> entry : inputs.entrySet())
            {
                MaterialStream stream = entry.getValue();
                if (stream == null) continue;
                if ((stream.phase() == Phase.GAS) == gas) filtered.put(entry.getKey(), stream);
            }
            return filtered;
        }

        @Override
        public String describe()
        {
            return "roaster T=" + format(owner.targetTemperatureK(), 2)
                    + "K segments=" + owner.segmentCount()
                    + " A=" + format(owner.roasterRateConstantPerS(), 2);
        }
    }

    // ------------------------------------------------------------ electrolyzer ----

    /**
     * Chlor-alkali membrane electrolyser block adapter.
     *
     * <p>All connected inputs merge into the LIQUID brine feed. Output faces are
     * mapped by convention: {@code up} is the anode chlorine gas, {@code down}
     * the cathode hydrogen gas; the first remaining connected outlet (sorted by
     * face name) is the cathode liquid (NaOH) and the next is the spent brine
     * (anode liquid / depleted brine). Any further outlet stays zero. The core
     * {@link ElectrolyzerDevice} owns the faradaic accounting; this adapter only
     * maps faces and publishes current, voltage, electron flow, product rates
     * and the faradaic efficiency.</p>
     */
    static final class Electrolyzer implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final ArrayMaterialStream brineIn = new ArrayMaterialStream();
        private final ArrayMaterialStream anodeGas = new ArrayMaterialStream();
        private final ArrayMaterialStream cathodeGas = new ArrayMaterialStream();
        private final ArrayMaterialStream cathodeLiquid = new ArrayMaterialStream();
        private final ArrayMaterialStream spentBrine = new ArrayMaterialStream();

        Electrolyzer(ContinuousProcessBlockEntity owner)
        {
            this.owner = owner;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, context.inputStreams(), brineIn);
            brineIn.setPhase(Phase.LIQUID);
            anodeGas.clear();
            cathodeGas.clear();
            cathodeLiquid.clear();
            spentBrine.clear();

            if (!(brineIn.totalMolarFlow() > 0.0))
            {
                owner.publish("idle", panel("current_a", format(owner.electrolyzerCurrentA(), 1),
                        "voltage_v", format(owner.electrolyzerVoltageV(), 2)), List.of(
                        "no liquid brine feed"));
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                return;
            }

            Map<String, Double> parameters = new LinkedHashMap<>();
            parameters.put(ElectrolyzerDevice.PARAMETER_CURRENT, owner.electrolyzerCurrentA());
            parameters.put(ElectrolyzerDevice.PARAMETER_VOLTAGE, owner.electrolyzerVoltageV());
            parameters.put(ElectrolyzerDevice.PARAMETER_FARADAIC_EFFICIENCY,
                    owner.electrolyzerFaradaicEfficiency());
            parameters.put(ElectrolyzerDevice.PARAMETER_MEMBRANE_NA_FRACTION,
                    owner.electrolyzerMembraneNaFraction());
            ElectrolyzerDevice device = new ElectrolyzerDevice(flow.id());
            try
            {
                device.evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                        Map.of(ElectrolyzerDevice.PORT_BRINE_IN, brineIn),
                        Map.of(ElectrolyzerDevice.PORT_ANODE_GAS_OUT, anodeGas,
                                ElectrolyzerDevice.PORT_CATHODE_GAS_OUT, cathodeGas,
                                ElectrolyzerDevice.PORT_CATHODE_LIQUID_OUT, cathodeLiquid,
                                ElectrolyzerDevice.PORT_DEPLETED_BRINE_OUT, spentBrine,
                                ElectrolyzerDevice.PORT_ANODE_LIQUID_OUT, spentBrine),
                        flow.holdup(), parameters));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode(),
                        "current_a", format(owner.electrolyzerCurrentA(), 1)),
                        errorLines(exception));
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                throw exception;
            }
            // The core writes the gas amounts with the brine phase; the outlet
            // faces are gas edges, so publish them as GAS.
            anodeGas.setPhase(Phase.GAS);
            cathodeGas.setPhase(Phase.GAS);

            Collection<String> ports = context.outputStreams().keySet();
            String anodeGasPort = pickPort(ports, "up", "north", "east", "south", "west", "down");
            String cathodeGasPort = pickPort(ports, "down", "east", "west", "north", "south", "up");
            List<String> remaining = new ArrayList<>();
            for (String port : new TreeSet<>(ports))
            {
                if (port.equals(anodeGasPort) || port.equals(cathodeGasPort)) continue;
                remaining.add(port);
            }
            String cathodeLiquidPort = remaining.isEmpty() ? null : remaining.remove(0);
            String spentBrinePort = remaining.isEmpty() ? null : remaining.remove(0);

            LinkedHashMap<String, MaterialStream> routed = new LinkedHashMap<>();
            if (anodeGasPort != null) routed.put(anodeGasPort, anodeGas);
            if (cathodeGasPort != null && !cathodeGasPort.equals(anodeGasPort))
                routed.put(cathodeGasPort, cathodeGas);
            if (cathodeLiquidPort != null) routed.put(cathodeLiquidPort, cathodeLiquid);
            if (spentBrinePort != null) routed.put(spentBrinePort, spentBrine);
            route(context, routed);

            ElectrolyzerDevice.ElectronLedger ledger = device.lastLedger();
            double dt = context.dtSeconds();
            owner.publish("electrolyzing", panel(
                    "current_a", format(owner.electrolyzerCurrentA(), 1),
                    "voltage_v", format(owner.electrolyzerVoltageV(), 2),
                    "faradaic_efficiency", format(owner.electrolyzerFaradaicEfficiency(), 3),
                    "membrane_na_fraction", format(owner.electrolyzerMembraneNaFraction(), 3),
                    "electrons_mol_s", format(ledger.electronsMol() / dt, 8),
                    "chlorine_mol_s", format(ledger.chlorineMol() / dt, 8),
                    "hydrogen_mol_s", format(ledger.hydrogenMol() / dt, 8),
                    "sodium_hydroxide_mol_s", format(ledger.sodiumHydroxideMol() / dt, 8),
                    "electric_power_w", format(ledger.electricEnergyJ() / dt, 2),
                    "charge_c", format(ledger.chargeCoulombs(), 4),
                    "brine_mol_s", format(brineIn.totalMolarFlow(), 6),
                    "gas_total_mol_s", format(anodeGas.totalMolarFlow()
                            + cathodeGas.totalMolarFlow(), 6),
                    "liquid_total_mol_s", format(cathodeLiquid.totalMolarFlow()
                            + spentBrine.totalMolarFlow(), 6)), List.of());
        }

        @Override
        public String describe()
        {
            return "electrolyzer I=" + format(owner.electrolyzerCurrentA(), 0)
                    + " A U=" + format(owner.electrolyzerVoltageV(), 2) + " V eta="
                    + format(owner.electrolyzerFaradaicEfficiency(), 2);
        }
    }

    // ---------------------------------------------------------------- PFR ----
    /**
     * Tube reactor: the P3.5 {@link PfrDevice} (tanks-in-series cascade). The
     * world container is the reactor holdup {@code H}: it must be pre-charged,
     * its total molar amount sets the residence time {@code tau = H / F_in}.
     * All connected input faces merge into the feed; every output face gets the
     * cascade outlet.
     */
    static final class Pfr implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final MetricSpec.Context targets;
        private final WorldCstrReactionModel model = new WorldCstrReactionModel();
        private final ArrayMaterialStream feed = new ArrayMaterialStream();
        private final ArrayMaterialStream outlet = new ArrayMaterialStream();
        private PfrDevice device;

        Pfr(ContinuousProcessBlockEntity owner, MetricSpec.Context targets)
        {
            this.owner = owner;
            this.targets = targets == null ? new MetricSpec.Context() : targets;
        }

        private PfrDevice device(WorldFlowDevice flow)
        {
            if (device == null)
                device = new PfrDevice(flow.id(), ThermoAdapters.enthalpy(),
                        ThermoAdapters.energyBalance(), model);
            return device;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, context.inputStreams(), feed);
            owner.getContainer().setSealed(false);
            if (!(feed.totalMolarFlow() > 1.0e-12))
            {
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                owner.publish("idle", panel("in_mol_s", "0", "out_mol_s", "0",
                        "holdup_mol", format(flow.holdup().totalAmount(), 4),
                        "segments", owner.segmentCount(),
                        "level_pct", format(levelPercent(owner), 1)), List.of());
                return;
            }
            model.setHeated(true);
            model.setStirred(true);
            model.setSealed(true);
            model.setPressureBoostKpa(Math.max(0.0, owner.pressurePa() - 101_325.0) / 1000.0);
            outlet.clear();
            LinkedHashMap<String, Double> parameters = new LinkedHashMap<>();
            parameters.put(PfrDevice.PARAMETER_TEMPERATURE, owner.targetTemperatureK());
            parameters.put(PfrDevice.PARAMETER_SEGMENT_COUNT, (double) owner.segmentCount());
            parameters.put(PfrDevice.PARAMETER_PRESSURE, owner.pressurePa());
            try
            {
                device(flow).evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                        Map.of("in", feed), Map.of("out", outlet), flow.holdup(), parameters));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode(),
                        "in_mol_s", format(feed.totalMolarFlow(), 4),
                        "segments", owner.segmentCount()), errorLines(exception));
                throw exception;
            }
            // the reaction the tube runs defines the plant target for the
            // downstream separation units (same rule as the CSTR)
            targets.observe(flow.id(), model.lastEligibleReactions());
            distribute(flow, context, outlet);
            publish(flow);
        }

        private void publish(WorldFlowDevice flow)
        {
            PfrResult result = device.lastResult().orElse(null);
            double dutyW = result == null ? Double.NaN : result.impliedUtilityDutyW();
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("temperature_k", format(outlet.temperatureK(), 2));
            values.put("target_k", format(owner.targetTemperatureK(), 2));
            values.put("pressure_kpa", format(owner.pressurePa() / 1000.0, 1));
            values.put("segments", String.valueOf(owner.segmentCount()));
            values.put("residence_time_s", result == null ? "-" : format(result.residenceTimeSeconds(), 6));
            values.put("holdup_mol", format(flow.holdup().totalAmount(), 6));
            values.put("in_mol_s", format(feed.totalMolarFlow(), 6));
            values.put("out_mol_s", format(outlet.totalMolarFlow(), 6));
            values.put("outlet_temp_k", format(outlet.temperatureK(), 4));
            values.put("duty_w", format(dutyW, 1));
            values.put("feed_g_s", format(massFlowGramsPerSecond(feed), 3));
            values.put("outlet_g_s", format(massFlowGramsPerSecond(outlet), 3));
            MetricSpec spec = targets.spec();
            if (spec != null)
            {
                // the tube publishes the same generic target rows as the CSTR, so
                // the downstream separation units can read the product
                values.put("target_species", spec.targetProduct());
                values.put("target_out_mol_s",
                        format(outlet.molarFlow(new SpeciesId(spec.targetProduct())), 6));
            }
            values.put("level_pct", format(levelPercent(owner), 1));
            owner.publish("running", values, List.of());
        }

        @Override
        public void commit(WorldFlowDevice flow)
        {
            flow.container().setTemperature(Math.max(0.0, flow.holdup().temperatureK() - 273.15));
        }

        @Override
        public String describe()
        {
            return "pfr segments=" + owner.segmentCount()
                    + " tau=" + (device == null ? "-" : format(device.residenceTimeSeconds(), 3))
                    + " T=" + format(owner.targetTemperatureC(), 0) + " C";
        }
    }

    // ---------------------------------------------------------- EXTRACTOR ----

    /**
     * Simplified cross-current extractor with an explicit distribution
     * coefficient (the LLE route of the P3.5 separation contract).
     *
     * <p>Port convention (documented in the GUI/tooltip): the
     * <b>solvent inlet</b> is the top face when a pipe is attached there,
     * otherwise the front (facing) face, otherwise the first inlet; every other
     * inlet is the feed. The <b>extract</b> leaves through the top face when it
     * is an outlet (else the front/first outlet) and the <b>raffinate</b>
     * through the bottom face (else the next outlet). An outlet that is not
     * attached is counted as discharged in the metrics, so material never
     * disappears silently.</p>
     */
    /**
     * Multi-stage liquid-liquid extractor. The solute is the block entity's own
     * {@code solute} parameter; auto mode selects only a feed component with
     * tier-1 extraction data that the configured solvent can actually take out
     * (never the plant target, which describes an upstream reactor). Ports:
     * two inlets = feed + solvent (the top face is the solvent), {@code up} /
     * {@code east} = extract, {@code down} = raffinate.
     *
     * <p>When the feed is empty but the solvent still flows, the solvent is
     * routed through the extract outlet with an explicit {@code
     * SEP_EXTRACTOR_NO_FEED} diagnostic instead of failing the plant: a starved
     * extractor must never become a mass sink (P3.9-7 soak).</p>
     */
    static final class Extractor implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final ArrayMaterialStream feed = new ArrayMaterialStream();
        private final ArrayMaterialStream solvent = new ArrayMaterialStream();
        private final ArrayMaterialStream extract = new ArrayMaterialStream();
        private final ArrayMaterialStream raffinate = new ArrayMaterialStream();
        private final StepTotals totals = new StepTotals();
        private String deviceSolute;
        private double deviceK = Double.NaN;
        private ExtractorDevice device;

        Extractor(ContinuousProcessBlockEntity owner)
        {
            this.owner = owner;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            String facing = facingName(owner);
            // Port convention: with two or more inlets the solvent is the top
            // face, else the front face; a single inlet is the feed (the core
            // then reports the explicit SEP_EXTRACTOR_NO_SOLVENT instead of
            // silently treating the feed as solvent).
            String solventPort = flow.inputEdges().size() <= 1 ? null
                    : firstInputPort(flow, "up", facing, "down", "north", "south", "east", "west");
            merge(flow, streamsExcept(context, solventPort), feed);
            MaterialStream solventIn = solventPort == null ? null : context.inputStreams().get(solventPort);
            solvent.clear();
            if (solventIn != null) copyStream(solventIn, solvent);
            totals.begin(flow.stepOrdinal());
            boolean feedFlowing = feed.totalMolarFlow() > 1.0e-12;
            boolean solventFlowing = solvent.totalMolarFlow() > 1.0e-12;
            String configured = owner.solute();
            if (!feedFlowing && !solventFlowing)
            {
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                totals.record("feed_g", 0.0);
                totals.record("extract_g", 0.0);
                totals.record("raffinate_g", 0.0);
                totals.record("discharged_g", 0.0);
                publishIdle(configured);
                return;
            }
            String extractPort = pickPort(context.outputStreams().keySet(), "up", facing,
                    "east", "down", "west", "north", "south");
            String raffinatePort = pickPort(context.outputStreams().keySet(), "down", facing,
                    "east", "west", "north", "south", "up");
            if (raffinatePort != null && raffinatePort.equals(extractPort)) raffinatePort = null;
            if (raffinatePort == null && extractPort == null)
            {
                for (String port : new TreeSet<>(context.outputStreams().keySet()))
                {
                    extractPort = port;
                    break;
                }
            }
            LinkedHashMap<String, MaterialStream> routed = new LinkedHashMap<>();
            if (!feedFlowing)
            {
                // solvent-only state: pass the solvent through the extract
                // outlet so the upstream pump's mass stays in the world
                extract.clear();
                raffinate.clear();
                copyStream(solvent, extract);
                if (extractPort == null)
                    throw new DeviceException(flow.id(), "SEP_EXTRACTOR_NO_OUTLET",
                            "extractor '" + flow.id() + "' has no outlet to route the solvent through");
                routed.put(extractPort, extract);
                route(context, routed);
                double stepSolvent = massFlowGramsPerSecond(solvent) * context.dtSeconds();
                totals.record("feed_g", 0.0);
                totals.record("extract_g", stepSolvent);
                totals.record("raffinate_g", 0.0);
                totals.record("discharged_g", 0.0);
                LinkedHashMap<String, String> values = new LinkedHashMap<>();
                values.put("temperature_k", format(owner.targetTemperatureK(), 2));
                values.put("stages", String.valueOf(owner.stageCount()));
                values.put("distribution_k", format(owner.extractK(), 3));
                values.put("solute", configured.isEmpty() ? "auto" : configured);
                values.put("feed_mol_s", "0.000000");
                values.put("solvent_mol_s", format(solvent.totalMolarFlow(), 6));
                values.put("extract_mol_s", format(extract.totalMolarFlow(), 6));
                values.put("raffinate_mol_s", "0.000000");
                values.put("feed_g_s", format(massFlowGramsPerSecond(solvent), 3));
                values.put("extract_g_s", format(massFlowGramsPerSecond(extract), 3));
                values.put("raffinate_g_s", "0.000");
                values.put("discharged_g_s", "0.000");
                values.put("mass_balance_g_s", "0.000000");
                values.put("feed_total_g", format(totals.get("feed_g"), 3));
                values.put("extract_total_g", format(totals.get("extract_g"), 3));
                values.put("raffinate_total_g", format(totals.get("raffinate_g"), 3));
                values.put("discharged_total_g", format(totals.get("discharged_g"), 3));
                values.put("level_pct", format(levelPercent(owner), 1));
                owner.publish("bypass", values, List.of(
                        "SEP_EXTRACTOR_NO_FEED: no feed; the solvent bypasses to the extract outlet"));
                return;
            }
            String solute = configured.isEmpty() ? autoSolute(feed, solvent) : configured;
            if (solute == null)
                throw separatorError(flow, "SEP_EXTRACTOR_NO_SOLUTE",
                        "extractor '" + flow.id() + "' auto mode found no feed component with "
                                + "liquid-liquid distribution data; set the device's solute parameter "
                                + "or feed a separable solute");
            if (!streamFractions(feed).containsKey(solute))
                throw separatorError(flow, "SEP_EXTRACTOR_SOLUTE_ABSENT",
                        "extractor '" + flow.id() + "' configured solute '" + solute
                                + "' is not present in the feed stream");
            if (!hasExtractionData(solute))
                throw separatorError(flow, "SEP_EXTRACTOR_NO_SOLUTE_DATA",
                        "extractor '" + flow.id() + "' solute '" + solute
                                + "' has no liquid-liquid distribution data");
            double k = owner.extractK();
            if (device == null || !solute.equals(deviceSolute) || Math.abs(k - deviceK) > 1.0e-12)
            {
                device = new ExtractorDevice(flow.id(), new SpeciesId(solute), k);
                deviceSolute = solute;
                deviceK = k;
            }
            extract.clear();
            raffinate.clear();
            LinkedHashMap<String, Double> parameters = new LinkedHashMap<>();
            parameters.put(ExtractorDevice.PARAMETER_TEMPERATURE, owner.targetTemperatureK());
            parameters.put(ExtractorDevice.PARAMETER_STAGES, (double) owner.stageCount());
            parameters.put(ExtractorDevice.PARAMETER_PRESSURE, owner.pressurePa());
            try
            {
                device.evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                        Map.of("feed", feed, "solvent", solvent),
                        Map.of("extract", extract, "raffinate", raffinate),
                        flow.holdup(), parameters));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode(),
                        "feed_mol_s", format(feed.totalMolarFlow(), 4),
                        "solvent_mol_s", format(solvent.totalMolarFlow(), 4),
                        "stages", owner.stageCount()), errorLines(exception));
                throw exception;
            }
            if (extractPort != null) routed.put(extractPort, extract);
            if (raffinatePort != null) routed.put(raffinatePort, raffinate);
            route(context, routed);

            double stepFeed = massFlowGramsPerSecond(feed) * context.dtSeconds();
            double stepSolvent = massFlowGramsPerSecond(solvent) * context.dtSeconds();
            double stepExtract = massFlowGramsPerSecond(extract) * context.dtSeconds();
            double stepRaffinate = massFlowGramsPerSecond(raffinate) * context.dtSeconds();
            // the two unattached outlet streams are accounted as discharged
            double stepDischarged = 0.0;
            if (extractPort == null) stepDischarged += massFlowGramsPerSecond(extract) * context.dtSeconds();
            if (raffinatePort == null) stepDischarged += massFlowGramsPerSecond(raffinate) * context.dtSeconds();
            totals.record("feed_g", stepFeed + stepSolvent);
            totals.record("extract_g", stepExtract);
            totals.record("raffinate_g", stepRaffinate);
            totals.record("discharged_g", stepDischarged);
            ExtractorDevice.ExtractorResult result = device.lastResult();
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("temperature_k", format(owner.targetTemperatureK(), 2));
            values.put("stages", String.valueOf(owner.stageCount()));
            values.put("distribution_k", format(k, 3));
            values.put("solute", solute);
            if (result != null)
            {
                values.put("extraction_fraction", format(result.extractionFraction(), 4));
                values.put("k_temperature_k", format(result.temperatureK(), 2));
            }
            values.put("feed_mol_s", format(feed.totalMolarFlow(), 6));
            values.put("solvent_mol_s", format(solvent.totalMolarFlow(), 6));
            values.put("extract_mol_s", format(extract.totalMolarFlow(), 6));
            values.put("raffinate_mol_s", format(raffinate.totalMolarFlow(), 6));
            values.put("feed_g_s", format(massFlowGramsPerSecond(feed)
                    + massFlowGramsPerSecond(solvent), 3));
            values.put("extract_g_s", format(massFlowGramsPerSecond(extract), 3));
            values.put("raffinate_g_s", format(massFlowGramsPerSecond(raffinate), 3));
            values.put("discharged_g_s", format(stepDischarged / context.dtSeconds(), 3));
            values.put("mass_balance_g_s", format(massFlowGramsPerSecond(feed)
                    + massFlowGramsPerSecond(solvent) - massFlowGramsPerSecond(extract)
                    - massFlowGramsPerSecond(raffinate), 6));
            values.put("feed_total_g", format(totals.get("feed_g"), 3));
            values.put("extract_total_g", format(totals.get("extract_g"), 3));
            values.put("raffinate_total_g", format(totals.get("raffinate_g"), 3));
            values.put("discharged_total_g", format(totals.get("discharged_g"), 3));
            values.put("level_pct", format(levelPercent(owner), 1));
            owner.publish("extracting", values, List.of());
        }

        /**
         * Publishes a separator configuration error on the GUI panel (visible in
         * the block entity metrics/diagnostics) and returns the exception the
         * evaluate method must throw.
         */
        private DeviceException separatorError(WorldFlowDevice flow, String code, String message)
        {
            owner.publish("error", panel("error", code), List.of(code + ": " + message));
            return new DeviceException(flow.id(), code, message);
        }

        private void publishIdle(String configured)
        {
            owner.publish("idle", panel("solute", configured.isEmpty() ? "auto" : configured,
                    "feed_mol_s", "0", "solvent_mol_s", "0",
                    "extract_mol_s", "0", "raffinate_mol_s", "0",
                    "extract_total_g", format(totals.get("extract_g"), 3),
                    "raffinate_total_g", format(totals.get("raffinate_g"), 3),
                    "discharged_total_g", format(totals.get("discharged_g"), 3),
                    "level_pct", format(levelPercent(owner), 1)), List.of());
        }

        @Override
        public String describe()
        {
            String solute = owner.solute().isEmpty()
                    ? (deviceSolute == null ? "auto" : "auto:" + deviceSolute)
                    : owner.solute();
            return "extractor stages=" + owner.stageCount() + " K=" + format(owner.extractK(), 3)
                    + " solute=" + solute;
        }
    }

    // ------------------------------------------------------- CRYSTALLIZER ----

    /**
     * Cooling / simplified-evaporation crystalliser. The solid amount comes from
     * the bundled solubility tables ({@code data/chemical/properties/solubility})
     * through {@link CrystallizerDevice}, never from a fixed split. Ports:
     * {@code up} = vapour, {@code down} = solid, the first other outlet = mother
     * liquor.
     */
    static final class Crystallizer implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final MetricSpec.Context targets;
        private final ArrayMaterialStream feed = new ArrayMaterialStream();
        private final ArrayMaterialStream solid = new ArrayMaterialStream();
        private final ArrayMaterialStream motherLiquor = new ArrayMaterialStream();
        private final ArrayMaterialStream vapour = new ArrayMaterialStream();
        private final StepTotals totals = new StepTotals();
        private String deviceSolute;
        private String deviceCarrier;
        private CrystallizerDevice device;

        Crystallizer(ContinuousProcessBlockEntity owner, MetricSpec.Context targets)
        {
            this.owner = owner;
            this.targets = targets == null ? new MetricSpec.Context() : targets;
        }

        /** Solute with a bundled solubility table in the feed's carrier, deterministic. */
        private String chooseSolute(MaterialStream in, String carrier)
        {
            MetricSpec spec = targets.spec();
            if (spec != null && !spec.targetProduct().equals(carrier)
                    && solubility().entry(new SpeciesId(spec.targetProduct()), new SpeciesId(carrier))
                    .isPresent())
                return spec.targetProduct();
            List<Map.Entry<String, Double>> candidates = new ArrayList<>(
                    streamFractions(in).entrySet());
            candidates.sort((first, second) -> Double.compare(first.getValue(), second.getValue()));
            for (Map.Entry<String, Double> candidate : candidates)
            {
                String id = candidate.getKey();
                if (id.equals(carrier)) continue;
                if (solubility().entry(new SpeciesId(id), new SpeciesId(carrier)).isPresent())
                    return id;
            }
            if (spec != null && !spec.targetProduct().equals(carrier)) return spec.targetProduct();
            for (Map.Entry<String, Double> candidate : candidates)
                if (!candidate.getKey().equals(carrier)) return candidate.getKey();
            return null;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, context.inputStreams(), feed);
            totals.begin(flow.stepOrdinal());
            if (!(feed.totalMolarFlow() > 1.0e-12))
            {
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                totals.record("feed_g", 0.0);
                totals.record("solid_g", 0.0);
                totals.record("mother_g", 0.0);
                totals.record("vapour_g", 0.0);
                owner.publish("idle", panel("feed_mol_s", "0", "solid_mol_s", "0",
                        "solid_total_g", format(totals.get("solid_g"), 3),
                        "mother_total_g", format(totals.get("mother_g"), 3),
                        "vapour_total_g", format(totals.get("vapour_g"), 3),
                        "level_pct", format(levelPercent(owner), 1)), List.of());
                return;
            }
            String carrier = dominantComponent(feed);
            String solute = chooseSolute(feed, carrier);
            if (solute == null)
            {
                DeviceException exception = new DeviceException(flow.id(),
                        "SEP_CRYSTALLIZER_INFEASIBLE",
                        "crystalliser '" + flow.id() + "' has no crystallisable component in its feed");
                owner.publish("error", panel("error", exception.diagnosticCode()),
                        errorLines(exception));
                throw exception;
            }
            double evaporation = owner.evaporationGPerS();
            boolean evaporative = evaporation > 0.0;
            double evaporatedMolPerS = evaporative ? evaporation / molarMass(carrier) : 0.0;
            if (device == null || !solute.equals(deviceSolute) || !carrier.equals(deviceCarrier))
            {
                device = new CrystallizerDevice(flow.id(),
                        new com.chemical.core.unitop.separation.SolubilityCrystallizationModel(
                                solubility(), new SpeciesId(solute)),
                        new SpeciesId(carrier), ThermoAdapters.enthalpy());
                deviceSolute = solute;
                deviceCarrier = carrier;
            }
            solid.clear();
            motherLiquor.clear();
            vapour.clear();
            LinkedHashMap<String, Double> parameters = new LinkedHashMap<>();
            parameters.put(CrystallizerDevice.PARAMETER_TEMPERATURE, owner.targetTemperatureK());
            parameters.put(CrystallizerDevice.PARAMETER_PRESSURE, owner.pressurePa());
            parameters.put(CrystallizerDevice.PARAMETER_EVAPORATIVE, evaporative ? 1.0 : 0.0);
            parameters.put(CrystallizerDevice.PARAMETER_EVAPORATED_SOLVENT, evaporatedMolPerS);
            try
            {
                // The core crystalliser computes its solid/mother amounts for a
                // dt-long batch and then verifies them against the per-second
                // feed flows; that internal check is only consistent when the
                // context step is exactly 1 s (the core unit tests use 1.0). Its
                // outlet values are rates (mol/s), so a 1 s context is the
                // correct adapter choice for any flowsheet step and keeps the
                // balance check meaningful instead of failing on dt != 1.
                device.evaluate(new DeviceContext(flow.id(), 1.0,
                        Map.of("feed", feed),
                        Map.of("solid", solid, "mother_liquor", motherLiquor, "vapour", vapour),
                        flow.holdup(), parameters));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode(),
                        "solute", solute, "carrier", carrier,
                        "feed_mol_s", format(feed.totalMolarFlow(), 4),
                        "temperature_k", format(owner.targetTemperatureK(), 2)), errorLines(exception));
                throw exception;
            }
            String facing = facingName(owner);
            String vapourPort = pickPort(context.outputStreams().keySet(), "up");
            String solidPort = pickPort(context.outputStreams().keySet(), "down");
            if (solidPort != null && solidPort.equals(vapourPort)) solidPort = null;
            String motherPort = pickPort(context.outputStreams().keySet(), facing,
                    "east", "west", "north", "south", "down", "up");
            if (motherPort != null && (motherPort.equals(vapourPort) || motherPort.equals(solidPort)))
                motherPort = null;
            if (motherPort == null && vapourPort == null && solidPort == null)
            {
                for (String port : new TreeSet<>(context.outputStreams().keySet()))
                {
                    motherPort = port;
                    break;
                }
            }
            LinkedHashMap<String, MaterialStream> routed = new LinkedHashMap<>();
            if (vapourPort != null) routed.put(vapourPort, vapour);
            if (solidPort != null) routed.put(solidPort, solid);
            if (motherPort != null) routed.put(motherPort, motherLiquor);
            route(context, routed);

            double stepFeed = massFlowGramsPerSecond(feed) * context.dtSeconds();
            double stepSolid = massFlowGramsPerSecond(solid) * context.dtSeconds();
            double stepMother = massFlowGramsPerSecond(motherLiquor) * context.dtSeconds();
            double stepVapour = massFlowGramsPerSecond(vapour) * context.dtSeconds();
            double stepDischarged = 0.0;
            if (solidPort == null) stepDischarged += stepSolid;
            if (motherPort == null) stepDischarged += stepMother;
            totals.record("feed_g", stepFeed);
            totals.record("solid_g", stepSolid);
            totals.record("mother_g", stepMother);
            totals.record("vapour_g", stepVapour);
            double inEnthalpyW = enthalpyFlowW(feed);
            double outEnthalpyW = enthalpyFlowW(solid) + enthalpyFlowW(motherLiquor)
                    + enthalpyFlowW(vapour);
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("temperature_k", format(owner.targetTemperatureK(), 2));
            values.put("mode", evaporative ? "evaporative" : "cooling");
            values.put("solute", solute);
            values.put("carrier", carrier);
            values.put("duty_w", format(device.lastDutyW(), 2));
            values.put("in_enthalpy_w", format(inEnthalpyW, 2));
            values.put("out_enthalpy_w", format(outEnthalpyW, 2));
            values.put("energy_balance_w", format(device.lastDutyW()
                    - (outEnthalpyW - inEnthalpyW), 4));
            values.put("feed_mol_s", format(feed.totalMolarFlow(), 6));
            values.put("solid_mol_s", format(solid.totalMolarFlow(), 6));
            values.put("mother_mol_s", format(motherLiquor.totalMolarFlow(), 6));
            values.put("vapour_mol_s", format(vapour.totalMolarFlow(), 6));
            values.put("feed_g_s", format(massFlowGramsPerSecond(feed), 3));
            values.put("solid_g_s", format(massFlowGramsPerSecond(solid), 3));
            values.put("mother_liquor_g_s", format(massFlowGramsPerSecond(motherLiquor), 3));
            values.put("vapour_g_s", format(massFlowGramsPerSecond(vapour), 3));
            values.put("evaporated_g_s", format(massFlowGramsPerSecond(vapour), 3));
            values.put("discharged_g_s", format(stepDischarged / context.dtSeconds(), 3));
            values.put("mass_balance_g_s", format(massFlowGramsPerSecond(feed)
                    - massFlowGramsPerSecond(solid) - massFlowGramsPerSecond(motherLiquor)
                    - massFlowGramsPerSecond(vapour), 6));
            values.put("feed_total_g", format(totals.get("feed_g"), 3));
            values.put("solid_total_g", format(totals.get("solid_g"), 3));
            values.put("mother_total_g", format(totals.get("mother_g"), 3));
            values.put("vapour_total_g", format(totals.get("vapour_g"), 3));
            values.put("level_pct", format(levelPercent(owner), 1));
            owner.publish("crystallising", values, List.of());
        }

        @Override
        public String describe()
        {
            return "crystallizer solute=" + (deviceSolute == null ? "auto" : deviceSolute)
                    + " T=" + format(owner.targetTemperatureC(), 0) + " C evap="
                    + format(owner.evaporationGPerS(), 1) + " g/s";
        }
    }

    // -------------------------------------------------------------- DRYER ----

    /**
     * Convective dryer: the wet feed is dried by the duty parameter; the
     * evaporated moisture leaves through {@code up}, the dried solid through the
     * first other outlet. Latent heat uses the tier-2 data where it exists and
     * an explicit Trouton estimate otherwise (see
     * {@link ThermoAdapters#dryerEnthalpy()}).
     */
    static final class Dryer implements ProcessUnit
    {
        private final ContinuousProcessBlockEntity owner;
        private final ArrayMaterialStream wet = new ArrayMaterialStream();
        private final ArrayMaterialStream dried = new ArrayMaterialStream();
        private final ArrayMaterialStream vapour = new ArrayMaterialStream();
        private final StepTotals totals = new StepTotals();
        private String deviceMoisture;
        private DryerDevice device;

        Dryer(ContinuousProcessBlockEntity owner, MetricSpec.Context targets)
        {
            this.owner = owner;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, context.inputStreams(), wet);
            totals.begin(flow.stepOrdinal());
            if (!(wet.totalMolarFlow() > 1.0e-12))
            {
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                totals.record("feed_g", 0.0);
                totals.record("dried_g", 0.0);
                totals.record("vapour_g", 0.0);
                totals.record("energy_used_j", 0.0);
                totals.record("energy_supplied_j", 0.0);
                owner.publish("idle", panel("feed_mol_s", "0",
                        "duty_w", format(owner.heatDutyW(), 1),
                        "dried_total_g", format(totals.get("dried_g"), 3),
                        "vapour_total_g", format(totals.get("vapour_g"), 3),
                        "energy_used_j", format(totals.get("energy_used_j"), 1),
                        "level_pct", format(levelPercent(owner), 1)), List.of());
                return;
            }
            String moisture = mostVolatileComponent(wet);
            if (moisture == null)
                throw new DeviceException(flow.id(), "SEP_DRYER_NO_FEED",
                        "dryer '" + flow.id() + "' has no component to evaporate");
            if (device == null || !moisture.equals(deviceMoisture))
            {
                device = new DryerDevice(flow.id(), new SimpleDryerModel(new SpeciesId(moisture),
                        ThermoAdapters.dryerEnthalpy(), ThermoAdapters.heatCapacity()),
                        owner.heatDutyW());
                deviceMoisture = moisture;
            }
            dried.clear();
            vapour.clear();
            LinkedHashMap<String, Double> parameters = new LinkedHashMap<>();
            parameters.put(DryerDevice.PARAMETER_HEAT_DUTY, owner.heatDutyW());
            parameters.put(DryerDevice.PARAMETER_PRESSURE, owner.pressurePa());
            try
            {
                device.evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                        Map.of("wet", wet), Map.of("dried", dried, "vapour", vapour),
                        flow.holdup(), parameters));
            }
            catch (DeviceException exception)
            {
                owner.publish("error", panel("error", exception.diagnosticCode(),
                        "moisture", moisture, "duty_w", format(owner.heatDutyW(), 1),
                        "feed_mol_s", format(wet.totalMolarFlow(), 4)), errorLines(exception));
                throw exception;
            }
            String facing = facingName(owner);
            String vapourPort = pickPort(context.outputStreams().keySet(), "up");
            String driedPort = pickPort(context.outputStreams().keySet(), facing,
                    "east", "west", "north", "south", "down", "up");
            if (driedPort != null && driedPort.equals(vapourPort)) driedPort = null;
            if (driedPort == null && vapourPort == null)
            {
                for (String port : new TreeSet<>(context.outputStreams().keySet()))
                {
                    driedPort = port;
                    break;
                }
            }
            LinkedHashMap<String, MaterialStream> routed = new LinkedHashMap<>();
            if (vapourPort != null) routed.put(vapourPort, vapour);
            if (driedPort != null) routed.put(driedPort, dried);
            route(context, routed);

            double stepWet = massFlowGramsPerSecond(wet) * context.dtSeconds();
            double stepDried = massFlowGramsPerSecond(dried) * context.dtSeconds();
            double stepVapour = massFlowGramsPerSecond(vapour) * context.dtSeconds();
            double stepDischarged = driedPort == null ? stepDried + (vapourPort == null ? stepVapour : 0.0)
                    : (vapourPort == null ? stepVapour : 0.0);
            totals.record("feed_g", stepWet);
            totals.record("dried_g", stepDried);
            totals.record("vapour_g", stepVapour);
            totals.record("energy_used_j", device.lastEnergyUsedJ());
            totals.record("energy_supplied_j", device.lastSuppliedEnergyJ());
            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("duty_w", format(owner.heatDutyW(), 1));
            values.put("pressure_kpa", format(owner.pressurePa() / 1000.0, 1));
            values.put("moisture", moisture);
            values.put("feed_mol_s", format(wet.totalMolarFlow(), 6));
            values.put("dried_mol_s", format(dried.totalMolarFlow(), 6));
            values.put("vapour_mol_s", format(vapour.totalMolarFlow(), 6));
            values.put("feed_g_s", format(massFlowGramsPerSecond(wet), 3));
            values.put("dried_g_s", format(massFlowGramsPerSecond(dried), 3));
            values.put("vapour_g_s", format(massFlowGramsPerSecond(vapour), 3));
            values.put("discharged_g_s", format(stepDischarged / context.dtSeconds(), 3));
            values.put("inlet_moisture_fraction", format(device.lastInletMoistureFraction(), 5));
            values.put("outlet_moisture_fraction", format(device.lastOutletMoistureFraction(), 5));
            values.put("outlet_temp_k", format(device.lastOutletTemperatureK(), 2));
            values.put("energy_used_j", format(device.lastEnergyUsedJ(), 1));
            values.put("energy_supplied_j", format(device.lastSuppliedEnergyJ(), 1));
            values.put("feed_total_g", format(totals.get("feed_g"), 3));
            values.put("dried_total_g", format(totals.get("dried_g"), 3));
            values.put("vapour_total_g", format(totals.get("vapour_g"), 3));
            values.put("energy_used_total_j", format(totals.get("energy_used_j"), 1));
            values.put("energy_supplied_total_j", format(totals.get("energy_supplied_j"), 1));
            values.put("level_pct", format(levelPercent(owner), 1));
            owner.publish("drying", values, List.of());
        }

        @Override
        public String describe()
        {
            return "dryer duty=" + format(owner.heatDutyW(), 0) + " W moisture="
                    + (deviceMoisture == null ? "auto" : deviceMoisture);
        }
    }

    // ------------------------------------------------------- DISTILLATION ----

    /**
     * P3.5 equilibrium-stage distillation column.
     *
     * <p>Ports: the {@code feed} stream is the merge of every connected input
     * face; the top outlet (default {@code up}) is the net distillate and the
     * bottom outlet (default {@code down}) is the bottoms. Any further outlet is
     * left zero. The four semantic device ports are
     * {@link ContinuousProcessBlockEntity#DISTILLATION_PORTS}: the reflux is an
     * <b>internal</b> CMO stream of the frozen core model, so it is reported in
     * the metrics (and drawn by the model) but never routed as an external
     * material edge - duplicating it would create mass.</p>
     *
     * <p>The physics is the pure-Java
     * {@link DistillationColumnDevice} with the exact NRTL gamma-phi VLE and the
     * tier-1 ideal enthalpy basis, i.e. the same model as the frozen standard
     * case. Unsupported modes ({@code cmo = 0}, a partial condenser, a
     * non-equilibrium reboiler, an ideal fallback) and missing property data are
     * rejected by the core with {@code DIST_*} diagnostics and no product is
     * written.</p>
     *
     * <p>The column is a steady-state pass-through unit: feed in = distillate +
     * bottoms out. The block's container is the column's liquid inventory shown
     * by the sight glass (it is chargeable/droppable and survives save/reload)
     * and is deliberately not part of the pass-through mass balance.</p>
     */
    static final class Distillation implements ProcessUnit
    {
        /** Stage rows published to the GUI/update tag (the rest is summarised). */
        private static final int PROFILE_STAGES_PUBLISHED = 14;

        private final ContinuousProcessBlockEntity owner;
        private final ArrayMaterialStream feed = new ArrayMaterialStream();
        private final ArrayMaterialStream distillate = new ArrayMaterialStream();
        private final ArrayMaterialStream bottoms = new ArrayMaterialStream();
        private final StepTotals totals = new StepTotals();
        private DistillationColumnDevice device;
        private DistillationResult last;

        Distillation(ContinuousProcessBlockEntity owner, MetricSpec.Context targets)
        {
            this.owner = owner;
        }

        private DistillationColumnDevice device(WorldFlowDevice flow)
        {
            if (device == null)
                device = new DistillationColumnDevice(flow.id(),
                        ThermoAdapters.distillationVle(), ThermoAdapters.distillationEnthalpy());
            return device;
        }

        @Override
        public void evaluate(WorldFlowDevice flow, DeviceContext context) throws DeviceException
        {
            merge(flow, context.inputStreams(), feed);
            totals.begin(flow.stepOrdinal());
            if (!(feed.totalMolarFlow() > 1.0e-12))
            {
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                totals.record("feed_g", 0.0);
                totals.record("distillate_g", 0.0);
                totals.record("bottoms_g", 0.0);
                totals.record("discharged_g", 0.0);
                owner.publish("idle", panel(
                        "xD", "-",
                        "xB", "-",
                        "stages", owner.columnStageCount(),
                        "feed_stage", owner.columnFeedStage(),
                        "reflux_ratio", format(owner.refluxRatio(), 2),
                        "distillate_flow_mol_s", format(owner.distillateFlowMolPerS(), 6),
                        "level_pct", format(levelPercent(owner), 1)), List.of());
                return;
            }

            LinkedHashMap<String, Double> parameters = new LinkedHashMap<>();
            parameters.put(DistillationColumnDevice.PARAMETER_STAGE_COUNT,
                    (double) owner.columnStageCount());
            parameters.put(DistillationColumnDevice.PARAMETER_FEED_STAGE,
                    (double) owner.columnFeedStage());
            parameters.put(DistillationColumnDevice.PARAMETER_REFLUX_RATIO, owner.refluxRatio());
            parameters.put(DistillationColumnDevice.PARAMETER_DISTILLATE_FLOW,
                    owner.distillateFlowMolPerS());
            parameters.put(DistillationColumnDevice.PARAMETER_PRESSURE, owner.pressurePa());
            // the frozen core owns the supported mode set and the exact DIST_*
            // rejection of cmo = 0 / partial condenser / non-equilibrium reboiler
            parameters.put(DistillationColumnDevice.PARAMETER_CMO,
                    owner.cmoEnabled() ? 1.0 : 0.0);
            parameters.put(DistillationColumnDevice.PARAMETER_CONDENSER_TOTAL,
                    owner.totalCondenser() ? 1.0 : 0.0);
            parameters.put(DistillationColumnDevice.PARAMETER_REBOILER_PARTIAL,
                    owner.equilibriumReboiler() ? 1.0 : 0.0);

            distillate.clear();
            bottoms.clear();
            DistillationResult result;
            try
            {
                device(flow).evaluate(new DeviceContext(flow.id(), context.dtSeconds(),
                        Map.of("feed", feed),
                        Map.of("distillate", distillate, "bottoms", bottoms),
                        flow.holdup(), parameters));
                result = device(flow).lastResult();
            }
            catch (DeviceException exception)
            {
                // a failed solve never leaves a half-written product behind
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                owner.publish("error", panel("error", exception.diagnosticCode(),
                        "feed_mol_s", format(feed.totalMolarFlow(), 6),
                        "stages", owner.columnStageCount(),
                        "feed_stage", owner.columnFeedStage(),
                        "reflux_ratio", format(owner.refluxRatio(), 2),
                        "distillate_flow_mol_s", format(owner.distillateFlowMolPerS(), 6)),
                        errorLines(exception));
                throw exception;
            }
            last = result;

            // a total condenser cannot run above the overhead dew point: the
            // setpoint is a real operating boundary, not a hidden model input
            double actualCondenserC = result.distillateTemperatureK() - 273.15;
            double condenserSetpointC = owner.condenserTemperatureC();
            if (condenserSetpointC > actualCondenserC + 1.0)
            {
                DeviceException unsupported = new DeviceException(flow.id(),
                        DistillationDiagnostics.DIST_INVALID_INPUT,
                        String.format(java.util.Locale.ROOT,
                                "total-condenser temperature %.2f C is above the overhead dew point %.2f C; "
                                        + "a total condenser cannot operate there (partial condensation is not modelled)",
                                condenserSetpointC, actualCondenserC));
                for (MutableMaterialStream stream : context.outputStreams().values()) stream.clear();
                owner.publish("error", panel("error", unsupported.diagnosticCode(),
                        "condenser_c", format(condenserSetpointC, 2),
                        "condenser_actual_c", format(actualCondenserC, 2)),
                        errorLines(unsupported));
                throw unsupported;
            }

            String facing = facingName(owner);
            String distillatePort = pickPort(context.outputStreams().keySet(), "up", facing,
                    "east", "west", "north", "south", "down");
            String bottomsPort = pickPort(context.outputStreams().keySet(), "down",
                    "east", "west", "north", "south", facing, "up");
            if (bottomsPort != null && bottomsPort.equals(distillatePort)) bottomsPort = null;
            if (distillatePort == null && bottomsPort == null)
            {
                TreeSet<String> sorted = new TreeSet<>(context.outputStreams().keySet());
                java.util.Iterator<String> iterator = sorted.iterator();
                if (iterator.hasNext()) distillatePort = iterator.next();
                if (iterator.hasNext()) bottomsPort = iterator.next();
            }
            LinkedHashMap<String, MaterialStream> routed = new LinkedHashMap<>();
            if (distillatePort != null) routed.put(distillatePort, distillate);
            if (bottomsPort != null) routed.put(bottomsPort, bottoms);
            route(context, routed);

            double stepFeed = massFlowGramsPerSecond(feed) * context.dtSeconds();
            double stepDistillate = massFlowGramsPerSecond(distillate) * context.dtSeconds();
            double stepBottoms = massFlowGramsPerSecond(bottoms) * context.dtSeconds();
            double stepDischarged = 0.0;
            if (distillatePort == null) stepDischarged += stepDistillate;
            if (bottomsPort == null) stepDischarged += stepBottoms;
            totals.record("feed_g", stepFeed);
            totals.record("distillate_g", stepDistillate);
            totals.record("bottoms_g", stepBottoms);
            totals.record("discharged_g", stepDischarged);

            publish(result, condenserSetpointC, actualCondenserC, stepDischarged,
                    context.dtSeconds(), distillatePort, bottomsPort);
        }

        private void publish(DistillationResult result, double condenserSetpointC,
                             double actualCondenserC, double stepDischarged, double dtSeconds,
                             String distillatePort, String bottomsPort)
        {
            List<String> warnings = new ArrayList<>();
            SpeciesId light = result.lightComponent();
            String lightId = light == null ? null : light.value();
            double xD = light == null ? 0.0
                    : result.distillateComposition().getOrDefault(light, 0.0);
            double xB = light == null ? 0.0
                    : result.bottomsComposition().getOrDefault(light, 0.0);
            for (String warning : result.warnings())
                warnings.add("warning: " + warning);
            if (result.compositionExtrapolation())
                warnings.add("warning: " + DistillationDiagnostics.DIST_COMPOSITION_EXTRAPOLATION
                        + " stage/product composition lies outside the declared activity fit range");
            if (!result.nonVolatileSpecies().isEmpty())
                warnings.add("warning: treated as non-volatile (no Antoine/activity data): "
                        + result.nonVolatileSpecies());
            if (result.feedPressureMismatch())
                warnings.add("warning: feed pressure differs from the column pressure");
            if (!result.energyAvailable())
                warnings.add("warning: " + DistillationDiagnostics.DIST_ENTHALPY_UNAVAILABLE
                        + " Qc/Qr are not available for this feed");
            if (distillatePort == null || bottomsPort == null)
                warnings.add("warning: " + String.format(java.util.Locale.ROOT,
                        "%.3f g/s product leaves the column without a receiving port",
                        stepDischarged / Math.max(dtSeconds, 1.0e-12)));

            LinkedHashMap<String, String> values = new LinkedHashMap<>();
            values.put("xD", format(xD, 5));
            values.put("xB", format(xB, 5));
            if (lightId != null) values.put("product_species", lightId);
            values.put("distillate_mol_s", format(result.distillateFlow(), 6));
            values.put("bottoms_mol_s", format(result.bottomsFlow(), 6));
            values.put("qc_kw", format(result.condenserDutyW() / 1000.0, 4));
            values.put("qr_kw", format(result.reboilerDutyW() / 1000.0, 4));
            values.put("stages", String.valueOf(result.stageCount()));
            values.put("feed_stage", String.valueOf(result.feedStage()));
            values.put("reflux_ratio", format(owner.refluxRatio(), 3));
            values.put("distillate_flow_mol_s", format(owner.distillateFlowMolPerS(), 6));
            values.put("reflux_mol_s", format(result.refluxLiquidFlow(), 6));
            values.put("boilup_mol_s", format(result.rectifyingVapourFlow(), 6));
            values.put("feed_mol_s", format(result.feedMolarFlow(), 6));
            values.put("pressure_kpa", format(owner.pressurePa() / 1000.0, 2));
            values.put("condenser_c", format(condenserSetpointC, 2));
            values.put("condenser_actual_c", format(actualCondenserC, 2));
            double subcoolingK = Math.abs(actualCondenserC - condenserSetpointC);
            values.put("subcooling_k", format(actualCondenserC - condenserSetpointC, 2));
            // V10.4: |condenser - top| temperature delta feeds COLUMN_DT_2K
            net.minecraft.world.level.Level level = owner.getLevel();
            if (level != null)
                ChallengeBook.forDimension(level.dimension().location().toString())
                        .observeColumnDelta(subcoolingK, level.getGameTime());
            values.put("iterations", String.valueOf(result.iterations()));
            values.put("fallbacks", String.valueOf(result.fallbackCount()));
            values.put("temperature_residual", format(result.temperatureResidual(), 3));
            values.put("composition_residual", format(result.compositionResidual(), 3));
            values.put("material_residual", format(result.materialResidual(), 3));
            values.put("overall_material_residual", format(result.overallMaterialResidual(), 3));
            values.put("relative_energy_residual", format(result.relativeEnergyResidual(), 3));
            values.put("energy_available", result.energyAvailable() ? "1" : "0");
            values.put("mode", "CMO / total condenser / equilibrium reboiler");
            values.put("distillate_composition", compositionSummary(result.distillateComposition()));
            values.put("bottoms_composition", compositionSummary(result.bottomsComposition()));
            values.put("stage_profile", stageProfile(result));
            values.put("warnings", String.valueOf(warnings.size()));
            values.put("discharged_g_s", format(stepDischarged / Math.max(dtSeconds, 1.0e-12), 4));
            values.put("feed_total_g", format(totals.get("feed_g"), 3));
            values.put("distillate_total_g", format(totals.get("distillate_g"), 3));
            values.put("bottoms_total_g", format(totals.get("bottoms_g"), 3));
            values.put("level_pct", format(levelPercent(owner), 1));
            owner.publish("separating", values, warnings);
        }

        /** Deterministic "species=fraction, ..." summary sorted by species id. */
        private static String compositionSummary(Map<SpeciesId, Double> composition)
        {
            java.util.TreeMap<String, Double> sorted = new java.util.TreeMap<>();
            for (Map.Entry<SpeciesId, Double> entry : composition.entrySet())
                sorted.put(entry.getKey().value(), entry.getValue());
            StringBuilder builder = new StringBuilder();
            for (Map.Entry<String, Double> entry : sorted.entrySet())
            {
                if (builder.length() > 0) builder.append(", ");
                builder.append(entry.getKey()).append('=').append(format(entry.getValue(), 5));
            }
            return builder.toString();
        }

        /** "stage:x/y/T;..." for the GUI profile (first {@value #PROFILE_STAGES_PUBLISHED} stages). */
        private static String stageProfile(DistillationResult result)
        {
            SpeciesId light = result.lightComponent();
            StringBuilder builder = new StringBuilder();
            int published = Math.min(PROFILE_STAGES_PUBLISHED, result.stages().size());
            for (int index = 0; index < published; index++)
            {
                DistillationResult.Stage stage = result.stages().get(index);
                if (builder.length() > 0) builder.append(';');
                double x = light == null ? 0.0
                        : stage.liquidMoleFractions().getOrDefault(light, 0.0);
                double y = light == null ? 0.0
                        : stage.vapourMoleFractions().getOrDefault(light, 0.0);
                builder.append(stage.index()).append(':')
                        .append(format(x, 5)).append('/')
                        .append(format(y, 5)).append('/')
                        .append(format(stage.temperatureK() - 273.15, 2));
            }
            return builder.toString();
        }

        @Override
        public void commit(WorldFlowDevice flow)
        {
            // the block inventory is the column's liquid holdup shown by the
            // sight glass: keep it at the reboiler temperature, the hottest
            // liquid a real column inventory would see
            if (last != null && Double.isFinite(last.bottomsTemperatureK()))
                owner.getContainer().setTemperature(
                        Math.max(0.0, last.bottomsTemperatureK() - 273.15));
        }

        @Override
        public String describe()
        {
            return "distillation N=" + owner.columnStageCount()
                    + " f=" + owner.columnFeedStage()
                    + " R=" + format(owner.refluxRatio(), 2)
                    + " D=" + format(owner.distillateFlowMolPerS(), 4) + " mol/s"
                    + " P=" + format(owner.pressurePa() / 1000.0, 1) + " kPa";
        }
    }

    /** Copies one stream's composition/state into a local snapshot stream. */
    static void copyStream(MaterialStream source, MutableMaterialStream target)
    {
        target.clear();
        for (SpeciesId species : source.components())
        {
            double flow = source.molarFlow(species);
            if (flow > 0.0 && Double.isFinite(flow)) target.setMolarFlow(species, flow);
        }
        target.setTemperatureK(source.temperatureK());
        target.setPressurePa(source.pressurePa());
        target.setPhase(source.phase());
    }

    /** Enthalpy flow of a stream with the world (sensible) enthalpy basis. */
    static double enthalpyFlowW(MaterialStream stream)
    {
        if (stream == null) return 0.0;
        double watts = 0.0;
        for (SpeciesId species : stream.components())
        {
            double flow = stream.molarFlow(species);
            if (!(flow > 0.0) || !Double.isFinite(flow)) continue;
            watts += flow * ThermoAdapters.enthalpy().molarEnthalpyJPerMol(species, stream.phase(),
                    stream.temperatureK(), stream.pressurePa());
        }
        return watts;
    }

    /**
     * Rebuild-safe cumulative totals of one unit over the fixed steps, exactly
     * like the flash drum: an evaluation of the same substep replaces the step
     * contribution instead of adding it twice.
     */
    static final class StepTotals
    {
        private final Map<String, Double> base = new LinkedHashMap<>();
        private final Map<String, Double> totals = new LinkedHashMap<>();
        private int step = -1;

        void begin(int ordinal)
        {
            if (ordinal == step) return;
            step = ordinal;
            base.clear();
            base.putAll(totals);
        }

        void record(String key, double stepValue)
        {
            double value = Double.isFinite(stepValue) ? stepValue : 0.0;
            totals.put(key, base.getOrDefault(key, 0.0) + value);
        }

        double get(String key)
        {
            return totals.getOrDefault(key, 0.0);
        }
    }

}
