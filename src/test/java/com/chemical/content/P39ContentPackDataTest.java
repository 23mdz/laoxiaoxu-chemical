package com.chemical.content;

import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.sandbox.FunctionalGroupMatcher;
import com.chemical.core.sandbox.FunctionalGroupPattern;
import com.chemical.core.sandbox.MolecularGraph;
import com.chemical.core.sandbox.MolecularGraphTransformation;
import com.chemical.core.sandbox.Product;
import com.chemical.core.sandbox.Reactant;
import com.chemical.core.sandbox.ReactionTemplate;
import com.chemical.core.sandbox.SpeciesGraphAdapter;
import com.chemical.core.sandbox.SpeciesStructureIndex;
import com.chemical.core.sandbox.TransformationRun;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.chemical.reaction.route.Route;
import com.chemical.reaction.route.RouteBrowser;
import com.chemical.reaction.route.RouteFilter;
import com.chemical.reaction.route.RouteQuery;
import com.chemical.reaction.route.RouteResult;
import com.chemical.reaction.route.RouteStep;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.9-1: the standalone p39 content pack is loaded through the production
 * {@link ContentPackLoader#loadDirectory(java.nio.file.Path)} path and every
 * declared feature is verified against the real registries (substances,
 * species structures, patterns, templates, channel reactions and routes).
 */
class P39ContentPackDataTest
{
    private static final List<String> PACK_SUBSTANCES = List.of(
            "p39_nitroethane", "p39_diethylamine", "p39_butanoic_acid",
            "p39_n_n_diethylbutanamide");
    private static final List<String> PACK_REACTIONS = List.of(
            "p39_nitroethane_hydrogenation", "p39_ethylamine_ethylation");
    private static final List<String> BUILTIN_SUBSTANCES = List.of(
            "water", "hydrogen", "ethylamine", "ethene", "nickel", "iron");

    private static Map<String, Boolean> ownedBuiltins;
    private static ContentPackLoadReport report;

    @BeforeAll
    static void loadPack()
    {
        ownedBuiltins = ContentPackTestSupport.ensureSubstances(
                BUILTIN_SUBSTANCES.toArray(String[]::new));
        ContentPackRegistry.reset();
        report = ContentPackLoader.loadDirectory(ContentPackTestSupport.p39Pack());
    }

    @AfterAll
    static void cleanup()
    {
        for (String id : PACK_REACTIONS) ReactionRegistry.remove(id);
        ContentPackRegistry.reset();
        for (String id : PACK_SUBSTANCES) SubstanceManager.remove(id);
        ContentPackTestSupport.release(ownedBuiltins);
    }

    private static SpeciesDescriptor descriptor(String id)
    {
        return DataSpeciesCatalog.fromRegistered().require(new SpeciesId(id));
    }

    private static MolecularGraph graph(String id)
    {
        return SpeciesGraphAdapter.fromSpecies(descriptor(id).graph()
                .orElseThrow(() -> new AssertionError(id + " has no structure")));
    }

    private static DataSpeciesCatalog catalog()
    {
        return DataSpeciesCatalog.fromRegistered();
    }

    // ------------------------------------------------------------- report --

    @Test
    void p39PackAppliesAllDeclaredContent()
    {
        assertTrue(report.success(), report.summary());
        assertFalse(report.hasErrors(), report.summary());
        assertEquals("dir_p39", report.packId());
        assertEquals(2, report.schemaVersion());
        assertEquals(4, report.loadedCount(ContentPackLoadReport.SUBSTANCES));
        assertEquals(2, report.loadedCount(ContentPackLoadReport.FUNCTIONAL_GROUPS));
        assertEquals(1, report.loadedCount(ContentPackLoadReport.REACTION_TEMPLATES));
        assertEquals(2, report.loadedCount(ContentPackLoadReport.REACTIONS));
        assertEquals(1, report.loadedCount(ContentPackLoadReport.ROUTES));
        assertEquals(PACK_SUBSTANCES, report.appliedSubstanceIds());
        assertEquals(PACK_REACTIONS, report.appliedReactionIds());
        assertFalse(report.truncated());
    }

    @Test
    void registryExposesPackOnlyContent()
    {
        assertEquals("dir_p39", ContentPackRegistry.packId());
        assertEquals(2, ContentPackRegistry.schemaVersion());
        assertEquals(Set.copyOf(PACK_SUBSTANCES), ContentPackRegistry.substanceIds());
        assertEquals(Set.copyOf(PACK_REACTIONS), ContentPackRegistry.reactionIds());
        assertEquals(Set.of("p39_secondary_amine", "p39_carboxylic_acid"),
                ContentPackRegistry.patterns().keySet());
        assertEquals(Set.of("p39_amide_condensation"), ContentPackRegistry.templates().keySet());
        assertEquals(Set.of("p39_diethylamine_route"), ContentPackRegistry.routes().keySet());
    }

    // --------------------------------------------------------- substances --

    @Test
    void packSubstancesAreRegisteredWithStructures()
    {
        for (String id : PACK_SUBSTANCES)
        {
            assertTrue(SubstanceManager.get(id).isPresent(), id + " is registered");
            assertTrue(SubstanceManager.extras(id).orElseThrow().hasStructure(),
                    id + " has an authored structure");
        }
        assertEquals("C4H11N", SubstanceManager.getOrThrow("p39_diethylamine").formula());
        assertEquals(73.14, SubstanceManager.getOrThrow("p39_diethylamine").molarMass(), 0.001);
    }

    @Test
    void speciesStructureIndexIsBuiltFromThePackStructures()
    {
        SpeciesStructureIndex index = SpeciesStructureIndex.of(catalog());
        assertTrue(index.size() >= PACK_SUBSTANCES.size(),
                "indexed " + index.size() + " structures: " + index.skipped() + " skipped");
        for (String id : PACK_SUBSTANCES)
        {
            assertEquals(id, index.find(graph(id)).orElseThrow().id().value(),
                    id + " maps back from its own structure");
        }
    }

    @Test
    void patternsMatchTheNewSubstances()
    {
        FunctionalGroupPattern amine = ContentPackRegistry.patterns().get("p39_secondary_amine");
        FunctionalGroupPattern acid = ContentPackRegistry.patterns().get("p39_carboxylic_acid");
        assertNotNull(amine);
        assertNotNull(acid);
        FunctionalGroupMatcher matcher = new FunctionalGroupMatcher();
        assertTrue(matcher.matches(graph("p39_diethylamine"), amine),
                "secondary amine pattern matches diethylamine");
        assertTrue(matcher.matches(graph("p39_butanoic_acid"), acid),
                "carboxylic acid pattern matches butanoic acid");
        assertFalse(matcher.matches(graph("p39_n_n_diethylbutanamide"), amine),
                "the amide nitrogen is not a secondary amine");
    }

    @Test
    void templateAppliesToTheNewSubstratesAndYieldsTheRegisteredAmide()
    {
        ReactionTemplate template = ContentPackRegistry.templates().get("p39_amide_condensation");
        assertNotNull(template);
        MolecularGraphTransformation transformation = new MolecularGraphTransformation(
                SpeciesStructureIndex.of(catalog()), new FunctionalGroupMatcher());
        TransformationRun run = transformation.apply(template, List.of(
                Reactant.of(descriptor("p39_diethylamine")),
                Reactant.of(descriptor("p39_butanoic_acid"))));
        assertTrue(run.applied(), () -> "template was rejected: " + run.violations());
        assertEquals(1, run.mainProducts().size());
        Product amide = run.mainProducts().get(0);
        assertTrue(amide.registered());
        assertEquals("p39_n_n_diethylbutanamide", amide.speciesId().orElseThrow().value());
        assertEquals(1, run.byproducts().size());
        assertEquals("water", run.byproducts().get(0).speciesId().orElseThrow().value());
    }

    // ----------------------------------------------------------- reactions --

    @Test
    void channelReactionParsesTwoIndependentChannels()
    {
        Reaction reaction = ReactionRegistry.get("p39_nitroethane_hydrogenation").orElseThrow();
        assertTrue(reaction.hasChannels());
        assertEquals(2, reaction.channels().size());
        assertEquals(List.of("catalytic", "iron_acid"),
                reaction.channels().stream().map(Reaction.Channel::id).toList());
        for (Reaction.Channel channel : reaction.channels())
        {
            assertNotNull(channel.kinetics(), channel.id() + " has ODE kinetics");
            assertEquals(2, channel.inputs().size());
            assertEquals(2, channel.outputs().size());
            assertTrue(channel.conditions().restrictsTemperature());
        }
        Reaction second = ReactionRegistry.get("p39_ethylamine_ethylation").orElseThrow();
        assertFalse(second.hasChannels());
        assertNotNull(second.kinetics());
        assertEquals("p39_diethylamine", second.outputs().get(0).id());
    }

    // -------------------------------------------------------------- routes --

    @Test
    void routeBrowserFindsTheDeclaredTwoStepRoute()
    {
        ContentPackRoute declared = ContentPackRegistry.routes().get("p39_diethylamine_route");
        assertNotNull(declared);
        assertEquals("p39_diethylamine", declared.target());
        assertEquals(List.of("p39_nitroethane_hydrogenation", "p39_ethylamine_ethylation"),
                declared.steps());

        List<Reaction> packReactions = ContentPackRegistry.reactionIds().stream()
                .map(id -> ReactionRegistry.get(id).orElseThrow())
                .toList();
        RouteBrowser browser = RouteBrowser.of(packReactions);
        RouteResult result = browser.routes(new RouteQuery(declared.target(), 4, 20,
                Set.copyOf(declared.rawMaterials()), RouteFilter.ANY));
        assertTrue(result.hasRoutes(), result.message());

        Route route = result.routes().stream()
                .filter(candidate -> candidate.steps().size() == declared.steps().size())
                .filter(candidate -> candidate.steps().stream()
                        .map(RouteStep::reactionId).toList().equals(declared.steps()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("declared route not found: "
                        + result.routes().stream().map(Route::summaryText).toList()));
        assertEquals(declared.target(), route.target());
        assertTrue(route.reachesTarget());
        assertEquals(Set.copyOf(declared.rawMaterials()), Set.copyOf(route.rawMaterials()));
        assertEquals(List.of("ethylamine"), route.intermediates());
        assertEquals(2, route.stepCount());
    }
}
