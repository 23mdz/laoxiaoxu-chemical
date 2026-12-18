package com.chemical.chemistry.template;

import com.chemical.core.species.impl.ConservationValidator.Kind;
import com.chemical.core.species.impl.ConservationValidator.Report;
import com.chemical.chemistry.template.ReactionFamilyTemplate.Amount;
import com.chemical.reaction.generator.ProposalEngine;
import com.chemical.reaction.generator.ProposalEngine.TemplateCandidate;
import com.chemical.reaction.generator.ProposalReport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V3.1/V15 acceptance: the forty bundled template files, the classpath
 * {@link ReactionTemplateRegistry}, the conservation gate over the real
 * substance data, the dual-axis proposal candidates and the data pack
 * extension path.
 */
class ReactionTemplateRegistryTest
{
    private static final ReactionTemplateRegistry.SpeciesLookup SPECIES =
            TemplateTestData.speciesLookup();

    @BeforeEach
    void resetRegistry()
    {
        assertEquals(40, ReactionTemplateRegistry.reload());
    }

    @AfterEach
    void restoreBundledSet()
    {
        ReactionTemplateRegistry.reload();
    }

    @Test
    void fortyBundledFilesCoverEveryFamily()
    {
        assertEquals(40, ReactionTemplateRegistry.all().size(), "V15 ships forty templates");
        List<Path> files = TemplateTestData.templateFiles().stream()
                .filter(path -> !path.getFileName().toString().equals("index.json")).toList();
        assertEquals(40, files.size(), "V15 ships forty template files");

        List<String> fileNames = files.stream().map(path -> path.getFileName().toString()).toList();
        List<String> expectedFamilies = ReactionFamilyTemplate.Family.tokens().stream()
                .map(token -> token + ".json").sorted().toList();
        assertTrue(fileNames.containsAll(expectedFamilies), "one base bundled file per family token");

        List<ReactionFamilyTemplate> templates = ReactionTemplateRegistry.all();
        List<String> ids = templates.stream().map(ReactionFamilyTemplate::id).toList();
        assertEquals(ids.stream().sorted().toList(), ids, "all() must be sorted by id");

        Set<String> families = new TreeSet<>();
        for (ReactionFamilyTemplate template : templates)
        {
            families.add(template.family().token());
            assertEquals(ReactionFamilyTemplate.SCHEMA_VERSION, template.schema(), template.id());
            assertEquals(ReactionFamilyTemplate.CONFIDENCE_ESTIMATED, template.confidence(), template.id());
            assertEquals(ReactionFamilyTemplate.SOURCE_GROUP_CONTRIBUTION, template.source(), template.id());
            assertFalse(template.nameEn().isBlank(), template.id());
            assertFalse(template.nameZh().isBlank(), template.id());
            assertFalse(template.reactants().isEmpty(), template.id());
            assertFalse(template.products().isEmpty(), template.id());
            assertTrue(Double.isFinite(template.estimatedDeltaGKjPerMol()), template.id());
            assertTrue(template.notes().startsWith("Game estimate"),
                    template.id() + " notes must open with the game-estimate disclaimer: " + template.notes());
            for (Amount amount : template.reactants())
                assertTrue(amount.coefficient() > 0.0, template.id() + " reactant " + amount.id());
            for (Amount amount : template.products())
                assertTrue(amount.coefficient() > 0.0, template.id() + " product " + amount.id());
        }
        assertEquals(new TreeSet<>(ReactionFamilyTemplate.Family.tokens()), families,
                "the bundled set must cover every authored family");

        assertEquals(40, ReactionTemplateRegistry.loadBuiltin());
        assertTrue(ReactionTemplateRegistry.find("tpl_esterification").isPresent());
        assertTrue(ReactionTemplateRegistry.find("  TPL-Esterification ").isPresent(),
                "find() must accept a case/space-insensitive id");
        assertTrue(ReactionTemplateRegistry.find("tpl_missing").isEmpty());
        assertTrue(ReactionTemplateRegistry.find(null).isEmpty());
        assertTrue(ReactionTemplateRegistry.producing("ethyl_acetate").stream()
                .anyMatch(template -> template.id().equals("tpl_esterification")));
        assertTrue(ReactionTemplateRegistry.producing("no_such_substance").isEmpty());
    }

    @Test
    void everyBundledTemplateIsConservedAgainstTheShippedSubstanceData()
    {
        assertEquals(40, ReactionTemplateRegistry.loadBuiltin(SPECIES),
                "the validating classpath load must accept the shipped forty");

        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            Report report = ReactionTemplateRegistry.validateConservation(template, SPECIES);
            assertTrue(report.conserved(), template.id() + ": " + report.summary());
            for (Amount amount : template.reactants())
                assertTrue(SPECIES.find(amount.id()).isPresent(),
                        template.id() + " reactant '" + amount.id() + "' must exist in the shipped data");
            for (Amount amount : template.products())
                assertTrue(SPECIES.find(amount.id()).isPresent(),
                        template.id() + " product '" + amount.id() + "' must exist in the shipped data");
            assertTrue(template.estimatedDeltaGText().contains("ESTIMATED"), template.id());
            assertTrue(template.estimatedDeltaGText().contains("not literature"), template.id());
        }
    }

    @Test
    void unresolvedSpeciesAreReportedNotFabricated()
    {
        ReactionFamilyTemplate template = ReactionTemplateRegistry.find("tpl_esterification").orElseThrow();
        Report report = ReactionTemplateRegistry.validateConservation(template, speciesId -> Optional.empty());
        assertFalse(report.conserved());
        assertTrue(report.has(Kind.UNKNOWN_SPECIES), report.summary());
    }

    @Test
    void everyTemplateHasAtLeastOneNonUnknownCandidate()
    {
        ProposalEngine engine = ProposalEngine.load();
        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            String product = template.products().get(0).id();
            List<TemplateCandidate> candidates = engine.templateCandidates(product);
            assertFalse(candidates.isEmpty(), "no candidate for template " + template.id());
            TemplateCandidate match = candidates.stream()
                    .filter(candidate -> candidate.id().equals(template.id()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError(
                            "template " + template.id() + " missing from candidates for " + product));
            assertEquals(ReactionFamilyTemplate.CONFIDENCE_ESTIMATED, match.confidence());
            assertEquals(ReactionFamilyTemplate.CONFIDENCE_ESTIMATED, match.feasibility(),
                    "ESTIMATED confidence must not be rendered as UNKNOWN");
            TemplateConditions.Evidence expectedEvidence = TemplateEvidence.classify(template);
            assertEquals(expectedEvidence.token(), match.scientificConfidence(),
                    "the scientific axis must be the four-class evidence of " + template.id());
            assertFalse(expectedEvidence == TemplateConditions.Evidence.UNKNOWN,
                    "every shipped template has non-UNKNOWN evidence: " + template.id());
            assertFalse(match.verified(), "a template candidate is never verified");
            assertFalse(match.executable(),
                    "without an evaluated environment a candidate must not be executable");
            assertEquals(TemplateConditions.find(match.id()).isPresent()
                            ? TemplateConditions.Execution.CONDITIONAL.token()
                            : TemplateConditions.Execution.UNKNOWN.token(),
                    match.executionState(), match.id());

            List<String> lines = ProposalReport.lines(product, List.of(), candidates, List.of(), null);
            String line = lines.stream().filter(candidateLine -> candidateLine.contains(match.id()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("candidate line missing for " + match.id()));
            assertTrue(line.contains("confidence=ESTIMATED"), line);
            assertTrue(line.contains("verified=false"), line);
            assertTrue(line.contains("feasibility=ESTIMATED"), line);
            assertTrue(line.contains("evidence=" + expectedEvidence.token()), line);
            assertTrue(line.contains("execution=" + match.executionState()), line);
            assertTrue(line.contains("executable=false"), line);
            assertTrue(line.contains("ESTIMATED ΔG="), line);
            assertTrue(line.contains(ProposalReport.TEMPLATE_ESTIMATE_NOTE), line);
            assertFalse(line.contains("feasibility=UNKNOWN"), line);
        }
    }

    @Test
    void targetWithoutATemplateIsReportedUnknown()
    {
        ProposalEngine engine = ProposalEngine.load();
        assertTrue(engine.templateCandidates("no_such_substance").isEmpty());
        assertTrue(engine.templateCandidates(null).isEmpty());

        List<String> lines = ProposalReport.lines("no_such_substance", List.of(),
                engine.templateCandidates("no_such_substance"), List.of(), null);
        String all = String.join("\n", lines);
        assertTrue(all.contains("reaction-family template candidates for no_such_substance: 0"), all);
        assertTrue(all.contains("UNKNOWN"), all);
        assertTrue(all.contains("no reaction-family template lists no_such_substance as a product"), all);
        assertFalse(all.contains("feasibility=ESTIMATED"), all);
    }

    @Test
    void malformedTemplateDocumentsAreRejected()
    {
        String valid = templateJson("tpl_field_probe", "oxidation");
        int baseline = ReactionTemplateRegistry.all().size();

        List<String> documents = new ArrayList<>();
        documents.add("not json");
        documents.add("{}");
        documents.add(templateJson("tpl_bad_family", "alchemy"));
        documents.add(valid.replace("\"confidence\":\"ESTIMATED\"", "\"confidence\":\"VERIFIED\""));
        documents.add(valid.replace("\"source\":\"group-contribution\"", "\"source\":\"literature\""));
        documents.add(valid.replace("\"coefficient\":1", "\"coefficient\":0"));
        documents.add(valid.substring(0, valid.lastIndexOf('}')) + ",\"extra\":1}");
        documents.add("{\"schema\":1,\"templates\":["
                + templateJson("tpl_dup", "oxidation") + ","
                + templateJson("tpl_dup", "reduction") + "]}");
        documents.add("{\"schema\":2,\"id\":\"tpl_bad_schema\",\"name_en\":\"Bad\",\"name_zh\":\"坏\","
                + "\"family\":\"oxidation\","
                + "\"reactants\":[{\"id\":\"water\",\"coefficient\":1}],"
                + "\"products\":[{\"id\":\"water\",\"coefficient\":1}],"
                + "\"estimated_delta_g_kj_per_mol\":-1.0,\"confidence\":\"ESTIMATED\","
                + "\"source\":\"group-contribution\",\"notes\":\"Game estimate, not literature.\"}");
        documents.add(valid.replace("\"reactants\":[{\"id\":\"water\",\"coefficient\":1}]",
                "\"reactants\":[{\"id\":\"water\",\"coefficient\":1},{\"id\":\"water\",\"coefficient\":1}]"));

        for (String document : documents)
            assertThrows(IllegalArgumentException.class,
                    () -> ReactionTemplateRegistry.loadJson(document, "bad test document"),
                    "document must be rejected: " + document);
        assertEquals(baseline, ReactionTemplateRegistry.all().size(),
                "a rejected document must not be merged into the table");
    }

    @Test
    void unbalancedTemplateIsRejectedByTheConservationGate()
    {
        String unbalanced = "{\"schema\":1,\"id\":\"tpl_bad_balance\",\"name_en\":\"Bad Balance\","
                + "\"name_zh\":\"坏配平\",\"family\":\"esterification\","
                + "\"reactants\":[{\"id\":\"acetic_acid\",\"coefficient\":1},"
                + "{\"id\":\"ethanol\",\"coefficient\":1}],"
                + "\"products\":[{\"id\":\"ethyl_acetate\",\"coefficient\":1}],"
                + "\"estimated_delta_g_kj_per_mol\":-4.2,\"confidence\":\"ESTIMATED\","
                + "\"source\":\"group-contribution\",\"notes\":\"Game estimate, not literature.\"}";

        // Structurally valid, so the field-only load accepts it and the failure
        // shows up in the conservation report ...
        assertEquals(1, ReactionTemplateRegistry.loadJson(unbalanced, "structurally valid"));
        ReactionFamilyTemplate template = ReactionTemplateRegistry.find("tpl_bad_balance").orElseThrow();
        Report report = ReactionTemplateRegistry.validateConservation(template, SPECIES);
        assertFalse(report.conserved());
        assertTrue(report.has(Kind.ELEMENT) || report.has(Kind.MASS), report.summary());

        // ... and the validating pack path rejects it atomically.
        int before = ReactionTemplateRegistry.all().size();
        String pack = unbalanced.replace("tpl_bad_balance", "tpl_bad_balance_pack");
        assertThrows(IllegalArgumentException.class,
                () -> ReactionTemplateRegistry.loadJson(pack, "bad test pack", SPECIES));
        assertEquals(before, ReactionTemplateRegistry.all().size(),
                "a pack template that fails the conservation gate must not be merged");
        assertTrue(ReactionTemplateRegistry.find("tpl_bad_balance_pack").isEmpty());
    }

    @Test
    void dataPackDocumentIsAddedAndReloadRestoresTheBuiltinSet()
    {
        String pack = "{\"schema\":1,\"id\":\"tpl_pack_neutralization\","
                + "\"name_en\":\"Pack Neutralization\",\"name_zh\":\"数据包中和\","
                + "\"family\":\"neutralization\","
                + "\"reactants\":[{\"id\":\"hydrochloric_acid\",\"coefficient\":1},"
                + "{\"id\":\"sodium_hydroxide\",\"coefficient\":1}],"
                + "\"products\":[{\"id\":\"sodium_chloride\",\"coefficient\":1},"
                + "{\"id\":\"water\",\"coefficient\":1}],"
                + "\"estimated_delta_g_kj_per_mol\":-50.0,\"confidence\":\"ESTIMATED\","
                + "\"source\":\"group-contribution\",\"notes\":\"Game estimate, not literature.\"}";

        assertEquals(1, ReactionTemplateRegistry.loadJson(pack, "test data pack", SPECIES));
        assertEquals(41, ReactionTemplateRegistry.all().size());
        assertTrue(ReactionTemplateRegistry.find("tpl_pack_neutralization").isPresent());

        ProposalEngine engine = ProposalEngine.load();
        List<TemplateCandidate> candidates = engine.templateCandidates("water");
        assertTrue(candidates.stream().anyMatch(candidate -> candidate.id().equals("tpl_pack_neutralization")),
                "the pack template must be visible to the proposal engine");
        assertTrue(String.join("\n",
                        ProposalReport.lines("water", List.of(), candidates, List.of(), null))
                        .contains("tpl_pack_neutralization"));

        assertEquals(40, ReactionTemplateRegistry.reload(), "reload() must restore the bundled forty");
        assertTrue(ReactionTemplateRegistry.find("tpl_pack_neutralization").isEmpty());
    }

    private static String templateJson(String id, String family)
    {
        return "{\"schema\":1,\"id\":\"" + id + "\",\"name_en\":\"Probe\",\"name_zh\":\"探针\","
                + "\"family\":\"" + family + "\","
                + "\"reactants\":[{\"id\":\"water\",\"coefficient\":1}],"
                + "\"products\":[{\"id\":\"water\",\"coefficient\":1}],"
                + "\"estimated_delta_g_kj_per_mol\":-1.0,"
                + "\"confidence\":\"ESTIMATED\",\"source\":\"group-contribution\","
                + "\"notes\":\"Game estimate, not literature thermochemistry.\"}";
    }
}
