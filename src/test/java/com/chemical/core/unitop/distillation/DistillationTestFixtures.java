package com.chemical.core.unitop.distillation;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.MissingThermoDataException;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Shared fixtures for the P3.5 distillation tests (synthetic, no bundled data required). */
final class DistillationTestFixtures
{
    static final SpeciesId ETHANOL = new SpeciesId("ethanol");
    static final SpeciesId WATER = new SpeciesId("water");
    static final SpeciesId UNOBTAINIUM = new SpeciesId("unobtainium");

    static final double ALPHA = 2.5;
    static final double PRESSURE_PA = 101_325.0;

    private DistillationTestFixtures()
    {
    }

    /** Appendix-B synthetic VLE: constant relative volatility, monotone dummy temperatures. */
    static final class ConstantAlphaVleModel implements ThermoApi.VleModel
    {
        private final double alpha;

        ConstantAlphaVleModel(double alpha)
        {
            this.alpha = alpha;
        }

        @Override
        public ThermoApi.VleResult bubblePoint(Map<SpeciesId, Double> liquidMoleFractions, double pressurePa)
        {
            if (!liquidMoleFractions.containsKey(ETHANOL) || !liquidMoleFractions.containsKey(WATER))
                throw MissingThermoDataException.of(null, "binary pair", "constant-alpha model only covers "
                        + "ethanol/water; got " + liquidMoleFractions.keySet());
            double total = 0.0;
            for (double value : liquidMoleFractions.values()) total += value;
            if (!(total > 0.0)) throw new IllegalArgumentException("composition has no positive value");
            double x = liquidMoleFractions.getOrDefault(ETHANOL, 0.0) / total;
            double y = alpha * x / (1.0 + (alpha - 1.0) * x);
            LinkedHashMap<SpeciesId, Double> liquid = new LinkedHashMap<>();
            liquid.put(ETHANOL, x);
            liquid.put(WATER, 1.0 - x);
            LinkedHashMap<SpeciesId, Double> vapour = new LinkedHashMap<>();
            vapour.put(ETHANOL, y);
            vapour.put(WATER, 1.0 - y);
            return new ThermoApi.VleResult(temperatureFor(x), pressurePa, vapour, liquid);
        }

        @Override
        public ThermoApi.VleResult dewPoint(Map<SpeciesId, Double> vapourMoleFractions, double pressurePa)
        {
            double total = 0.0;
            for (double value : vapourMoleFractions.values()) total += value;
            double y = vapourMoleFractions.getOrDefault(ETHANOL, 0.0) / total;
            double x = y / (alpha - (alpha - 1.0) * y);
            LinkedHashMap<SpeciesId, Double> liquid = new LinkedHashMap<>();
            liquid.put(ETHANOL, x);
            liquid.put(WATER, 1.0 - x);
            LinkedHashMap<SpeciesId, Double> vapour = new LinkedHashMap<>();
            vapour.put(ETHANOL, y);
            vapour.put(WATER, 1.0 - y);
            return new ThermoApi.VleResult(temperatureFor(x), pressurePa, vapour, liquid);
        }

        @Override
        public ThermoApi.VleResult flash(Map<SpeciesId, Double> feedMoleFractions, double temperatureK,
                                         double pressurePa)
        {
            throw new UnsupportedOperationException("synthetic constant-alpha model has no flash");
        }

        private static double temperatureFor(double x)
        {
            return 350.0 + 30.0 * (1.0 - x);
        }
    }

    /** Synthetic VLE that always reports a temperature-window failure. */
    static final class WindowFailureVleModel implements ThermoApi.VleModel
    {
        @Override
        public ThermoApi.VleResult bubblePoint(Map<SpeciesId, Double> liquidMoleFractions, double pressurePa)
        {
            throw MissingThermoDataException.of(ETHANOL, "Antoine saturation pressure",
                    "T = 400.0000 K is outside the declared validity range [292.770, 366.630] K; "
                            + "refusing to extrapolate");
        }

        @Override
        public ThermoApi.VleResult dewPoint(Map<SpeciesId, Double> vapourMoleFractions, double pressurePa)
        {
            return bubblePoint(vapourMoleFractions, pressurePa);
        }

        @Override
        public ThermoApi.VleResult flash(Map<SpeciesId, Double> feedMoleFractions, double temperatureK,
                                         double pressurePa)
        {
            return bubblePoint(feedMoleFractions, pressurePa);
        }
    }

    /** Synthetic VLE where every species is missing property data (all non-volatile). */
    static final class MissingDataVleModel implements ThermoApi.VleModel
    {
        @Override
        public ThermoApi.VleResult bubblePoint(Map<SpeciesId, Double> liquidMoleFractions, double pressurePa)
        {
            throw MissingThermoDataException.of(ETHANOL, "Antoine saturation pressure",
                    "species is not in the loaded dataset; no vapour pressure data");
        }

        @Override
        public ThermoApi.VleResult dewPoint(Map<SpeciesId, Double> vapourMoleFractions, double pressurePa)
        {
            return bubblePoint(vapourMoleFractions, pressurePa);
        }

        @Override
        public ThermoApi.VleResult flash(Map<SpeciesId, Double> feedMoleFractions, double temperatureK,
                                         double pressurePa)
        {
            return bubblePoint(feedMoleFractions, pressurePa);
        }
    }

    /** Synthetic VLE with a minimum-boiling azeotrope exactly at x = 0.5 (symmetric, order-independent). */
    static final class SymmetricAzeotropeVleModel implements ThermoApi.VleModel
    {
        @Override
        public ThermoApi.VleResult bubblePoint(Map<SpeciesId, Double> liquidMoleFractions, double pressurePa)
        {
            double total = 0.0;
            for (double value : liquidMoleFractions.values()) total += value;
            double x = liquidMoleFractions.getOrDefault(ETHANOL, 0.0) / total;
            double y = equilibrium(x);
            LinkedHashMap<SpeciesId, Double> liquid = new LinkedHashMap<>();
            liquid.put(ETHANOL, x);
            liquid.put(WATER, 1.0 - x);
            LinkedHashMap<SpeciesId, Double> vapour = new LinkedHashMap<>();
            vapour.put(ETHANOL, y);
            vapour.put(WATER, 1.0 - y);
            return new ThermoApi.VleResult(350.0 + 20.0 * (1.0 - x), pressurePa, vapour, liquid);
        }

        @Override
        public ThermoApi.VleResult dewPoint(Map<SpeciesId, Double> vapourMoleFractions, double pressurePa)
        {
            double total = 0.0;
            for (double value : vapourMoleFractions.values()) total += value;
            double y = vapourMoleFractions.getOrDefault(ETHANOL, 0.0) / total;
            double low = 0.0;
            double high = 1.0;
            for (int iteration = 0; iteration < 120; iteration++)
            {
                double middle = 0.5 * (low + high);
                if (equilibrium(middle) < y) low = middle;
                else high = middle;
            }
            double x = 0.5 * (low + high);
            LinkedHashMap<SpeciesId, Double> liquid = new LinkedHashMap<>();
            liquid.put(ETHANOL, x);
            liquid.put(WATER, 1.0 - x);
            LinkedHashMap<SpeciesId, Double> vapour = new LinkedHashMap<>();
            vapour.put(ETHANOL, y);
            vapour.put(WATER, 1.0 - y);
            return new ThermoApi.VleResult(350.0 + 20.0 * (1.0 - x), pressurePa, vapour, liquid);
        }

        @Override
        public ThermoApi.VleResult flash(Map<SpeciesId, Double> feedMoleFractions, double temperatureK,
                                         double pressurePa)
        {
            throw new UnsupportedOperationException("synthetic azeotrope model has no flash");
        }

        private static double equilibrium(double x)
        {
            // y > x below 0.5, y = x at 0.5, y < x above; monotonically increasing for |k| = 2.0
            return x + 2.0 * x * (1.0 - x) * (0.5 - x);
        }
    }

    /** Constant-Cp, constant-latent-heat enthalpy service for the synthetic column. */
    static final class AlphaEnthalpyService implements ThermoApi.EnthalpyService
    {
        static final double CP = 100.0;
        static final double LATENT = 30_000.0;

        @Override
        public double referenceTemperatureK()
        {
            return 298.15;
        }

        @Override
        public double molarEnthalpyJPerMol(SpeciesId species, Phase phase, double temperatureK, double pressurePa)
        {
            double liquid = CP * (temperatureK - referenceTemperatureK());
            return phase == Phase.GAS ? liquid + LATENT : liquid;
        }

        @Override
        public double latentHeatJPerMol(SpeciesId species, Phase from, Phase to, double temperatureK)
        {
            if (from == to) return 0.0;
            return from == Phase.LIQUID ? LATENT : -LATENT;
        }

        @Override
        public double enthalpyJ(Inventory inventory)
        {
            double total = 0.0;
            for (SpeciesId species : inventory.components())
                total += inventory.amount(species) * molarEnthalpyJPerMol(species, inventory.phase(),
                        inventory.temperatureK(), inventory.pressurePa());
            return total;
        }

        @Override
        public double enthalpyFlowW(MaterialStream stream)
        {
            double total = 0.0;
            for (SpeciesId species : stream.components())
                total += stream.molarFlow(species) * molarEnthalpyJPerMol(species, stream.phase(),
                        stream.temperatureK(), stream.pressurePa());
            return total;
        }
    }

    static double syntheticBubbleTemperature(double lightMoleFraction)
    {
        return 350.0 + 30.0 * (1.0 - lightMoleFraction);
    }

    static double syntheticDewTemperature(double lightMoleFraction)
    {
        return syntheticBubbleTemperature(lightMoleFraction);
    }

    /** Standard synthetic input (Appendix B conditions) with feed thermal state q = 1 at 101325 Pa. */
    static DistillationInput.Builder syntheticInput()
    {
        LinkedHashMap<SpeciesId, Double> feed = new LinkedHashMap<>();
        feed.put(ETHANOL, 0.3);
        feed.put(WATER, 0.7);
        return DistillationInput.builder()
                .feed(1.0, feed)
                .feedTemperatureK(syntheticBubbleTemperature(0.3))
                .feedPressurePa(PRESSURE_PA)
                .pressurePa(PRESSURE_PA)
                .stageCount(10)
                .feedStage(5)
                .refluxRatio(2.0)
                .distillateFlow(0.35);
    }

    static ThermoApi.VleModel syntheticVle()
    {
        return new ConstantAlphaVleModel(ALPHA);
    }

    static ThermoApi.EnthalpyService syntheticEnthalpy()
    {
        return new AlphaEnthalpyService();
    }

    static LinkedHashMap<SpeciesId, Double> flows(Object... pairs)
    {
        LinkedHashMap<SpeciesId, Double> flows = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2)
            flows.put((SpeciesId) pairs[index], ((Number) pairs[index + 1]).doubleValue());
        return flows;
    }

    static ArrayMaterialStream stream(Phase phase, double temperatureK, double pressurePa,
                                      Map<SpeciesId, Double> componentFlows)
    {
        ArrayMaterialStream stream = new ArrayMaterialStream();
        stream.setPhase(phase);
        stream.setTemperatureK(temperatureK);
        stream.setPressurePa(pressurePa);
        for (Map.Entry<SpeciesId, Double> entry : componentFlows.entrySet())
            stream.setMolarFlow(entry.getKey(), entry.getValue());
        return stream;
    }

    static void assertClose(double expected, double actual, double tolerance, String message)
    {
        assertEquals(expected, actual, tolerance, message);
    }

    static DeviceException assertDiagnostic(String expectedCode, RunnableWithDeviceException body)
    {
        DeviceException exception = assertThrows(DeviceException.class, body::run);
        assertEquals(expectedCode, exception.diagnosticCode(), "unexpected diagnostic: " + exception.getMessage());
        return exception;
    }

    @FunctionalInterface
    interface RunnableWithDeviceException
    {
        void run() throws DeviceException;
    }

    /** Mutable test rig: one feed stream, two output streams and numeric parameters. */
    static final class Rig
    {
        final ArrayInventory inventory = new ArrayInventory();
        final Map<String, ArrayMaterialStream> inputs = new LinkedHashMap<>();
        final Map<String, ArrayMaterialStream> outputs = new LinkedHashMap<>();
        final Map<String, Double> parameters = new LinkedHashMap<>();

        Rig()
        {
            inventory.setTemperatureK(300.0);
            inventory.setPressurePa(PRESSURE_PA);
            inventory.setPhase(Phase.LIQUID);
        }

        Rig feed(Map<SpeciesId, Double> componentFlows)
        {
            inputs.put(DistillationColumnDevice.PORT_FEED,
                    stream(Phase.LIQUID, syntheticBubbleTemperature(0.3), PRESSURE_PA, componentFlows));
            return this;
        }

        Rig feed(ArrayMaterialStream stream)
        {
            inputs.put(DistillationColumnDevice.PORT_FEED, stream);
            return this;
        }

        Rig outputs()
        {
            outputs.put(DistillationColumnDevice.PORT_DISTILLATE, new ArrayMaterialStream());
            outputs.put(DistillationColumnDevice.PORT_BOTTOMS, new ArrayMaterialStream());
            return this;
        }

        Rig parameter(String name, double value)
        {
            parameters.put(name, value);
            return this;
        }

        Rig defaults()
        {
            parameters.put(DistillationColumnDevice.PARAMETER_STAGE_COUNT, 10.0);
            parameters.put(DistillationColumnDevice.PARAMETER_FEED_STAGE, 5.0);
            parameters.put(DistillationColumnDevice.PARAMETER_REFLUX_RATIO, 2.0);
            parameters.put(DistillationColumnDevice.PARAMETER_DISTILLATE_FLOW, 0.35);
            parameters.put(DistillationColumnDevice.PARAMETER_PRESSURE, PRESSURE_PA);
            return this;
        }

        DeviceContext context(FlowDevice device)
        {
            Map<String, MaterialStream> inputMap = new LinkedHashMap<>(inputs);
            Map<String, MutableMaterialStream> outputMap = new LinkedHashMap<>(outputs);
            return new DeviceContext(device.id(), 0.5, inputMap, outputMap, inventory,
                    new LinkedHashMap<>(parameters));
        }

        void evaluate(FlowDevice device) throws DeviceException
        {
            device.evaluate(context(device));
        }

        ArrayMaterialStream output(String port)
        {
            return outputs.get(port);
        }

        double totalOutputFlow(String port)
        {
            double total = 0.0;
            for (SpeciesId species : outputs.get(port).components())
                total += outputs.get(port).molarFlow(species);
            return total;
        }

        boolean outputsEmpty()
        {
            for (ArrayMaterialStream stream : outputs.values())
            {
                for (SpeciesId species : stream.components())
                {
                    if (stream.molarFlow(species) != 0.0) return false;
                }
            }
            return true;
        }
    }
}
