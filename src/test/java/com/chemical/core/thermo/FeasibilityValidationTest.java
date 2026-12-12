package com.chemical.core.thermo;

import com.chemical.core.thermo.impl.GibbsFeasibility;
import com.chemical.core.thermo.impl.GibbsFeasibility.Assessment;
import com.chemical.core.thermo.impl.GibbsFeasibility.Confidence;
import com.chemical.core.thermo.impl.GibbsFeasibility.Feasibility;
import com.chemical.core.thermo.impl.GibbsFeasibility.FormationData;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P6b.1/P6b.2 validation: the bundled Gibbs table and the feasibility screen.
 * Numbers used here are the literature values written in
 * {@code data/chemical/thermo/gibbs/builtin.json}; unknown entries must stay
 * UNKNOWN instead of being coerced to a zero formation energy.
 */
class FeasibilityValidationTest
{
    private static final double REFERENCE_K = 298.15;
    private static final double WATER_FORMATION_KJ = -237.13;

    private static GibbsFeasibility shared;

    private static synchronized GibbsFeasibility table()
    {
        if (shared == null) shared = GibbsFeasibility.loadBundled();
        return shared;
    }

    private static Map<String, Double> stoichiometry(Object... pairs)
    {
        Map<String, Double> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2)
        {
            map.put((String) pairs[i], (Double) pairs[i + 1]);
        }
        return map;
    }

    @Test
    void hydrogenCombustionIsFeasible()
    {
        Assessment assessment = table().assess(
                stoichiometry("hydrogen", -1.0, "oxygen", -0.5, "water", 1.0), false);

        assertEquals(Feasibility.FEASIBLE, assessment.feasibility());
        assertEquals(WATER_FORMATION_KJ, assessment.deltaGKJPerMol(), 1.0e-9,
                "ΔG°r of H2 + 1/2 O2 -> H2O(l) is the water formation value");
        assertFalse(assessment.electrolysisDriven());
    }

    @Test
    void waterDecompositionIsInfeasibleUnlessElectrolysisDriven()
    {
        Map<String, Double> decomposition = stoichiometry(
                "water", -1.0, "hydrogen", 1.0, "oxygen", 0.5);

        Assessment thermodynamic = table().assess(decomposition, false);
        assertEquals(Feasibility.INFEASIBLE, thermodynamic.feasibility());
        assertEquals(-WATER_FORMATION_KJ, thermodynamic.deltaGKJPerMol(), 1.0e-9);

        Assessment electrolysis = table().assess(decomposition, true);
        assertEquals(Feasibility.FEASIBLE, electrolysis.feasibility(),
                "external electric work may drive a positive ΔG° reaction");
        assertTrue(electrolysis.electrolysisDriven());
        assertEquals(-WATER_FORMATION_KJ, electrolysis.deltaGKJPerMol(), 1.0e-9,
                "the exception flag must not change the reported ΔG°r");
    }

    @Test
    void unknownFormationDataMakesTheWholeReactionUnknown()
    {
        // benzene is in the table but its formation value is UNKNOWN (null).
        Assessment unverified = table().assess(
                stoichiometry("benzene", -1.0, "hydrogen", 1.0), false);
        assertEquals(Feasibility.UNKNOWN, unverified.feasibility());
        assertNull(unverified.deltaGKJPerMol(), "UNKNOWN must not invent a numeric ΔG");
        assertFalse(unverified.known());

        Assessment missing = table().assess(stoichiometry("not_a_registered_substance", -1.0), false);
        assertEquals(Feasibility.UNKNOWN, missing.feasibility());
        assertNull(missing.deltaGKJPerMol());
    }

    @Test
    void equilibriumConstantMatchesTheGibbsEnergy()
    {
        double K = GibbsFeasibility.equilibriumK(WATER_FORMATION_KJ, REFERENCE_K);
        double expected = Math.exp(-WATER_FORMATION_KJ * 1000.0
                / (GibbsFeasibility.GAS_CONSTANT_J_PER_MOL_K * REFERENCE_K));

        assertEquals(expected, K, Math.abs(expected) * 1.0e-12);
        assertTrue(K > 1.0, "a negative ΔG° gives K > 1");

        double reverseK = GibbsFeasibility.equilibriumK(-WATER_FORMATION_KJ, REFERENCE_K);
        assertTrue(reverseK < 1.0, "a positive ΔG° gives K < 1");
        assertEquals(1.0, K * reverseK, 1.0e-12,
                "forward and reverse equilibrium constants are reciprocal");
        assertThrows(IllegalArgumentException.class,
                () -> GibbsFeasibility.equilibriumK(WATER_FORMATION_KJ, 0.0));
    }

    @Test
    void nearZeroGibbsEnergyIsEquilibriumAndElectrolysisNeverRescuesUnknown()
    {
        assertEquals(Feasibility.EQUILIBRIUM, GibbsFeasibility.classify(0.0, false));
        assertEquals(Feasibility.EQUILIBRIUM,
                GibbsFeasibility.classify(GibbsFeasibility.EQUILIBRIUM_BAND_KJ_PER_MOL, false));
        assertEquals(Feasibility.INFEASIBLE,
                GibbsFeasibility.classify(GibbsFeasibility.EQUILIBRIUM_BAND_KJ_PER_MOL + 0.01, false));
        assertEquals(Feasibility.FEASIBLE,
                GibbsFeasibility.classify(GibbsFeasibility.EQUILIBRIUM_BAND_KJ_PER_MOL + 0.01, true));

        Assessment unknown = table().assess(stoichiometry("benzene", 1.0), true);
        assertEquals(Feasibility.UNKNOWN, unknown.feasibility(),
                "the electrolysis flag cannot turn missing data into a result");
        assertNull(unknown.deltaGKJPerMol());
    }

    @Test
    void bundledTableCoversEveryRegisteredSubstance()
    {
        Set<String> registered = registeredSubstanceIds();
        Set<String> listed = table().entries().stream()
                .map(FormationData::substance)
                .collect(Collectors.toCollection(TreeSet::new));

        assertEquals(208, registered.size(), "the current content set has 208 substances");
        assertEquals(registered, listed, "the Gibbs table must cover every registered substance");
        assertEquals(10, table().count(Confidence.LITERATURE));
        assertEquals(0, table().count(Confidence.ESTIMATED));
        assertEquals(198, table().count(Confidence.UNKNOWN));

        Set<String> literature = table().entries().stream()
                .filter(entry -> entry.confidence() == Confidence.LITERATURE)
                .map(FormationData::substance)
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(new TreeSet<>(List.of("acetic_acid", "ammonia", "carbon_dioxide",
                        "carbon_monoxide", "ethanol", "hydrogen", "methane", "nitrogen",
                        "oxygen", "water")), literature,
                "only the ten verified common substances carry literature values");

        for (FormationData entry : table().entries())
        {
            if (entry.confidence() == Confidence.UNKNOWN)
            {
                assertNull(entry.deltaGKJPerMol(),
                        () -> entry.substance() + " is UNKNOWN and must not carry a numeric ΔG");
            }
            else
            {
                assertFalse(entry.source() == null || entry.source().isBlank(),
                        () -> entry.substance() + " has a known value and must carry a source");
            }
        }
    }

    @Test
    void loaderRejectsValuesThatPretendToBeUnknown()
    {
        assertThrows(IllegalArgumentException.class, () -> new GibbsFeasibility(List.of(
                new FormationData("synthetic", null, "should not be used", Confidence.LITERATURE))));
        assertThrows(IllegalArgumentException.class, () -> new GibbsFeasibility(List.of(
                new FormationData("synthetic", -10.0, "", Confidence.LITERATURE))));
        assertThrows(IllegalArgumentException.class, () -> new GibbsFeasibility(List.of(
                new FormationData("synthetic", 0.0, "source", Confidence.UNKNOWN))));
    }

    private static Set<String> registeredSubstanceIds()
    {
        Set<String> ids = new LinkedHashSet<>();
        try (var files = Files.list(substancesDir()))
        {
            for (Path file : files.filter(path -> path.toString().endsWith(".json")).sorted().toList())
            {
                JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
                JsonArray entries = root.isJsonArray() ? root.getAsJsonArray()
                        : root.getAsJsonObject().getAsJsonArray("substances");
                for (JsonElement entry : entries)
                {
                    ids.add(entry.getAsJsonObject().get("id").getAsString());
                }
            }
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read substance data", e);
        }
        return ids;
    }

    private static Path substancesDir()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical", "substances");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/data/chemical/substances");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate data/chemical/substances from "
                + Path.of("").toAbsolutePath());
    }
}
