package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.CombustionHeatEstimator.Audit;
import com.chemical.chemistry.CombustionHeatEstimator.AuditStatus;
import com.chemical.chemistry.CombustionHeatEstimator.Estimate;
import com.chemical.chemistry.CombustionHeatEstimator.Method;
import com.chemical.chemistry.hazard.Confidence;
import com.chemical.chemistry.hazard.ToxicClass;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.core.species.impl.SpeciesExtras;
import com.chemical.item.IncidentReport;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V7.1 combustion-heat estimator: the 20-substance literature audit, the
 * formula/structure tiers, the ±30% LEGACY/UNKNOWN gate and the integration
 * with {@link ExplosiveGroups}, {@link Safety} and the incident report.
 *
 * <p>The audit reads the shipped {@code builtin.json} from the classpath, so it
 * exercises the same formula, structure and functional-group data the game
 * loads. The reference values are rounded standard combustion enthalpies
 * (NIST/CRC typical values) for 20 substances; the gate is ±30%.</p>
 */
class CombustionHeatEstimatorTest
{
    private static final String ESTIMATED_GAS = "v71_estimator_propane";
    private static final String LITERATURE_GAS = "v71_literature_methane";
    private static final String OXYGEN_GAS = "v71_non_combustible_oxygen";

    /** Rounded literature standard combustion enthalpies, kJ/mol (positive). */
    private static final Map<String, Double> LITERATURE = new LinkedHashMap<>();

    static
    {
        LITERATURE.put("hydrogen", 286.0);
        LITERATURE.put("methane", 890.3);
        LITERATURE.put("ethane", 1560.8);
        LITERATURE.put("propane", 2221.5);
        LITERATURE.put("butane", 2878.0);
        LITERATURE.put("pentane", 3509.0);
        LITERATURE.put("octane", 5471.0);
        LITERATURE.put("ethene", 1411.0);
        LITERATURE.put("ethyne", 1300.0);
        LITERATURE.put("methanol", 726.0);
        LITERATURE.put("ethanol", 1366.8);
        LITERATURE.put("acetic_acid", 874.5);
        LITERATURE.put("acetone", 1790.4);
        LITERATURE.put("benzene", 3267.6);
        LITERATURE.put("toluene", 3910.3);
        LITERATURE.put("xylene", 4552.0);
        LITERATURE.put("phenol", 3053.0);
        LITERATURE.put("glucose", 2808.0);
        LITERATURE.put("sucrose", 5640.0);
        LITERATURE.put("oxalic_acid", 251.0);
    }

    private static final Map<String, JsonObject> BUILTIN = new LinkedHashMap<>();

    @BeforeAll
    static void loadBuiltinData() throws Exception
    {
        try (InputStream in = CombustionHeatEstimatorTest.class.getResourceAsStream(
                "/data/chemical/substances/builtin.json"))
        {
            assertNotNull(in, "builtin.json must be on the test classpath");
            JsonElement root = JsonParser.parseString(
                    new String(in.readAllBytes(), StandardCharsets.UTF_8));
            com.google.gson.JsonArray entries = root.isJsonArray()
                    ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("substances");
            for (JsonElement element : entries)
            {
                JsonObject object = element.getAsJsonObject();
                BUILTIN.put(object.get("id").getAsString(), object);
            }
        }
        registerGas(ESTIMATED_GAS, "C3H8", 44.10);
        registerGas(LITERATURE_GAS, "CH4", 16.04);
        registerGas(OXYGEN_GAS, "O2", 32.00);
        ExplosiveGroups.register(new ExplosiveGroups.Group(LITERATURE_GAS, 999.0,
                999.0 / ExplosiveGroups.TNT_KJ_PER_KG, "v71 test fixture", "LITERATURE"));
    }

    @AfterAll
    static void removeFixtureGases()
    {
        SubstanceManager.remove(ESTIMATED_GAS);
        SubstanceManager.remove(LITERATURE_GAS);
        SubstanceManager.remove(OXYGEN_GAS);
    }

    private static void registerGas(String id, String formula, double molarMass)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, SubstanceState.GAS,
                0xFFFFFFFF, 0.001, molarMass, -200.0, -100.0, Set.of()));
    }

    private static JsonObject entry(String id)
    {
        JsonObject object = BUILTIN.get(id);
        assertNotNull(object, "builtin entry " + id);
        return object;
    }

    private static Substance substance(String id)
    {
        return SubstanceManager.parseSubstance(entry(id));
    }

    private static SpeciesExtras extras(String id)
    {
        JsonObject object = entry(id);
        return DataSpeciesCatalog.parseExtras(object, object.get("formula").getAsString());
    }

    private static Estimate compositionEstimate(String id)
    {
        return CombustionHeatEstimator.estimateComposition(substance(id), extras(id));
    }

    // ------------------------------------------------------- 20-row audit ----

    @Test
    void twentyLiteratureAnchorsStayWithinThirtyPercent()
    {
        List<String> failed = new ArrayList<>();
        List<String> passed = new ArrayList<>();
        for (Map.Entry<String, Double> reference : LITERATURE.entrySet())
        {
            String id = reference.getKey();
            double literature = reference.getValue();
            Estimate estimate = compositionEstimate(id);
            assertTrue(estimate.known(), id + " must produce an estimate: " + estimate.summary());
            Audit audit = CombustionHeatEstimator.audit(id, estimate.deltaHcKjPerMol(), literature);
            System.out.printf(Locale.ROOT, "V71-AUDIT %-16s formula=%-14s literature=%8.1f "
                            + "estimate=%8.1f deviation=%+7.1f%% method=%-18s groups=%-24s status=%s%n",
                    id, entry(id).get("formula").getAsString(), literature,
                    estimate.deltaHcKjPerMol(), audit.relativeDeviation() * 100.0,
                    estimate.method().key(), estimate.groups().toString(), audit.status().label());
            if (audit.passed()) passed.add(id);
            else failed.add(id);
        }
        assertEquals(19, passed.size(),
                "19 of 20 anchors must pass; failures=" + failed);
        assertEquals(List.of("oxalic_acid"), failed,
                "only the highly oxygenated oxalic acid misses the ±30% window");
    }

    @Test
    void auditLabelsOutOfToleranceAndBadInputAsLegacyOrUnknown()
    {
        Audit outOfWindow = CombustionHeatEstimator.audit("oxalic_acid", 388.8, 251.0);
        assertEquals(AuditStatus.LEGACY_OR_UNKNOWN, outOfWindow.status());
        assertEquals("LEGACY/UNKNOWN", outOfWindow.status().label());
        assertTrue(outOfWindow.relativeDeviation() > CombustionHeatEstimator.AUDIT_TOLERANCE);

        Audit inWindow = CombustionHeatEstimator.audit("benzene", 3266.4, 3267.6);
        assertEquals(AuditStatus.PASS, inWindow.status());
        assertTrue(inWindow.passed());

        assertEquals(AuditStatus.LEGACY_OR_UNKNOWN,
                CombustionHeatEstimator.audit("bad", 0.0, 100.0).status());
        assertEquals(AuditStatus.LEGACY_OR_UNKNOWN,
                CombustionHeatEstimator.audit("bad", Double.NaN, 100.0).status());
    }

    // ----------------------------------------------------- estimator tiers ----

    @Test
    void formulaTierProducesAnEstimateWithoutStructure()
    {
        Estimate estimate = compositionEstimate("propane");
        assertTrue(estimate.known());
        assertEquals(Confidence.ESTIMATED, estimate.confidence());
        assertEquals(CombustionHeatEstimator.ESTIMATED, estimate.label());
        assertEquals(Method.ELEMENT_FORMULA, estimate.method());
        assertTrue(estimate.tntKgPerMol() > 0.0);
        assertEquals(2147.7, estimate.deltaHcKjPerMol(), 0.2);
    }

    @Test
    void structureTierAppliesGroupCorrections()
    {
        Estimate benzene = compositionEstimate("benzene");
        assertEquals(Method.GROUP_CONTRIBUTION, benzene.method());
        assertTrue(benzene.groups().contains("AROMATIC"), benzene.groups().toString());
        assertEquals(3266.4, benzene.deltaHcKjPerMol(), 0.2);

        Estimate acetic = compositionEstimate("acetic_acid");
        assertTrue(acetic.groups().contains("CARBOXYL"), acetic.groups().toString());
        assertEquals(890.6, acetic.deltaHcKjPerMol(), 0.2);
    }

    @Test
    void noFormulaReturnsUnknownInsteadOfGuessing()
    {
        Substance unformulated = new Substance("v71_no_formula", "", "No formula", "No formula",
                SubstanceState.GAS, 0, 0.001, 16.0, -200.0, -100.0, Set.of());
        Estimate estimate = CombustionHeatEstimator.estimateComposition(unformulated,
                SpeciesExtras.EMPTY);
        assertFalse(estimate.known());
        assertEquals(Confidence.UNKNOWN, estimate.confidence());
        assertEquals(CombustionHeatEstimator.UNKNOWN, estimate.label());
        assertTrue(Double.isNaN(estimate.deltaHcKjPerMol()));
        assertEquals(0.0, estimate.tntKgPerMol());
        assertTrue(estimate.reason().contains("no formula"), estimate.reason());
    }

    @Test
    void unsupportedElementsAndIonsReturnUnknown()
    {
        Substance salt = new Substance("v71_salt", "NaCl", "Salt", "Salt",
                SubstanceState.SOLID, 0, 2.16, 58.44, 801.0, 1465.0, Set.of());
        Estimate saltEstimate = CombustionHeatEstimator.estimateComposition(salt, SpeciesExtras.EMPTY);
        assertFalse(saltEstimate.known());
        assertTrue(saltEstimate.reason().contains("unsupported element"), saltEstimate.reason());

        Substance ion = new Substance("v71_ion", "C2H3O2", "Acetate", "Acetate",
                SubstanceState.LIQUID, 0, 1.0, 59.04, 0.0, 100.0, Set.of("ion"));
        Estimate ionEstimate = CombustionHeatEstimator.estimateComposition(ion, SpeciesExtras.EMPTY);
        assertFalse(ionEstimate.known());
        assertTrue(ionEstimate.reason().contains("ionic"), ionEstimate.reason());
    }

    @Test
    void alreadyOxidisedCompositionsAreNotCombustible()
    {
        Estimate carbonDioxide = CombustionHeatEstimator.estimateComposition(
                new Substance("v71_co2", "CO2", "CO2", "CO2", SubstanceState.GAS,
                        0, 0.001, 44.01, -78.0, -56.0, Set.of()), SpeciesExtras.EMPTY);
        assertFalse(carbonDioxide.known());
        assertTrue(carbonDioxide.reason().contains("no oxidisable fuel"), carbonDioxide.reason());

        Estimate water = CombustionHeatEstimator.estimateComposition(
                new Substance("v71_water", "H2O", "Water", "Water", SubstanceState.LIQUID,
                        0, 1.0, 18.02, 0.0, 100.0, Set.of()), SpeciesExtras.EMPTY);
        assertFalse(water.known());

        assertTrue(CombustionHeatEstimator.isCombustible(substance("propane")));
        assertFalse(CombustionHeatEstimator.isCombustible(substance("oxygen")));
        assertFalse(CombustionHeatEstimator.isCombustible(substance("carbon_dioxide")));
        assertFalse(CombustionHeatEstimator.isCombustible(substance("water")));
    }

    // ------------------------------------------------------ ExplosiveGroups ----

    @Test
    void newGasWithoutLiteratureGetsPositiveEquivalent()
    {
        ExplosiveGroups.Resolved resolved = ExplosiveGroups.resolve(ESTIMATED_GAS);
        assertTrue(resolved.known());
        assertTrue(resolved.estimated());
        assertEquals(ExplosiveGroups.PROVENANCE_ESTIMATED, resolved.provenance());
        assertEquals(CombustionHeatEstimator.ESTIMATED, resolved.source());
        assertTrue(resolved.tntKgPerMol() > 0.0);
        Estimate estimate = CombustionHeatEstimator.estimate(
                SubstanceManager.getOrThrow(ESTIMATED_GAS));
        assertEquals(estimate.tntKgPerMol(), resolved.tntKgPerMol(), 1e-12);
    }

    @Test
    void literatureTableWinsOverTheEstimator()
    {
        ExplosiveGroups.Resolved resolved = ExplosiveGroups.resolve(LITERATURE_GAS);
        assertTrue(resolved.literature());
        assertFalse(resolved.estimated());
        assertEquals(999.0, resolved.deltaHcKjPerMol(), 1e-9);
        assertEquals(999.0 / ExplosiveGroups.TNT_KJ_PER_KG, resolved.tntKgPerMol(), 1e-12);
        // The composition estimate for CH4 is about 877 kJ/mol, so a leak of that
        // value would prove the estimator overrode the authored table.
        Estimate estimate = CombustionHeatEstimator.estimateComposition(
                SubstanceManager.getOrThrow(LITERATURE_GAS), SpeciesExtras.EMPTY);
        assertTrue(estimate.deltaHcKjPerMol() < 900.0);
    }

    @Test
    void unknownAndNonCombustibleGasesHaveNoEquivalent()
    {
        ExplosiveGroups.Resolved unknown = ExplosiveGroups.resolve("v71_absent_gas");
        assertFalse(unknown.known());
        assertEquals(ExplosiveGroups.PROVENANCE_UNKNOWN, unknown.provenance());
        assertEquals(0.0, unknown.tntKgPerMol());

        ExplosiveGroups.Resolved oxygen = ExplosiveGroups.resolve(OXYGEN_GAS);
        assertFalse(oxygen.known());
        assertEquals(ExplosiveGroups.PROVENANCE_UNKNOWN, oxygen.provenance());

        SimpleChemicalContainer container = new SimpleChemicalContainer(30000);
        container.insert(OXYGEN_GAS, 5.0);
        assertEquals(0.0, Safety.flammableGasKg(container));
        assertEquals(0.0, Safety.flammableGasEquivalent(container).kg());
    }

    // ----------------------------------------------------------- Safety ----

    @Test
    void safetyLabelsAnEstimateBackedGas()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(30000);
        container.insert(ESTIMATED_GAS, 0.441); // 0.01 mol
        Safety.GasEquivalent equivalent = Safety.flammableGasEquivalent(container);
        assertTrue(equivalent.kg() > 0.0);
        assertEquals(CombustionHeatEstimator.ESTIMATED, equivalent.source());
        assertEquals(1, equivalent.estimatedGases());
        assertEquals(0, equivalent.literatureGases());
        assertEquals(equivalent.kg(), Safety.flammableGasKg(container), 1e-12);
    }

    @Test
    void safetyLabelsLiteratureAndMixedGases()
    {
        SimpleChemicalContainer literature = new SimpleChemicalContainer(30000);
        literature.insert(LITERATURE_GAS, 0.1604); // 0.01 mol
        Safety.GasEquivalent onlyLiterature = Safety.flammableGasEquivalent(literature);
        assertEquals(ExplosiveGroups.PROVENANCE_LITERATURE, onlyLiterature.source());
        assertTrue(onlyLiterature.kg() > 0.0);

        SimpleChemicalContainer mixed = new SimpleChemicalContainer(30000);
        mixed.insert(LITERATURE_GAS, 0.1604);
        mixed.insert(ESTIMATED_GAS, 0.441);
        Safety.GasEquivalent both = Safety.flammableGasEquivalent(mixed);
        assertEquals(Safety.MIXED, both.source());
        assertEquals(1, both.literatureGases());
        assertEquals(1, both.estimatedGases());
        assertEquals(onlyLiterature.kg() + 0.01 * ExplosiveGroups.resolve(ESTIMATED_GAS).tntKgPerMol(),
                both.kg(), 1e-12);
    }

    // -------------------------------------------------- incident report ----

    @Test
    void incidentReportRoundTripsTheCombustionSource()
    {
        IncidentReport report = new IncidentReport(42L, 1.0, 2.0, 3.0, 500.0, -1,
                "beaker", 25.0, "propane", 300.0, "ignition", ToxicClass.UNKNOWN,
                ExplosiveGroups.PROVENANCE_ESTIMATED, List.of());
        CompoundTag tag = report.writeTo(new CompoundTag());
        assertEquals(ExplosiveGroups.PROVENANCE_ESTIMATED,
                tag.getCompound(IncidentReport.NBT_KEY).getString(IncidentReport.COMBUSTION_SOURCE_KEY));

        IncidentReport read = IncidentReport.read(tag);
        assertNotNull(read);
        assertEquals(ExplosiveGroups.PROVENANCE_ESTIMATED, read.combustionSource());
        assertTrue(String.join("\n", read.summaryLines())
                .contains("combustion data: ESTIMATED"), read.summaryLines().toString());

        IncidentReport legacy = new IncidentReport(0L, 0.0, 0.0, 0.0, 0.0, -1,
                "", 0.0, "", 300.0, "", List.of());
        IncidentReport legacyRead = IncidentReport.read(legacy.writeTo(new CompoundTag()));
        assertNotNull(legacyRead);
        assertEquals("", legacyRead.combustionSource());
    }
}
