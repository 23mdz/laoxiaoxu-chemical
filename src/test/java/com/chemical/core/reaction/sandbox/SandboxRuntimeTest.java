package com.chemical.core.reaction.sandbox;

import com.chemical.chemistry.sandbox.CapabilityJsonLoader;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end check of {@link SandboxRuntime} with the bundled capability and
 * template data. Both resources are read as classpath strings and parsed with
 * the production loaders, so a data/schema regression fails here too.
 */
class SandboxRuntimeTest
{
    private static final SpeciesId H = new SpeciesId("hydrogen_ion");
    private static final SpeciesId OH = new SpeciesId("hydroxide");
    private static final SpeciesId WATER = new SpeciesId("water");

    private static final String ACID_BASE_TEMPLATE = "p4_strong_acid_base_water";
    private static final String CAPABILITY_RESOURCE = "/data/chemical/capabilities/ions.json";
    private static final String TEMPLATE_RESOURCE = "/data/chemical/templates/sandbox.json";

    private static String readResource(String path) throws IOException
    {
        try (InputStream stream = SandboxRuntimeTest.class.getResourceAsStream(path))
        {
            if (stream == null) throw new IOException("missing bundled resource " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static SandboxRuntime runtime() throws IOException
    {
        CapabilityCatalog capabilities = CapabilityJsonLoader.parse(readResource(CAPABILITY_RESOURCE));
        List<ReactionTemplate> templates = TemplateJsonLoader.parse(readResource(TEMPLATE_RESOURCE));
        return new SandboxRuntime(capabilities, new TemplateRegistry(templates), NetworkLimits.DEFAULT);
    }

    /** k = 1 M^-1 s^-1, K = 1e14, first order in H+ and OH-, first order in water for the reverse path. */
    private static MassActionKinetics.Parameters acidBaseParameters()
    {
        return new MassActionKinetics.Parameters(1.0, 0.0, 1.0e14,
                Map.of(H, 1, OH, 1), Map.of(WATER, 1), -55.83);
    }

    @Test
    void acidBaseNeutralizationRunsEndToEnd() throws IOException
    {
        SandboxRuntime runtime = runtime();
        Map<SpeciesId, Double> moles = new LinkedHashMap<>();
        moles.put(H, 1.0);
        moles.put(OH, 1.0);
        Map<String, MassActionKinetics.Parameters> kinetics =
                Map.of(ACID_BASE_TEMPLATE, acidBaseParameters());

        SandboxRuntime.SandboxRuntimeResult first = runtime.step(moles, 1.0, 298.15, kinetics, 0.01);
        assertEquals(1, first.instances().size(), first.diagnostics().toString());
        assertEquals(0.01, first.extentTotal(), 1e-9);
        moles = first.nextMoles();

        double extentTotal = first.extentTotal();
        for (int index = 1; index < 100; index++)
        {
            SandboxRuntime.SandboxRuntimeResult step = runtime.step(moles, 1.0, 298.15, kinetics, 0.01);
            moles = step.nextMoles();
            extentTotal += step.extentTotal();
        }

        double hydrogen = moles.getOrDefault(H, 0.0);
        double hydroxide = moles.getOrDefault(OH, 0.0);
        double water = moles.getOrDefault(WATER, 0.0);

        assertTrue(hydrogen < 1.0, "H+ must decrease, got " + hydrogen);
        assertTrue(hydroxide < 1.0, "OH- must decrease, got " + hydroxide);
        assertTrue(water > 0.0, "water must form, got " + water);
        assertEquals(0.0, hydrogen - hydroxide, 1e-12,
                "total charge must stay neutral: +1 * H+ and -1 * OH-");
        assertEquals(water, extentTotal, 1e-9, "water equals produced extent");
    }

    @Test
    void missingKineticsParametersAreReported() throws IOException
    {
        SandboxRuntime runtime = runtime();
        Map<SpeciesId, Double> moles = new LinkedHashMap<>();
        moles.put(H, 1.0);
        moles.put(OH, 1.0);

        SandboxRuntime.SandboxRuntimeResult result =
                runtime.step(moles, 1.0, 298.15, Map.of(), 0.01);

        assertTrue(result.instances().isEmpty(), "unparameterised candidate must not be applied");
        assertEquals(0.0, result.extentTotal(), 1e-12);
        assertEquals(1.0, result.nextMoles().getOrDefault(H, 0.0), 1e-12);
        assertEquals(1.0, result.nextMoles().getOrDefault(OH, 0.0), 1e-12);
        assertTrue(result.diagnostics().stream().anyMatch(diagnostic ->
                        diagnostic.code() == SandboxReactionNetwork.DiagnosticCode.MISSING_THERMO),
                result.diagnostics().toString());
    }
}
