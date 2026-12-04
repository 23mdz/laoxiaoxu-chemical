package com.chemical.apparatus.flowsheet;

import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.impl.CstrDevice;
import com.chemical.core.unitop.impl.FlashDrumDevice;
import com.chemical.core.unitop.impl.HeatExchangerDevice;
import com.chemical.core.unitop.impl.HeaterDevice;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
            case TANK -> null;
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
            owner.publish("running", panel(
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
                    "duty_w", format(controllerDutyW(holdup, in), 1)), List.of());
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
            owner.publish("flashed", values, List.of());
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

}
