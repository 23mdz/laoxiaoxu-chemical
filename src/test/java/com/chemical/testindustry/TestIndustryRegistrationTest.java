package com.chemical.testindustry;

import com.chemical.api.ApiContractException;
import com.chemical.api.ApiExtensions;
import com.chemical.api.ChemicalApi;
import com.chemical.api.DeviceSpi;
import com.chemical.api.NamespacedId;
import com.chemical.api.SolverSpi;
import com.chemical.api.SubstanceOwnership;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 17-03 registration evidence: the addon registers its new substance, device
 * type, custom solver, three device models and one property provider through
 * the public API only, and foreign-ownership attempts fail with locatable
 * errors.
 */
class TestIndustryRegistrationTest
{
    @AfterEach
    void cleanUp()
    {
        TestIndustryFixtures.reset();
    }

    @Test
    void registersSubstanceDeviceSolverModelsAndPropertyProvider()
    {
        TestIndustryFixtures.reset();
        TestIndustryContent.Registration registration = TestIndustryContent.ensureRegistered();

        assertEquals(TestIndustryIds.SUBSTANCE_DISTILLATE, registration.substanceId());
        assertEquals(TestIndustryIds.DEVICE_RETORT, registration.deviceId());
        assertEquals(TestIndustryIds.SOLVER_SINGLE_PASS, registration.solverId());
        assertEquals(3, registration.modelIds().size());
        assertTrue(registration.propertyProviderPresent());
        assertTrue(registration.chemicalBaseExtended(),
                "V17.1 pre-registers the built-in substances, including chemical:water");
        assertTrue(registration.warnings().isEmpty(), registration.warnings().toString());
        assertEquals("1.1.0", ChemicalApi.requireVersion("1.1.0").toString());
        assertEquals("1.1.0", ChemicalApi.requireVersion("1.0.0").toString());
        assertEquals("1.1.0", ChemicalApi.versionString());

        SubstanceOwnership.Definition definition = ChemicalApi.substances()
                .require(NamespacedId.parse(TestIndustryIds.SUBSTANCE_DISTILLATE));
        assertEquals(TestIndustryIds.OWNER, definition.owner());
        assertEquals("H2O", definition.attribute("formula"));
        assertEquals("liquid", definition.attribute("state"));
        assertEquals("solvent,purified", definition.attribute("tags"));

        DeviceSpi device = ChemicalApi.devices().require(NamespacedId.parse(TestIndustryIds.DEVICE_RETORT));
        assertEquals(TestIndustryIds.OWNER, device.owner());
        assertEquals(TestIndustryIds.MODEL_RETORT, device.modelId());
        assertEquals(4, device.ports().size());
        assertEquals(Set.of("tick", "retort", "chemical_test_industry:controlled"), device.capabilities());

        SolverSpi solver = ChemicalApi.solvers().require(NamespacedId.parse(TestIndustryIds.SOLVER_SINGLE_PASS));
        assertEquals(TestIndustryIds.OWNER, solver.owner());
        assertEquals("1.0.0", solver.version());
        assertFalse(solver.isDefault());
        assertTrue(solver.capabilities().contains(SolverSpi.CAPABILITY_SEQUENTIAL));
        assertTrue(solver.capabilities().contains(SolverSpi.CAPABILITY_MODULAR));
        assertTrue(solver.capabilities().contains("chemical_test_industry:single_pass"));

        for (String modelId : TestIndustryContent.modelIds())
            assertTrue(ApiExtensions.deviceModel(modelId).isPresent(), "missing model " + modelId);
        assertEquals(1, ApiExtensions.propertyProviders().size());
        assertEquals(ChemicalApi.BUILTIN_SUBSTANCE_COUNT + 1, ChemicalApi.substances().size());
        assertEquals(1, ChemicalApi.devices().size());
        assertEquals(2, ChemicalApi.solvers().size(), "built-in sequential + addon solver");
    }

    @Test
    void secondRegistrationPassIsIdempotent()
    {
        TestIndustryFixtures.reset();
        TestIndustryContent.Registration first = TestIndustryContent.ensureRegistered();
        TestIndustryContent.Registration second = TestIndustryContent.ensureRegistered();

        assertEquals(ChemicalApi.BUILTIN_SUBSTANCE_COUNT + 1, ChemicalApi.substances().size());
        assertEquals(1, ChemicalApi.devices().size());
        assertEquals(2, ChemicalApi.solvers().size());
        assertEquals(ApiExtensions.builtinDeviceModelIds().size() + 3,
                ApiExtensions.deviceModelIds().size());
        assertEquals(1, ApiExtensions.propertyProviders().size());
        assertEquals(first.warnings(), second.warnings());
        assertTrue(ApiExtensions.report().failures().isEmpty(),
                "a duplicate second pass must not create extension failures");
    }

    @Test
    void foreignOwnershipIsRejectedWithLocatableErrors()
    {
        TestIndustryFixtures.reset();

        ApiContractException substanceError = assertThrows(ApiContractException.class,
                () -> SubstanceOwnership.Definition.of(TestIndustryIds.CHEMICAL_WATER_OWNERSHIP_ID,
                        TestIndustryIds.OWNER, Map.of("formula", "H2O")));
        assertEquals(ApiContractException.Code.INVALID_OWNER, substanceError.code());
        assertEquals(TestIndustryIds.CHEMICAL_WATER_OWNERSHIP_ID, substanceError.identifier());
        assertTrue(substanceError.field().contains("owner"), substanceError.field());
        assertTrue(substanceError.getMessage().startsWith("[INVALID_OWNER]"), substanceError.getMessage());
        assertTrue(substanceError.getMessage().contains("fix:"));

        ApiContractException deviceError = assertThrows(ApiContractException.class,
                () -> new DeviceSpi.Descriptor("chemical:retort", TestIndustryIds.OWNER, List.of(), Set.of()));
        assertEquals(ApiContractException.Code.INVALID_OWNER, deviceError.code());
        assertTrue(deviceError.field().contains("owner"), deviceError.field());
        assertTrue(deviceError.getMessage().contains("fix:"));

        assertEquals(ChemicalApi.BUILTIN_SUBSTANCE_COUNT,
                ChemicalApi.substances().definitions().size());
        assertEquals(0, ChemicalApi.devices().size());
    }
}
