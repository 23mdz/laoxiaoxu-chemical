package com.chemical.reaction.route;

import com.chemical.chemistry.template.ReactionFamilyTemplate;
import com.chemical.chemistry.template.ReactionTemplateRegistry;
import com.chemical.chemistry.template.TemplateConditions;
import com.chemical.chemistry.template.TemplateConditions.Environment;
import com.chemical.chemistry.template.TemplateConditions.Requirement;
import com.chemical.chemistry.template.TemplateTestData;
import com.chemical.reaction.generator.ProposalEngine;
import com.chemical.reaction.generator.ProposalReport;
import com.chemical.reaction.route.RouteChainRegistry.Chain;
import com.chemical.reaction.route.RouteChainRegistry.Step;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V15: the six acceptance criteria of the design plan applied to the authored
 * route chains (adapted where the V15 data has no equipment registry):
 * explicit raw materials, satisfiable conditions, existing processes,
 * obtainable products, no unlock deadlock and information a player can follow.
 */
class RouteChainCriteriaTest
{
    @Test
    void criterion1_rawMaterialsHaveExplicitProvenance()
    {
        ReactionTemplateRegistry.SpeciesLookup species = TemplateTestData.speciesLookup();
        for (Chain chain : RouteChainRegistry.all())
        {
            assertFalse(chain.startingMaterials().isEmpty(), chain.id() + " has no declared starting materials");
            assertTrue(new HashSet<>(chain.startingMaterials())
                            .containsAll(chain.steps().get(0).inputs()),
                    chain.id() + " first-step inputs must be declared starting materials");
            for (String starting : chain.startingMaterials())
            {
                assertTrue(species.find(starting).isPresent(),
                        chain.id() + " starting material is not a shipped substance: " + starting);
                assertTrue(chain.steps().stream().anyMatch(step -> step.inputs().contains(starting)),
                        chain.id() + " declares an unused starting material: " + starting);
                assertFalse(starting.equals(chain.target()),
                        chain.id() + " must not use its own target as a starting material");
            }
        }
    }

    @Test
    void criterion2_prerequisitesAreSatisfiable()
    {
        for (Chain chain : RouteChainRegistry.all())
            for (Step step : chain.steps())
            {
                Requirement requirement = TemplateConditions.find(step.template())
                        .orElseThrow(() -> new AssertionError(chain.id() + " step " + step.id()
                                + " has no authored conditions: " + step.template()));
                Environment environment = representative(requirement);
                TemplateConditions.Evaluation evaluation = TemplateConditions.evaluate(step.template(), environment);
                assertEquals(TemplateConditions.Execution.EXECUTABLE, evaluation.execution(),
                        chain.id() + " step " + step.id() + " should be executable at its own midpoint: "
                                + evaluation.unmet());
            }
    }

    @Test
    void criterion3_processesExistAndAreRegisteredTemplates()
    {
        for (Chain chain : RouteChainRegistry.all())
            for (Step step : chain.steps())
            {
                ReactionFamilyTemplate template = ReactionTemplateRegistry.find(step.template())
                        .orElseThrow(() -> new AssertionError(chain.id() + " references missing template "
                                + step.template()));
                assertTrue(ReactionFamilyTemplate.Family.tokens().contains(template.family().token()),
                        template.id() + " has a family that is not declared by the template data");
                assertEquals(template.id(), ReactionTemplateRegistry.find(template.id()).orElseThrow().id());
                assertFalse(template.nameEn().isBlank(), template.id());
                assertFalse(template.nameZh().isBlank(), template.id());
                assertTrue(ReactionTemplateRegistry.producing(step.product()).stream()
                                .anyMatch(candidate -> candidate.id().equals(template.id())),
                        step.product() + " is not produced by " + template.id());
            }
    }

    @Test
    void criterion4_productsAreObtainable()
    {
        for (Chain chain : RouteChainRegistry.all())
        {
            Step last = chain.steps().get(chain.steps().size() - 1);
            assertEquals(chain.target(), last.product(), chain.id());
            assertTrue(last.outputs().contains(chain.target()), chain.id());
            assertFalse(ReactionTemplateRegistry.producing(chain.target()).isEmpty(),
                    chain.id() + " target has no producing template: " + chain.target());
            assertTrue(RouteChainRegistry.forTarget(chain.target()).stream()
                            .anyMatch(registered -> registered.id().equals(chain.id())),
                    chain.id() + " is not returned by forTarget(" + chain.target() + ")");
            for (Step step : chain.steps())
                assertTrue(ReactionTemplateRegistry.producing(step.product()).stream()
                                .anyMatch(template -> template.id().equals(step.template())),
                        chain.id() + " step " + step.id() + " product is not produced by its template");
        }
    }

    @Test
    void criterion5_noUnlockDeadlock()
    {
        for (Chain chain : RouteChainRegistry.all())
        {
            Set<String> available = new HashSet<>();
            for (String starting : chain.startingMaterials())
            {
                assertFalse(starting.equals(chain.target()), chain.id() + " requires its own target");
                available.add(starting);
            }
            for (Step step : chain.steps())
            {
                for (String input : step.inputs())
                    assertTrue(available.contains(input),
                            chain.id() + " step " + step.id() + " requires " + input
                                    + " before any step can produce it");
                assertFalse(step.inputs().contains(chain.target()),
                        chain.id() + " consumes its target as an input; the unlock graph would be deadlocked");
                available.addAll(step.outputs());
            }
            assertTrue(available.contains(chain.target()),
                    chain.id() + " never makes its target available");
        }
    }

    @Test
    void criterion6_playerCanUnderstandTheNextStep()
    {
        ProposalEngine engine = ProposalEngine.load();
        for (Chain chain : RouteChainRegistry.all())
        {
            assertFalse(chain.nameEn().isBlank(), chain.id());
            assertFalse(chain.nameZh().isBlank(), chain.id());
            for (Step step : chain.steps())
            {
                ReactionFamilyTemplate template = ReactionTemplateRegistry.find(step.template()).orElseThrow();
                assertFalse(template.nameEn().isBlank(), template.id());
                assertFalse(template.nameZh().isBlank(), template.id());
                assertTrue(TemplateConditions.find(template.id()).isPresent(),
                        "conditions for " + template.id() + " are needed to explain the next step");
            }
            List<ProposalEngine.TemplateCandidate> candidates = engine.templateCandidates(chain.target());
            assertFalse(candidates.isEmpty(), chain.id() + " target has no visible candidate");
            String all = String.join("\n",
                    ProposalReport.lines(chain.target(), List.of(), candidates, List.of(), null));
            String finalTemplate = chain.steps().get(chain.steps().size() - 1).template();
            assertTrue(candidates.stream().anyMatch(candidate -> candidate.id().equals(finalTemplate)),
                    chain.id() + " final template is not visible for target " + chain.target());
            String line = all.lines()
                    .filter(candidateLine -> candidateLine.contains(finalTemplate + " "))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError(chain.id() + " final template not rendered: " + all));
            assertTrue(line.contains("evidence="), line);
            assertTrue(line.contains("execution="), line);
            assertTrue(line.contains("executable="), line);
        }
    }

    /** A complete environment inside the authored window; null environment would stay CONDITIONAL. */
    private static Environment representative(Requirement requirement)
    {
        double temp = (requirement.minTempK() + requirement.maxTempK()) / 2.0;
        double pressure = (requirement.minPressureKpa() + requirement.maxPressureKpa()) / 2.0;
        List<String> catalysts = requirement.catalysts().isEmpty()
                ? List.of()
                : List.of(requirement.catalysts().get(0));
        return new Environment(temp, pressure, catalysts, requirement.uv());
    }
}
