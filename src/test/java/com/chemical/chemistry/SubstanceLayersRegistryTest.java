package com.chemical.chemistry;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V14-03 bundled five-layer data: explicit C/O profiles, default generation for
 * the remaining elements, overrides and tolerant malformed-profile handling.
 */
class SubstanceLayersRegistryTest
{
    @TempDir
    Path directory;

    @BeforeEach
    void loadBundledData()
    {
        SubstanceLayersRegistry.reload();
    }

    @AfterEach
    void restoreBundledData()
    {
        SubstanceLayersRegistry.reload();
    }

    @Test
    void bundledFiveLayerDataLoadsForSixtyElements()
    {
        SubstanceLayersRegistry.LoadReport report = SubstanceLayersRegistry.reload();
        assertTrue(report.ok(), () -> "profile data errors: " + report.errors());
        assertEquals(60, report.elements());
        assertEquals(4, report.explicitSubstances());
        assertEquals(58, report.generatedSubstances());
        assertEquals(62, report.substances());
        assertEquals(62, SubstanceLayersRegistry.size());
        assertEquals(60, ElementRegistry.size());
        assertEquals(60, SubstanceLayersRegistry.byElement().size());
    }

    @Test
    void carbonKeepsGraphiteAndDiamondAsSeparateStructures()
    {
        List<SubstanceLayers.ElementalSubstance> carbon = SubstanceLayersRegistry.forElement("C");
        assertEquals(2, carbon.size());
        assertEquals(List.of("carbon_graphite", "carbon_diamond"),
                carbon.stream().map(SubstanceLayers.ElementalSubstance::id).toList());

        SubstanceLayers.ElementalSubstance graphite = carbon.get(0);
        SubstanceLayers.ElementalSubstance diamond = carbon.get(1);
        assertTrue(graphite.dataBacked());
        assertTrue(diamond.dataBacked());
        assertEquals("C", graphite.formula());
        assertEquals("C", diamond.formula());
        assertEquals("graphite", graphite.allotrope());
        assertEquals("diamond", diamond.allotrope());
        assertEquals(SubstanceLayers.StructureKind.CRYSTAL, graphite.structure().kind());
        assertEquals(SubstanceLayers.StructureKind.CRYSTAL, diamond.structure().kind());
        assertEquals("hexagonal", graphite.structure().crystalSystem());
        assertEquals("cubic", diamond.structure().crystalSystem());
        assertNotEquals(graphite.id(), diamond.id());
        assertNotEquals(graphite.structure(), diamond.structure());
        assertTrue(SubstanceLayersRegistry.find("element_c").isEmpty());
    }

    @Test
    void oxygenKeepsDioxygenAndOzoneAsSeparateSubstances()
    {
        List<SubstanceLayers.ElementalSubstance> oxygen = SubstanceLayersRegistry.forElement("O");
        assertEquals(2, oxygen.size());
        assertEquals(List.of("oxygen_dioxygen", "oxygen_ozone"),
                oxygen.stream().map(SubstanceLayers.ElementalSubstance::id).toList());

        SubstanceLayers.ElementalSubstance dioxygen = oxygen.get(0);
        SubstanceLayers.ElementalSubstance ozone = oxygen.get(1);
        assertEquals("O2", dioxygen.formula());
        assertEquals("O3", ozone.formula());
        assertNotEquals(dioxygen.formula(), ozone.formula());
        assertEquals(SubstanceLayers.StructureKind.MOLECULAR, dioxygen.structure().kind());
        assertEquals(2, dioxygen.structure().atoms().size());
        assertEquals(1, dioxygen.structure().bonds().size());
        assertEquals(2, dioxygen.structure().bonds().get(0).order());
        assertEquals(3, ozone.structure().atoms().size());
        assertEquals(2, ozone.structure().bonds().size());
        assertNotEquals(dioxygen.structure(), ozone.structure());
        assertTrue(SubstanceLayersRegistry.find("element_o").isEmpty());
    }

    @Test
    void explicitDataSuppressesTheGeneratedDefaultForThatElement()
    {
        assertTrue(SubstanceLayersRegistry.find("element_c").isEmpty());
        assertTrue(SubstanceLayersRegistry.find("element_o").isEmpty());
        assertTrue(SubstanceLayersRegistry.isGenerated("element_fe"));

        SubstanceLayers.ElementalSubstance iron = SubstanceLayersRegistry.find("element_fe").orElseThrow();
        assertEquals("Fe", iron.formula());
        assertEquals(SubstanceLayers.Origin.GENERATED, iron.origin());
        assertEquals(SubstanceLayers.EstimationStatus.UNKNOWN, iron.evidence().status());
        assertEquals(SubstanceLayers.StructureKind.UNKNOWN, iron.structure().kind());
        assertFalse(iron.structure().isKnown());
        assertTrue(iron.properties().isEmpty());
    }

    @Test
    void everyElementHasAtLeastOneElementalSubstance()
    {
        for (ElementRegistry.Element element : ElementRegistry.all())
        {
            List<SubstanceLayers.ElementalSubstance> substances =
                    SubstanceLayersRegistry.forElement(element.symbol());
            assertFalse(substances.isEmpty(), element.symbol() + " has no elemental substance");
            for (SubstanceLayers.ElementalSubstance substance : substances)
            {
                assertEquals(element.symbol(), substance.elementSymbol());
                assertFalse(substance.name().isBlank());
                assertFalse(substance.nameZh().isBlank());
                assertFalse(substance.formula().isBlank());
                assertNotNull(substance.structure());
                assertNotNull(substance.properties());
                assertNotNull(substance.evidence());
                assertNotNull(substance.origin());
            }
        }
        assertEquals(60, SubstanceLayersRegistry.byElement().size());
    }

    @Test
    void estimationStatusIsPerFactAndSupportsEstimatedValues()
    {
        SubstanceLayers.ElementalSubstance graphite = SubstanceLayersRegistry.find("carbon_graphite").orElseThrow();
        SubstanceLayers.Property density = graphite.properties().density().orElseThrow();
        assertEquals(SubstanceLayers.EstimationStatus.LITERATURE, density.evidence().status());
        assertEquals(2.267, density.value(), 1e-9);
        assertEquals("g/cm3", density.unit());
        SubstanceLayers.Property melting = graphite.properties().meltingPoint().orElseThrow();
        assertEquals(SubstanceLayers.EstimationStatus.ESTIMATED, melting.evidence().status());
        assertEquals(SubstanceLayers.EstimationStatus.LITERATURE, graphite.structure().evidence().status());
        assertEquals(SubstanceLayers.EstimationStatus.LITERATURE, graphite.evidence().status());

        SubstanceLayers.ElementalSubstance ozone = SubstanceLayersRegistry.find("oxygen_ozone").orElseThrow();
        assertTrue(ozone.properties().boilingPoint().isPresent());
        assertEquals(SubstanceLayers.EstimationStatus.LITERATURE,
                ozone.properties().boilingPoint().orElseThrow().evidence().status());
    }

    @Test
    void explicitProfileCanOverrideADefaultAndReloadRestoresIt()
    {
        String profile = """
                {"element":"Fe","substances":[{
                  "id":"iron_metal","formula":"Fe","name":"Iron","name_zh":"铁",
                  "allotrope":"alpha",
                  "structure":{"kind":"crystal","crystal_system":"body-centered cubic","atoms":["Fe"],
                    "status":"LITERATURE","source":"test"},
                  "properties":{"density":{"value":7.874,"unit":"g/cm3",
                    "status":"LITERATURE","source":"test"}},
                  "status":"LITERATURE","source":"test"}]}
                """;
        SubstanceLayersRegistry.LoadReport report = SubstanceLayersRegistry.applyProfile(profile, "test");
        assertTrue(report.ok(), () -> "override errors: " + report.errors());
        assertEquals(5, report.explicitSubstances());
        assertEquals(57, report.generatedSubstances());
        assertTrue(SubstanceLayersRegistry.find("element_fe").isEmpty());
        SubstanceLayers.ElementalSubstance iron = SubstanceLayersRegistry.find("iron_metal").orElseThrow();
        assertEquals(SubstanceLayers.Origin.DATA, iron.origin());
        assertEquals("alpha", iron.allotrope());
        assertEquals("body-centered cubic", iron.structure().crystalSystem());
        assertEquals(7.874, iron.properties().density().orElseThrow().value(), 1e-9);
        assertEquals(1, SubstanceLayersRegistry.forElement("Fe").size());

        SubstanceLayersRegistry.reload();
        assertTrue(SubstanceLayersRegistry.find("iron_metal").isEmpty());
        assertTrue(SubstanceLayersRegistry.find("element_fe").isPresent());
        assertEquals(58, SubstanceLayersRegistry.generatedCount());
        assertEquals(4, SubstanceLayersRegistry.explicitCount());
    }

    @Test
    void malformedProfileIsReportedAndLeavesTheCatalogUnchanged()
    {
        int before = SubstanceLayersRegistry.size();
        SubstanceLayersRegistry.LoadReport report = SubstanceLayersRegistry.applyProfile(
                "{\"element\":\"Fe\",\"substances\":[{\"id\":\"iron_bad\",\"formula\":\"Fe\"}]}",
                "bad");
        assertFalse(report.ok());
        assertTrue(report.errors().stream().anyMatch(error -> error.contains("name")),
                () -> "errors: " + report.errors());
        assertEquals(before, SubstanceLayersRegistry.size());
        assertTrue(SubstanceLayersRegistry.find("element_fe").isPresent());
        assertTrue(SubstanceLayersRegistry.find("iron_bad").isEmpty());
        assertFalse(SubstanceLayersRegistry.isGenerated("iron_bad"));
    }

    @Test
    void unknownElementAndConflictingIdAreRejected()
    {
        SubstanceLayersRegistry.LoadReport unknown = SubstanceLayersRegistry.applyProfile(
                "{\"element\":\"Zz\",\"substances\":[]}", "unknown-element");
        assertFalse(unknown.ok());
        assertTrue(unknown.errors().stream().anyMatch(error -> error.contains("unknown element 'Zz'")),
                () -> "errors: " + unknown.errors());

        String conflicting = """
                {"element":"Fe","substances":[{
                  "id":"element_cu","formula":"Fe","name":"Iron","name_zh":"铁",
                  "structure":{"kind":"crystal","crystal_system":"cubic","atoms":["Fe"],
                    "status":"LITERATURE","source":"test"},
                  "properties":{},
                  "status":"LITERATURE","source":"test"}]}
                """;
        SubstanceLayersRegistry.LoadReport conflict = SubstanceLayersRegistry.applyProfile(conflicting, "conflict");
        assertFalse(conflict.ok());
        assertTrue(conflict.errors().stream().anyMatch(error -> error.contains("already belongs to element Cu")),
                () -> "errors: " + conflict.errors());
        assertTrue(SubstanceLayersRegistry.find("element_fe").isPresent());
        assertEquals("Cu", SubstanceLayersRegistry.find("element_cu").orElseThrow().elementSymbol());
    }

    @Test
    void loadDirectoryLoadsCustomElementsAndProfiles() throws IOException
    {
        Files.writeString(directory.resolve("C.json"), """
                {"atomic_number":6,"symbol":"C","name":"Carbon","name_zh":"碳",
                 "category":"nonmetal","period":2,"group":14}
                """);
        Files.writeString(directory.resolve("Fe.json"), """
                {"atomic_number":26,"symbol":"Fe","name":"Iron","name_zh":"铁",
                 "category":"transition_metal","period":4,"group":8}
                """);
        Path profiles = Files.createDirectories(directory.resolve("profiles"));
        Files.writeString(profiles.resolve("carbon.json"), """
                {"element":"C","substances":[{
                  "id":"carbon_graphite","formula":"C","name":"Graphite","name_zh":"石墨",
                  "structure":{"kind":"crystal","crystal_system":"hexagonal","atoms":["C"],
                    "status":"LITERATURE","source":"test"},
                  "properties":{},"status":"LITERATURE","source":"test"}]}
                """);

        SubstanceLayersRegistry.LoadReport report = SubstanceLayersRegistry.loadDirectory(directory);
        assertTrue(report.ok(), () -> "loader errors: " + report.errors());
        assertEquals(2, report.elements());
        assertEquals(1, report.explicitSubstances());
        assertEquals(1, report.generatedSubstances());
        assertEquals(2, report.substances());
        assertTrue(SubstanceLayersRegistry.find("element_c").isEmpty());
        assertEquals(1, SubstanceLayersRegistry.forElement("C").size());
        assertTrue(SubstanceLayersRegistry.isGenerated("element_fe"));
    }
}
