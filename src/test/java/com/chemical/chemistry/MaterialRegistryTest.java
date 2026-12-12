package com.chemical.chemistry;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V2.1: the bundled apparatus material table, its default mapping and the
 * pressure ratings that decide whether a vessel shatters (glass / ceramic),
 * deforms (steel / teflon) or keeps venting. Pure data + pure maths, so the
 * whole feature is asserted in a plain JUnit JVM.
 */
class MaterialRegistryTest
{
    @BeforeEach
    void loadBundledTable()
    {
        MaterialRegistry.reload();
    }

    @AfterAll
    static void restoreBundledTable()
    {
        MaterialRegistry.reload();
    }

    @Test
    void bundledTableLoadsTheFourDesignedMaterials()
    {
        assertEquals(4, MaterialRegistry.materials().size());
        assertTrue(MaterialRegistry.materials().containsKey("glass"));
        assertTrue(MaterialRegistry.materials().containsKey("steel"));
        assertTrue(MaterialRegistry.materials().containsKey("teflon"));
        assertTrue(MaterialRegistry.materials().containsKey("ceramic"));
        assertEquals(MaterialRegistry.DEFAULT_MATERIAL_ID, MaterialRegistry.defaultMaterialId());
    }

    @Test
    void unknownApparatusFallsBackToGlass()
    {
        assertEquals("glass", MaterialRegistry.materialFor(null).id());
        assertEquals("glass", MaterialRegistry.materialFor("").id());
        assertEquals("glass", MaterialRegistry.materialFor("no_such_apparatus").id());
        assertEquals("glass", MaterialRegistry.materialFor("beaker").id());
        assertEquals(100.0, MaterialRegistry.materialFor("beaker").maxPressureDifferenceKpa(), 1e-9);
    }

    @Test
    void apparatusMappingCoversTheDocumentedEquipment()
    {
        assertEquals("steel", MaterialRegistry.materialFor("pump").id());
        assertEquals("steel", MaterialRegistry.materialFor("compressor").id());
        assertEquals("steel", MaterialRegistry.materialFor("gas_generator").id());
        assertEquals("teflon", MaterialRegistry.materialFor("valve").id());
        assertEquals("ceramic", MaterialRegistry.materialFor("mortar").id());
        assertEquals(1000.0, MaterialRegistry.maxPressureKpa("compressor"), 1e-9);
        assertEquals(500.0, MaterialRegistry.maxPressureKpa("valve"), 1e-9);
        assertEquals(150.0, MaterialRegistry.maxPressureKpa("mortar"), 1e-9);
    }

    @Test
    void materialPropertiesMatchTheDesignedValues()
    {
        assertEquals(0.25, MaterialRegistry.conductivity("valve"), 1e-9);
        assertEquals(1.5, MaterialRegistry.conductivity("mortar"), 1e-9);
        assertEquals(45.0, MaterialRegistry.conductivity("compressor"), 1e-9);
        assertTrue(MaterialRegistry.transparent("beaker"));
        assertFalse(MaterialRegistry.transparent("pump"));
        assertEquals(MaterialRegistry.FailureMode.SHATTER, MaterialRegistry.failure("beaker"));
        assertEquals(MaterialRegistry.FailureMode.DEFORM, MaterialRegistry.failure("compressor"));
        assertEquals(MaterialRegistry.FailureMode.DEFORM, MaterialRegistry.failure("valve"));
        assertEquals(MaterialRegistry.FailureMode.SHATTER, MaterialRegistry.failure("mortar"));
        assertEquals(List.of("steel", "iron"), MaterialRegistry.materialFor("pump").blocks());
    }

    @Test
    void heatLossFactorsFollowTheConductivityOrder()
    {
        // V2.2: low conductivity keeps a vessel warm longer; glass is the reference.
        double teflon = MaterialRegistry.heatLossFactor("valve");
        double glass = MaterialRegistry.heatLossFactor("beaker");
        double ceramic = MaterialRegistry.heatLossFactor("mortar");
        double steel = MaterialRegistry.heatLossFactor("pump");

        assertEquals(0.9, teflon, 1e-9);
        assertEquals(1.0, glass, 1e-9);
        assertEquals(1.1, ceramic, 1e-9);
        assertEquals(1.8, steel, 1e-9);
        assertTrue(teflon < glass && glass < ceramic && ceramic < steel,
                "teflon < glass < ceramic < steel must stay monotonic");
    }

    @Test
    void heatLossFactorDefaultsToGlassForUnknownApparatus()
    {
        assertEquals(1.0, MaterialRegistry.heatLossFactor(null), 1e-9);
        assertEquals(1.0, MaterialRegistry.heatLossFactor(""), 1e-9);
        assertEquals(1.0, MaterialRegistry.heatLossFactor("no_such_apparatus"), 1e-9);
    }

    @Test
    void pressureThresholdsFollowTheMaterialRating()
    {
        double ambient = MaterialRegistry.AMBIENT_PRESSURE_KPA;

        // glass: 100 kPa gauge -> shatters above ~201 kPa absolute
        assertFalse(MaterialRegistry.failsUnderPressure("beaker", ambient + 99.9));
        assertTrue(MaterialRegistry.failsUnderPressure("beaker", ambient + 100.1));

        // teflon: 500 kPa gauge
        assertFalse(MaterialRegistry.failsUnderPressure("valve", ambient + 499.9));
        assertTrue(MaterialRegistry.failsUnderPressure("valve", ambient + 500.1));

        // steel: 1000 kPa gauge
        assertFalse(MaterialRegistry.failsUnderPressure("compressor", ambient + 999.9));
        assertTrue(MaterialRegistry.failsUnderPressure("compressor", ambient + 1000.1));

        // ceramic: 150 kPa gauge, the weakest shattering shell after glass
        assertFalse(MaterialRegistry.failsUnderPressure("mortar", ambient + 149.9));
        assertTrue(MaterialRegistry.failsUnderPressure("mortar", ambient + 150.1));

        // vacuum / below ambient / bad input never fails a shell
        assertFalse(MaterialRegistry.failsUnderPressure("beaker", 0.0));
        assertFalse(MaterialRegistry.failsUnderPressure("beaker", ambient));
        assertFalse(MaterialRegistry.failsUnderPressure("beaker", Double.NaN));
        assertEquals(0.0, MaterialRegistry.overpressureKpa(50.0), 1e-9);
        assertEquals(150.0, MaterialRegistry.overpressureKpa(ambient + 150.0), 1e-6);
    }

    @Test
    void corruptDataKeepsTheLastGoodTable()
    {
        assertEquals(1000.0, MaterialRegistry.maxPressureKpa("pump"), 1e-9);

        assertFalse(MaterialRegistry.applyJson("{ this is not json", "test"));
        assertEquals(1000.0, MaterialRegistry.maxPressureKpa("pump"), 1e-9);

        assertFalse(MaterialRegistry.applyJson("{\"apparatus\":{\"pump\":\"steel\"}}", "test"));
        assertEquals(1000.0, MaterialRegistry.maxPressureKpa("pump"), 1e-9);

        String custom = "{\"materials\":{\"glass\":{\"max_pressure_difference_kpa\":250.0,"
                + "\"conductivity_w_mk\":1.0,\"transparent\":true,\"blocks\":[\"glass\"],"
                + "\"failure\":\"shatter\"}},\"apparatus\":{\"beaker\":\"glass\"}}";
        assertTrue(MaterialRegistry.applyJson(custom, "test"));
        assertEquals(250.0, MaterialRegistry.maxPressureKpa("beaker"), 1e-9);
    }

    @Test
    void reloadRestoresTheBundledTable()
    {
        assertTrue(MaterialRegistry.applyJson(
                "{\"materials\":{\"glass\":{\"max_pressure_difference_kpa\":250.0}}}", "test"));
        assertEquals(250.0, MaterialRegistry.maxPressureKpa("beaker"), 1e-9);

        MaterialRegistry.reload();
        assertEquals(4, MaterialRegistry.materials().size());
        assertEquals(100.0, MaterialRegistry.maxPressureKpa("beaker"), 1e-9);
        assertEquals("steel", MaterialRegistry.materialFor("pump").id());
    }
}
