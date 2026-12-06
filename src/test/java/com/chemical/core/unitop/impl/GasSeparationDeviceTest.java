package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GasSeparationDeviceTest
{
    private static final SpeciesId A = new SpeciesId("gas_a");
    private static final SpeciesId B = new SpeciesId("gas_b");

    private static final double FEED_TEMPERATURE_K = 300.0;
    private static final double FEED_PRESSURE_PA = 101_325.0;
    private static final double FEED_A = 0.3;
    private static final double FEED_B = 0.7;

    private static final double ADSORBENT_MASS_KG = 0.1;
    private static final double QMAX_MOL_PER_KG = 2.0;
    private static final double AFFINITY_A = 1.0e-4;
    private static final double AFFINITY_B = 1.0e-5;
    private static final double REGEN_ENERGY_J_PER_MOL = 50_000.0;

    private static ArrayMaterialStream stream(Phase phase, double temperatureK, double pressurePa,
                                              Map<SpeciesId, Double> flows)
    {
        ArrayMaterialStream stream = new ArrayMaterialStream();
        for (Map.Entry<SpeciesId, Double> entry : flows.entrySet())
            stream.setMolarFlow(entry.getKey(), entry.getValue());
        stream.setTemperatureK(temperatureK);
        stream.setPressurePa(pressurePa);
        stream.setPhase(phase);
        return stream;
    }

    @Test
    void binaryFeedIsSeparatedIntoDifferentProductCompositions() throws Exception
    {
        GasSeparationDevice device = new GasSeparationDevice("gas_separation", A, B);
        Rig rig = new Rig();
        rig.evaluate(device);

        double feedFractionA = Rig.fraction(rig.feed, A);
        double productAFractionA = Rig.fraction(rig.productA, A);
        double productBFractionA = Rig.fraction(rig.productB, A);

        assertTrue(productAFractionA > feedFractionA,
                "product_a must be A-enriched: feed=" + feedFractionA + ", product_a=" + productAFractionA);
        assertTrue(productBFractionA < feedFractionA,
                "product_b must be A-depleted: feed=" + feedFractionA + ", product_b=" + productBFractionA);
        assertTrue(productAFractionA - productBFractionA > 0.2,
                "the two products must differ in composition: product_a=" + productAFractionA
                        + ", product_b=" + productBFractionA);

        assertTrue(rig.productA.totalMolarFlow() > 0.0, "product_a must carry flow");
        assertTrue(rig.productB.totalMolarFlow() > 0.0, "product_b must carry flow");
        assertTrue(rig.vent.totalMolarFlow() > 0.0, "the purge vent must carry flow");
        assertEquals(Phase.GAS, rig.productA.phase());
        assertEquals(Phase.GAS, rig.productB.phase());
        assertEquals(Phase.GAS, rig.vent.phase());
        assertEquals(FEED_TEMPERATURE_K, rig.productA.temperatureK(), 0.0);
        assertEquals(FEED_PRESSURE_PA, rig.productA.pressurePa(), 0.0);

        assertTrue(device.lastResult().saturation() > 0.0 && device.lastResult().saturation() <= 1.0,
                "saturation diagnostic=" + device.lastResult().saturation());
        assertTrue(device.lastResult().totalAdsorbedMolPerSecond() > 0.0,
                "the bed must adsorb feed before product_a can be regenerated");
    }

    @Test
    void increasingAffinityAMovesSelectivityTowardsA() throws Exception
    {
        GasSeparationDevice low = new GasSeparationDevice("low_affinity", A, B);
        Rig lowRig = new Rig().affinityA(1.0e-5);
        lowRig.evaluate(low);

        GasSeparationDevice high = new GasSeparationDevice("high_affinity", A, B);
        Rig highRig = new Rig().affinityA(1.0e-4);
        highRig.evaluate(high);

        double lowSelectivityA = low.lastResult().selectivity().getOrDefault(A, 0.0);
        double highSelectivityA = high.lastResult().selectivity().getOrDefault(A, 0.0);
        assertTrue(highSelectivityA > lowSelectivityA,
                "selectivity for A must grow with its affinity: " + lowSelectivityA + " -> " + highSelectivityA);
        assertEquals(1.0, lowSelectivityA, 0.05,
                "equal affinities must give a non-selective stage");

        double lowProductAFractionA = Rig.fraction(lowRig.productA, A);
        double highProductAFractionA = Rig.fraction(highRig.productA, A);
        assertTrue(highProductAFractionA > lowProductAFractionA,
                "product_a must get richer in A: " + lowProductAFractionA + " -> " + highProductAFractionA);
        assertTrue(Rig.fraction(highRig.productB, A) < Rig.fraction(lowRig.productB, A),
                "the raffinate must get leaner in A");

        assertTrue(high.lastResult().regenerationEnergyJ() > low.lastResult().regenerationEnergyJ(),
                "a larger adsorbed amount must cost more regeneration energy");
    }

    @Test
    void materialBalanceClosesWithFeedProductsVentAndBedTerm() throws Exception
    {
        GasSeparationDevice device = new GasSeparationDevice("gas_separation", A, B);
        Rig rig = new Rig();
        rig.evaluate(device);

        GasSeparationDevice.Result result = device.lastResult();
        assertEquals(0.0, result.totalNetAdsorbedMolPerSecond(), 1.0e-12,
                "one complete cycle returns the bed to its initial loading");

        for (SpeciesId component : List.of(A, B))
        {
            double input = rig.feed.molarFlow(component);
            double output = rig.productA.molarFlow(component)
                    + rig.productB.molarFlow(component)
                    + rig.vent.molarFlow(component)
                    + result.netAdsorbedMolPerSecond().getOrDefault(component, 0.0);
            assertEquals(input, output, 1.0e-12, "material balance for " + component);
        }

        double inputTotal = rig.feed.totalMolarFlow();
        double outputTotal = rig.productA.totalMolarFlow() + rig.productB.totalMolarFlow()
                + rig.vent.totalMolarFlow() + result.totalNetAdsorbedMolPerSecond();
        assertEquals(inputTotal, outputTotal, 1.0e-12, "total material balance");

        double adsorbedTotal = result.totalAdsorbedMolPerSecond();
        assertTrue(adsorbedTotal > 0.0, "the bed must adsorb some feed");
        assertEquals(adsorbedTotal * REGEN_ENERGY_J_PER_MOL, result.regenerationEnergyJ(), 1.0e-9,
                "regeneration energy uses the configured per-mole energy");
        assertEquals(adsorbedTotal / (QMAX_MOL_PER_KG * ADSORBENT_MASS_KG), result.saturation(), 1.0e-12,
                "saturation is the gross loading over the bed capacity");
    }

    /** Minimal device context rig for the gas separation test. */
    private static final class Rig
    {
        final ArrayMaterialStream feed = stream(Phase.GAS, FEED_TEMPERATURE_K, FEED_PRESSURE_PA,
                Map.of(A, FEED_A, B, FEED_B));
        final ArrayMaterialStream productA = new ArrayMaterialStream();
        final ArrayMaterialStream productB = new ArrayMaterialStream();
        final ArrayMaterialStream vent = new ArrayMaterialStream();
        final Map<String, Double> parameters = new LinkedHashMap<>();

        Rig()
        {
            parameters.put(GasSeparationDevice.PARAMETER_ADSORBENT_MASS, ADSORBENT_MASS_KG);
            parameters.put(GasSeparationDevice.PARAMETER_QMAX, QMAX_MOL_PER_KG);
            parameters.put(GasSeparationDevice.PARAMETER_AFFINITY_A, AFFINITY_A);
            parameters.put(GasSeparationDevice.PARAMETER_AFFINITY_B, AFFINITY_B);
            parameters.put(GasSeparationDevice.PARAMETER_PRESSURE, FEED_PRESSURE_PA);
            parameters.put(GasSeparationDevice.PARAMETER_TEMPERATURE, FEED_TEMPERATURE_K);
            parameters.put(GasSeparationDevice.PARAMETER_REGENERATION_ENERGY, REGEN_ENERGY_J_PER_MOL);
        }

        Rig affinityA(double value)
        {
            parameters.put(GasSeparationDevice.PARAMETER_AFFINITY_A, value);
            return this;
        }

        void evaluate(GasSeparationDevice device) throws DeviceException
        {
            Map<String, MaterialStream> inputs = new LinkedHashMap<>();
            inputs.put(GasSeparationDevice.PORT_FEED, feed);
            Map<String, MutableMaterialStream> outputs = new LinkedHashMap<>();
            outputs.put(GasSeparationDevice.PORT_PRODUCT_A, productA);
            outputs.put(GasSeparationDevice.PORT_PRODUCT_B, productB);
            outputs.put(GasSeparationDevice.PORT_VENT, vent);
            device.evaluate(new DeviceContext(device.id(), 1.0, inputs, outputs,
                    new ArrayInventory(), parameters));
        }

        static double fraction(ArrayMaterialStream stream, SpeciesId species)
        {
            double total = stream.totalMolarFlow();
            return total > 0.0 ? stream.molarFlow(species) / total : 0.0;
        }
    }
}
