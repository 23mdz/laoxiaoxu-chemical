package com.chemical.reaction.generator;

import com.chemical.chemistry.template.TemplateConditions.Axis;
import com.chemical.chemistry.template.TemplateConditions.Environment;
import com.chemical.chemistry.template.TemplateConditions.Execution;
import com.chemical.container.IChemicalContainer;
import com.chemical.reaction.generator.ProposalEngine.TemplateCandidate;
import com.chemical.reaction.generator.ProposalEnvironment.Reading;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V15.1: the live environment reader and its dual-axis evaluation. A satisfied
 * live environment is EXECUTABLE with {@code executable=true}; a readable gate
 * outside its window stays CONDITIONAL; an empty environment and a UV gate the
 * runtime cannot read stay UNKNOWN and are never guessed.
 */
class ProposalEnvironmentTest
{
    private static final double EPS = 1e-9;

    /** Minimal live-container stand-in: no NBT and no game registries. */
    private static final class TestContainer implements IChemicalContainer
    {
        private final Map<String, Double> contents = new LinkedHashMap<>();
        private int capacity = 1_000;
        private double temperature = 20.0;
        private double pressureBoostKpa;
        private boolean sealed;

        @Override
        public int getCapacity()
        {
            return capacity;
        }

        @Override
        public void setCapacity(int capacity)
        {
            this.capacity = capacity;
        }

        @Override
        public Map<String, Double> getContents()
        {
            return contents;
        }

        @Override
        public double insert(String substanceId, double grams)
        {
            if (grams <= 0) return 0;
            contents.merge(substanceId, grams, Double::sum);
            return 0;
        }

        @Override
        public double extract(String substanceId, double grams)
        {
            double have = contents.getOrDefault(substanceId, 0.0);
            double take = Math.min(have, Math.max(0.0, grams));
            if (take <= 0) return 0;
            if (take >= have - EPS) contents.remove(substanceId);
            else contents.put(substanceId, have - take);
            return take;
        }

        @Override
        public double getMass(String substanceId)
        {
            return contents.getOrDefault(substanceId, 0.0);
        }

        @Override
        public double getVolume(String substanceId)
        {
            return 0.0;
        }

        @Override
        public double getTotalVolume()
        {
            return 0.0;
        }

        @Override
        public void clear()
        {
            contents.clear();
        }

        @Override
        public double getTemperature()
        {
            return temperature;
        }

        @Override
        public void setTemperature(double celsius)
        {
            this.temperature = celsius;
        }

        @Override
        public boolean isSealed()
        {
            return sealed;
        }

        @Override
        public void setSealed(boolean sealed)
        {
            this.sealed = sealed;
        }

        @Override
        public double getPressureBoostKpa()
        {
            return pressureBoostKpa;
        }

        @Override
        public void setPressureBoostKpa(double boostKpa)
        {
            this.pressureBoostKpa = boostKpa;
        }
    }

    private static TestContainer esterificationContainer()
    {
        TestContainer container = new TestContainer();
        container.setTemperature(90.0);
        container.setSealed(true);
        container.setPressureBoostKpa(120.0);
        container.insert("sulfuric_acid", 5.0);
        return container;
    }

    private static TemplateCandidate candidate(ProposalEngine engine, String product, Environment environment,
                                               String templateId)
    {
        return engine.templateCandidates(product, environment).stream()
                .filter(candidate -> candidate.id().equals(templateId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no candidate " + templateId + " for " + product));
    }

    @Test
    void readsTemperaturePressureAndCatalystsAndMarksUvUnknown()
    {
        Reading reading = ProposalEnvironment.fromContainer(esterificationContainer(), "test vessel");
        Environment environment = reading.environment();
        assertEquals(363.15, environment.tempK(), EPS);
        assertEquals(120.0, environment.pressureKpa(), EPS);
        assertTrue(environment.catalysts().contains("sulfuric_acid"));
        assertFalse(environment.unknown(Axis.TEMPERATURE));
        assertFalse(environment.unknown(Axis.PRESSURE));
        assertFalse(environment.unknown(Axis.CATALYSTS));
        assertTrue(environment.unknown(Axis.UV), "no UV source exists in this runtime");
        List<String> described = reading.describe();
        assertTrue(described.get(0).contains("environment source: test vessel"), described.toString());
        assertTrue(described.stream().anyMatch(line -> line.contains("temperature: 363.15 K")), described.toString());
        assertTrue(described.stream().anyMatch(line -> line.contains("pressure: 120.00 kPa")), described.toString());
        assertTrue(described.stream().anyMatch(line -> line.contains("UV: UNKNOWN")), described.toString());
        assertTrue(described.stream().anyMatch(line -> line.contains("UV stays unknown")), described.toString());
    }

    @Test
    void satisfiedLiveEnvironmentMakesTheTemplateExecutable()
    {
        Reading reading = ProposalEnvironment.fromContainer(esterificationContainer(), "test vessel");
        ProposalEngine engine = ProposalEngine.load();
        TemplateCandidate candidate = candidate(engine, "ethyl_acetate", reading.environment(),
                "tpl_esterification");
        assertEquals(Execution.EXECUTABLE.token(), candidate.executionState());
        assertTrue(candidate.executable());
        String lines = String.join("\n", ProposalReport.lines("ethyl_acetate", List.of(), List.of(candidate),
                List.of(), null, null, reading.describe()));
        String line = lines.lines().filter(candidateLine -> candidateLine.contains("tpl_esterification "))
                .findFirst().orElseThrow();
        assertTrue(line.contains("execution=EXECUTABLE"), line);
        assertTrue(line.contains("executable=true"), line);
        assertTrue(lines.contains("environment source: test vessel"), lines);
    }

    @Test
    void unsatisfiedTemperatureInTheLiveVesselStaysConditional()
    {
        TestContainer container = esterificationContainer();
        container.setTemperature(200.0);
        Reading reading = ProposalEnvironment.fromContainer(container, "test vessel");
        TemplateCandidate candidate = candidate(ProposalEngine.load(), "ethyl_acetate",
                reading.environment(), "tpl_esterification");
        assertEquals(Execution.CONDITIONAL.token(), candidate.executionState());
        assertFalse(candidate.executable());
    }

    @Test
    void missingCatalystInTheLiveVesselStaysConditional()
    {
        TestContainer container = esterificationContainer();
        container.getContents().remove("sulfuric_acid");
        Reading reading = ProposalEnvironment.fromContainer(container, "test vessel");
        TemplateCandidate candidate = candidate(ProposalEngine.load(), "ethyl_acetate",
                reading.environment(), "tpl_esterification");
        assertEquals(Execution.CONDITIONAL.token(), candidate.executionState());
        assertFalse(candidate.executable());
    }

    @Test
    void emptyEnvironmentKeepsGatedTemplatesUnknown()
    {
        Reading reading = ProposalEnvironment.none("no player");
        Environment environment = reading.environment();
        assertTrue(environment.unknown(Axis.TEMPERATURE));
        assertTrue(environment.unknown(Axis.PRESSURE));
        assertTrue(environment.unknown(Axis.CATALYSTS));
        assertTrue(environment.unknown(Axis.UV));
        ProposalEngine engine = ProposalEngine.load();
        TemplateCandidate candidate = candidate(engine, "ethyl_acetate", environment, "tpl_esterification");
        assertEquals(Execution.UNKNOWN.token(), candidate.executionState());
        assertFalse(candidate.executable());
        String lines = String.join("\n", ProposalReport.lines("ethyl_acetate", List.of(),
                engine.templateCandidates("ethyl_acetate", environment), List.of(), null, null,
                reading.describe()));
        assertTrue(lines.contains("execution=UNKNOWN"), lines);
        assertFalse(lines.contains("execution=CONDITIONAL"), lines);
        assertFalse(lines.contains("executable=true"), lines);
        assertTrue(lines.contains("environment source: none (no player)"), lines);
        assertTrue(lines.contains("execution stays UNKNOWN"), lines);
    }

    @Test
    void uvRequiringTemplateStaysUnknownWithoutUvSource()
    {
        TestContainer container = new TestContainer();
        container.setTemperature(100.0);
        container.setSealed(true);
        container.setPressureBoostKpa(120.0);
        Reading reading = ProposalEnvironment.fromContainer(container, "test vessel");
        ProposalEngine engine = ProposalEngine.load();
        TemplateCandidate candidate = candidate(engine, "chloromethane", reading.environment(),
                "tpl_halogenation");
        assertEquals(Execution.UNKNOWN.token(), candidate.executionState(),
                "UV is unreadable and must not be guessed");
        assertFalse(candidate.executable());
        // A readable UV source would make the same temperature/pressure window executable.
        TemplateCandidate withUv = candidate(engine, "chloromethane",
                new Environment(373.15, 120.0, List.of(), true), "tpl_halogenation");
        assertEquals(Execution.EXECUTABLE.token(), withUv.executionState());
        assertTrue(withUv.executable());
    }

    @Test
    void readableFailureWinsOverAnUnknownAxis()
    {
        TestContainer container = new TestContainer();
        container.setTemperature(20.0);
        container.setSealed(true);
        container.setPressureBoostKpa(120.0);
        Reading reading = ProposalEnvironment.fromContainer(container, "test vessel");
        TemplateCandidate candidate = candidate(ProposalEngine.load(), "chloromethane",
                reading.environment(), "tpl_halogenation");
        assertEquals(Execution.CONDITIONAL.token(), candidate.executionState(),
                "293.15 K is below the 300..450 K window, a definite readable failure");
        assertFalse(candidate.executable());
    }

    @Test
    void unknownUvDoesNotBlockATemplateThatDoesNotRequireIt()
    {
        Environment environment = new Environment(363.15, 120.0, List.of("sulfuric_acid"), false,
                EnumSet.of(Axis.UV));
        TemplateCandidate candidate = candidate(ProposalEngine.load(), "ethyl_acetate",
                environment, "tpl_esterification");
        assertEquals(Execution.EXECUTABLE.token(), candidate.executionState());
        assertTrue(candidate.executable());
    }

    @Test
    void unsealedVesselReadsThePressureModelZeroAndCannotSatisfyAPressureGate()
    {
        TestContainer container = esterificationContainer();
        container.setSealed(false);
        Reading reading = ProposalEnvironment.fromContainer(container, "test vessel");
        assertEquals(0.0, reading.environment().pressureKpa(), EPS);
        assertFalse(reading.environment().unknown(Axis.PRESSURE));
        TemplateCandidate candidate = candidate(ProposalEngine.load(), "ethyl_acetate",
                reading.environment(), "tpl_esterification");
        assertEquals(Execution.CONDITIONAL.token(), candidate.executionState());
        assertFalse(candidate.executable());
    }

    @Test
    void dosingBufferContentsCountAsPresentCatalysts()
    {
        TestContainer vessel = esterificationContainer();
        vessel.getContents().remove("sulfuric_acid");
        TestContainer buffer = new TestContainer();
        buffer.insert("sulfuric_acid", 2.0);
        Reading reading = ProposalEnvironment.fromContainer(vessel, buffer, "test vessel");
        assertTrue(reading.environment().catalysts().contains("sulfuric_acid"));
        TemplateCandidate candidate = candidate(ProposalEngine.load(), "ethyl_acetate",
                reading.environment(), "tpl_esterification");
        assertEquals(Execution.EXECUTABLE.token(), candidate.executionState());
    }

    @Test
    void noEnvironmentReportsNoSourceAndAllUnknownAxes()
    {
        Reading reading = ProposalEnvironment.none("console/RCON has no player");
        List<String> lines = reading.describe();
        assertTrue(lines.get(0).contains("environment source: none (console/RCON has no player)"),
                lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("temperature: UNKNOWN")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("pressure: UNKNOWN")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("catalysts: UNKNOWN")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("UV: UNKNOWN")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("execution stays UNKNOWN")), lines.toString());
    }
}
