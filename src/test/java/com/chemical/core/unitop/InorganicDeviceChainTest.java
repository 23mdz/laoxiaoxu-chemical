package com.chemical.core.unitop;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.impl.AbsorberDevice;
import com.chemical.core.unitop.impl.CompressorDevice;
import com.chemical.core.unitop.impl.GasSeparationDevice;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4.2 integration: Compressor -> Absorber -> GasSeparation on one N2/CO2 gas
 * feed. Every stage consumes the previous stage's outlet stream, so a wrong
 * port/state/conservation contract shows up as a broken chain rather than as an
 * isolated device pass.
 *
 * <p>The streams are copied between stages explicitly (instead of sharing one
 * mutable output object) to mirror how the flowsheet edge model connects
 * separate devices: a downstream device may only read the upstream outlet.</p>
 */
class InorganicDeviceChainTest
{
    private static final SpeciesId NITROGEN = new SpeciesId("nitrogen");
    private static final SpeciesId CARBON_DIOXIDE = new SpeciesId("carbon_dioxide");
    private static final SpeciesId WATER = new SpeciesId("water");

    private static final double FEED_TEMPERATURE_K = 300.0;
    private static final double FEED_PRESSURE_PA = 100_000.0;
    private static final double NITROGEN_FLOW = 0.8;
    private static final double CARBON_DIOXIDE_FLOW = 0.2;
    private static final double TOTAL_FEED_FLOW = NITROGEN_FLOW + CARBON_DIOXIDE_FLOW;

    private static final double COMPRESSOR_RATIO = 2.0;
    private static final double COMPRESSOR_EFFICIENCY = 0.8;
    private static final double CP_J_PER_MOL_K = 29.1;
    private static final double GAMMA = 1.4;

    private static final double HENRY_CONSTANT = 1.0e-4;
    private static final double KLA_PER_S = 1.0e-2;
    private static final double CONTACT_VOLUME_M3 = 1.0;
    private static final double LIQUID_GAS_RATIO = 1.0;
    private static final double SOLVENT_FLOW = 1.0;
    private static final double CONTACT_TEMPERATURE_K = 300.0;

    private static final double ABSORBENT_MASS_KG = 0.1;
    private static final double QMAX_MOL_PER_KG = 2.0;
    private static final double AFFINITY_CO2_PA_INV = 1.0e-4;
    private static final double AFFINITY_N2_PA_INV = 1.0e-5;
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

    /** Copies the state of an upstream outlet into a fresh downstream inlet stream. */
    private static ArrayMaterialStream copyOf(MaterialStream source)
    {
        ArrayMaterialStream copy = new ArrayMaterialStream();
        for (SpeciesId species : source.components())
            copy.setMolarFlow(species, source.molarFlow(species));
        copy.setTemperatureK(source.temperatureK());
        copy.setPressurePa(source.pressurePa());
        copy.setPhase(source.phase());
        return copy;
    }

    private static DeviceContext context(String deviceId,
                                         Map<String, MaterialStream> inputs,
                                         Map<String, MutableMaterialStream> outputs,
                                         Map<String, Double> parameters)
    {
        return new DeviceContext(deviceId, 1.0, inputs, outputs, new ArrayInventory(), parameters);
    }

    private static Map<String, MaterialStream> inputs(String port, MaterialStream stream)
    {
        Map<String, MaterialStream> map = new LinkedHashMap<>();
        map.put(port, stream);
        return map;
    }

    private static Map<String, MutableMaterialStream> outputs(String portA, MutableMaterialStream a)
    {
        Map<String, MutableMaterialStream> map = new LinkedHashMap<>();
        map.put(portA, a);
        return map;
    }

    private static double fraction(MaterialStream stream, SpeciesId species)
    {
        double total = stream.totalMolarFlow();
        return total > 0.0 ? stream.molarFlow(species) / total : 0.0;
    }

    @Test
    void compressorAbsorberAndGasSeparationChain() throws Exception
    {
        // ------------------------------------------------------------------
        // 1) feed: 1 mol/s N2/CO2 gas at 100 kPa / 300 K
        // ------------------------------------------------------------------
        ArrayMaterialStream feed = stream(Phase.GAS, FEED_TEMPERATURE_K, FEED_PRESSURE_PA,
                Map.of(NITROGEN, NITROGEN_FLOW, CARBON_DIOXIDE, CARBON_DIOXIDE_FLOW));
        assertEquals(TOTAL_FEED_FLOW, feed.totalMolarFlow(), 1.0e-12);

        // ------------------------------------------------------------------
        // 2) Compressor: ratio 2, eta 0.8 -> 200 kPa, isentropic temperature rise
        // ------------------------------------------------------------------
        CompressorDevice compressor = new CompressorDevice("compressor");
        ArrayMaterialStream compressed = new ArrayMaterialStream();
        Map<String, Double> compressorParameters = new LinkedHashMap<>();
        compressorParameters.put(CompressorDevice.PARAMETER_PRESSURE_RATIO, COMPRESSOR_RATIO);
        compressorParameters.put(CompressorDevice.PARAMETER_ISENTROPIC_EFFICIENCY, COMPRESSOR_EFFICIENCY);
        compressorParameters.put(CompressorDevice.PARAMETER_CP, CP_J_PER_MOL_K);
        compressorParameters.put(CompressorDevice.PARAMETER_GAMMA, GAMMA);
        compressor.evaluate(context(compressor.id(),
                inputs(CompressorDevice.PORT_GAS_IN, feed),
                outputs(CompressorDevice.PORT_GAS_OUT, compressed),
                compressorParameters));

        double isentropicFactor = Math.pow(COMPRESSOR_RATIO, (GAMMA - 1.0) / GAMMA) - 1.0;
        double expectedTemperature = FEED_TEMPERATURE_K
                + FEED_TEMPERATURE_K * isentropicFactor / COMPRESSOR_EFFICIENCY;
        double expectedPowerW = TOTAL_FEED_FLOW * CP_J_PER_MOL_K
                * (expectedTemperature - FEED_TEMPERATURE_K);

        assertEquals(FEED_PRESSURE_PA * COMPRESSOR_RATIO, compressed.pressurePa(), 1.0e-9,
                "compressor outlet pressure");
        assertEquals(expectedTemperature, compressed.temperatureK(), 1.0e-9, "compressor outlet temperature");
        assertEquals(expectedTemperature, compressor.lastOutletTemperatureK(), 0.0);
        assertEquals(expectedPowerW, compressor.lastPowerW(), 1.0e-9, "compressor shaft power");
        assertEquals(TOTAL_FEED_FLOW, compressed.totalMolarFlow(), 1.0e-12);
        assertEquals(NITROGEN_FLOW, compressed.molarFlow(NITROGEN), 1.0e-12);
        assertEquals(CARBON_DIOXIDE_FLOW, compressed.molarFlow(CARBON_DIOXIDE), 1.0e-12);
        assertEquals(Phase.GAS, compressed.phase());

        // ------------------------------------------------------------------
        // 3) Absorber: CO2 is absorbed into 1 mol/s water at the contact temperature
        // ------------------------------------------------------------------
        ArrayMaterialStream absorberGasIn = copyOf(compressed);
        ArrayMaterialStream solventIn = stream(Phase.LIQUID, CONTACT_TEMPERATURE_K,
                compressed.pressurePa(), Map.of(WATER, SOLVENT_FLOW));
        ArrayMaterialStream offgas = new ArrayMaterialStream();
        ArrayMaterialStream richLiquid = new ArrayMaterialStream();

        AbsorberDevice absorber = new AbsorberDevice("absorber", CARBON_DIOXIDE);
        Map<String, Double> absorberParameters = new LinkedHashMap<>();
        absorberParameters.put(AbsorberDevice.PARAMETER_HENRY_CONSTANT, HENRY_CONSTANT);
        absorberParameters.put(AbsorberDevice.PARAMETER_KLA_PER_S, KLA_PER_S);
        absorberParameters.put(AbsorberDevice.PARAMETER_CONTACT_VOLUME, CONTACT_VOLUME_M3);
        absorberParameters.put(AbsorberDevice.PARAMETER_LIQUID_GAS_RATIO, LIQUID_GAS_RATIO);
        absorberParameters.put(AbsorberDevice.PARAMETER_TEMPERATURE, CONTACT_TEMPERATURE_K);
        Map<String, MaterialStream> absorberInputs = new LinkedHashMap<>();
        absorberInputs.put(AbsorberDevice.PORT_GAS_IN, absorberGasIn);
        absorberInputs.put(AbsorberDevice.PORT_SOLVENT_IN, solventIn);
        Map<String, MutableMaterialStream> absorberOutputs = new LinkedHashMap<>();
        absorberOutputs.put(AbsorberDevice.PORT_OFFGAS, offgas);
        absorberOutputs.put(AbsorberDevice.PORT_RICH_LIQUID, richLiquid);
        absorber.evaluate(context(absorber.id(), absorberInputs, absorberOutputs, absorberParameters));

        double expectedPartialPressure = CARBON_DIOXIDE_FLOW / TOTAL_FEED_FLOW * compressed.pressurePa();
        double expectedEquilibriumConcentration = HENRY_CONSTANT * expectedPartialPressure;
        double expectedAbsorbed = expectedEquilibriumConcentration * KLA_PER_S * CONTACT_VOLUME_M3;
        double expectedPressureDrop = Math.min(compressed.pressurePa() * AbsorberDevice.MAX_PRESSURE_DROP_FRACTION,
                AbsorberDevice.PACKING_PRESSURE_DROP_PA_PER_LG_RATIO * LIQUID_GAS_RATIO);

        AbsorberDevice.Result absorberResult = absorber.lastResult();
        assertEquals(expectedEquilibriumConcentration,
                absorberResult.equilibriumConcentrationMolPerM3(), 1.0e-12,
                "Henry equilibrium concentration");
        assertEquals(expectedAbsorbed, absorberResult.absorbedMolPerSecond(), 1.0e-12, "absorbed CO2");
        assertEquals(expectedPressureDrop, absorberResult.pressureDropPa(), 1.0e-12, "screening pressure drop");
        assertEquals(compressed.pressurePa() - expectedPressureDrop, offgas.pressurePa(), 1.0e-12,
                "offgas pressure");
        assertEquals(offgas.pressurePa(), absorberResult.offgasPressurePa(), 1.0e-12);

        assertEquals(CARBON_DIOXIDE_FLOW - expectedAbsorbed, offgas.molarFlow(CARBON_DIOXIDE), 1.0e-12,
                "CO2 must be absorbed");
        assertEquals(NITROGEN_FLOW, offgas.molarFlow(NITROGEN), 1.0e-12,
                "the inert carrier passes through the absorber unchanged");
        assertEquals(expectedAbsorbed, richLiquid.molarFlow(CARBON_DIOXIDE), 1.0e-12);
        assertEquals(SOLVENT_FLOW, richLiquid.molarFlow(WATER), 1.0e-12);
        assertTrue(fraction(offgas, CARBON_DIOXIDE) < fraction(absorberGasIn, CARBON_DIOXIDE),
                "the offgas must be leaner in CO2 than the absorber gas feed");
        assertEquals(Phase.GAS, offgas.phase());
        assertEquals(Phase.LIQUID, richLiquid.phase());

        // Per-component balance for the absorber stage.
        for (SpeciesId species : List.of(NITROGEN, CARBON_DIOXIDE, WATER))
        {
            double input = absorberGasIn.molarFlow(species) + solventIn.molarFlow(species);
            double output = offgas.molarFlow(species) + richLiquid.molarFlow(species);
            assertEquals(input, output, 1.0e-12, "absorber material balance for " + species);
        }

        // ------------------------------------------------------------------
        // 4) Gas separation: offgas becomes the feed; CO2/N2 affinity difference
        // ------------------------------------------------------------------
        ArrayMaterialStream separationFeed = copyOf(offgas);
        ArrayMaterialStream productA = new ArrayMaterialStream();
        ArrayMaterialStream productB = new ArrayMaterialStream();
        ArrayMaterialStream vent = new ArrayMaterialStream();

        GasSeparationDevice separation = new GasSeparationDevice("gas_separation",
                CARBON_DIOXIDE, NITROGEN);
        Map<String, Double> separationParameters = new LinkedHashMap<>();
        separationParameters.put(GasSeparationDevice.PARAMETER_ADSORBENT_MASS, ABSORBENT_MASS_KG);
        separationParameters.put(GasSeparationDevice.PARAMETER_QMAX, QMAX_MOL_PER_KG);
        separationParameters.put(GasSeparationDevice.PARAMETER_AFFINITY_A, AFFINITY_CO2_PA_INV);
        separationParameters.put(GasSeparationDevice.PARAMETER_AFFINITY_B, AFFINITY_N2_PA_INV);
        separationParameters.put(GasSeparationDevice.PARAMETER_PRESSURE, offgas.pressurePa());
        separationParameters.put(GasSeparationDevice.PARAMETER_TEMPERATURE, CONTACT_TEMPERATURE_K);
        separationParameters.put(GasSeparationDevice.PARAMETER_REGENERATION_ENERGY, REGEN_ENERGY_J_PER_MOL);
        Map<String, MaterialStream> separationInputs = new LinkedHashMap<>();
        separationInputs.put(GasSeparationDevice.PORT_FEED, separationFeed);
        Map<String, MutableMaterialStream> separationOutputs = new LinkedHashMap<>();
        separationOutputs.put(GasSeparationDevice.PORT_PRODUCT_A, productA);
        separationOutputs.put(GasSeparationDevice.PORT_PRODUCT_B, productB);
        separationOutputs.put(GasSeparationDevice.PORT_VENT, vent);
        separation.evaluate(context(separation.id(), separationInputs, separationOutputs,
                separationParameters));

        double feedFractionCO2 = fraction(separationFeed, CARBON_DIOXIDE);
        double productAFractionCO2 = fraction(productA, CARBON_DIOXIDE);
        double productBFractionCO2 = fraction(productB, CARBON_DIOXIDE);

        assertTrue(productAFractionCO2 > feedFractionCO2,
                "product_a must be CO2-enriched: feed=" + feedFractionCO2
                        + ", product_a=" + productAFractionCO2);
        assertTrue(productBFractionCO2 < feedFractionCO2,
                "product_b must be CO2-depleted: feed=" + feedFractionCO2
                        + ", product_b=" + productBFractionCO2);
        assertTrue(productAFractionCO2 - productBFractionCO2 > 0.2,
                "the two separation products must differ: product_a=" + productAFractionCO2
                        + ", product_b=" + productBFractionCO2);
        assertTrue(productA.totalMolarFlow() > 0.0);
        assertTrue(productB.totalMolarFlow() > 0.0);
        assertTrue(vent.totalMolarFlow() > 0.0);

        GasSeparationDevice.Result separationResult = separation.lastResult();
        assertEquals(0.0, separationResult.totalNetAdsorbedMolPerSecond(), 1.0e-12,
                "one complete cycle returns the bed to its initial loading");
        for (SpeciesId species : List.of(NITROGEN, CARBON_DIOXIDE))
        {
            double input = separationFeed.molarFlow(species);
            double output = productA.molarFlow(species) + productB.molarFlow(species)
                    + vent.molarFlow(species)
                    + separationResult.netAdsorbedMolPerSecond().getOrDefault(species, 0.0);
            assertEquals(input, output, 1.0e-12, "gas separation material balance for " + species);
        }
        double separationOutputTotal = productA.totalMolarFlow() + productB.totalMolarFlow()
                + vent.totalMolarFlow() + separationResult.totalNetAdsorbedMolPerSecond();
        assertEquals(separationFeed.totalMolarFlow(), separationOutputTotal, 1.0e-12,
                "gas separation total material balance");
        assertTrue(separationResult.totalAdsorbedMolPerSecond() > 0.0, "the bed must adsorb feed");
        assertEquals(separationResult.totalAdsorbedMolPerSecond() * REGEN_ENERGY_J_PER_MOL,
                separationResult.regenerationEnergyJ(), 1.0e-9, "regeneration energy");
        assertTrue(separationResult.saturation() > 0.0 && separationResult.saturation() <= 1.0,
                "saturation diagnostic=" + separationResult.saturation());
    }
}
