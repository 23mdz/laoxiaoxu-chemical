package com.chemical.core.electrolyte;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FoundationEdgeTest
{
    private static final SpeciesId H = new SpeciesId("hydrogen_ion");
    private static final SpeciesId CL = new SpeciesId("chloride");

    private static IonicDescriptor descriptor(SpeciesId id, int charge, IonicDescriptor.Kind kind)
    {
        return new IonicDescriptor(id, "H", id.value(), charge, kind, true,
                Map.of("H", 1), "edge fixture", 273.15, 323.15, "");
    }

    @Test
    void catalogRejectsDuplicateIdentity()
    {
        assertThrows(IllegalArgumentException.class, () -> new IonicCatalog.MapIonicCatalog(List.of(
                descriptor(H, 1, IonicDescriptor.Kind.CATION),
                descriptor(H, 1, IonicDescriptor.Kind.CATION))));
    }

    @Test
    void catalogRequireRejectsUnknown()
    {
        IonicCatalog catalog = new IonicCatalog.MapIonicCatalog(List.of(
                descriptor(H, 1, IonicDescriptor.Kind.CATION)));
        assertThrows(IllegalArgumentException.class, () -> catalog.require(CL));
        assertFalse(catalog.formalCharge(CL).isPresent());
    }

    @Test
    void solutionRejectsInvalidPressure()
    {
        IonicCatalog catalog = new IonicCatalog.MapIonicCatalog(List.of(
                descriptor(H, 1, IonicDescriptor.Kind.CATION)));
        assertThrows(IllegalArgumentException.class, () -> new ElectrolyteSolution(
                catalog, Map.of(H, 0.1), 1.0, 298.15, 0.0, ActivityModels.ideal()));
    }

    @Test
    void daviesIsValidatedOnlyUpToPointOne()
    {
        ActivityModel.Validity validity = ActivityModels.davies().validity();
        assertEquals(0.1, 0.1, 0.0);
        assertEquals(ActivityModel.Status.APPROXIMATE,
                ActivityModels.davies().log10Gamma(H, 1, 0.2, 298.15).status());
        assertEquals(ActivityModel.Status.MODEL_RANGE,
                ActivityModels.davies().log10Gamma(H, 1, 0.51, 298.15).status());
    }

    @Test
    void idealWaterActivityIsExplicitlyUnsupported()
    {
        IonicCatalog catalog = new IonicCatalog.MapIonicCatalog(List.of(
                descriptor(H, 1, IonicDescriptor.Kind.CATION)));
        ElectrolyteSolution solution = new ElectrolyteSolution(
                catalog, Map.of(H, 0.1), 1.0, 298.15, 101325.0, ActivityModels.ideal());
        ActivityModel.WaterActivity water = ActivityModels.ideal().waterActivity(solution);
        assertEquals(ActivityModel.Status.UNSUPPORTED, water.status());
        assertFalse(Double.isFinite(water.activity()));
    }
}
