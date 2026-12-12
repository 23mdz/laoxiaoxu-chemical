package com.chemical.reaction.generator;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.species.impl.SpeciesExtras;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P6b.7: the five group contributions and the UNKNOWN discipline.
 *
 * <p>The estimate must be an explicit ESTIMATED value when the substance data
 * declares a supported functional group, and an explicit UNKNOWN (with no
 * number) when it does not. The tests register their own substances under
 * unique ids and remove them afterwards, so the shipped registry is untouched.</p>
 */
class GroupContributionTest
{
    private static final List<String> OWNED = new ArrayList<>();

    private static Substance register(String id, List<String> functionalGroups)
    {
        Substance substance = new Substance(id, "C2H6O", id, id, SubstanceState.LIQUID,
                0xFF9AA8B8, 0.8, 46.07, -114.0, 78.0, Set.of("test"));
        SpeciesExtras extras = new SpeciesExtras(functionalGroups, List.of(), List.of(), List.of());
        if (SubstanceManager.get(id).isEmpty()) OWNED.add(id);
        SubstanceManager.register(substance, extras);
        return substance;
    }

    @AfterEach
    void unregisterOwned()
    {
        for (String id : OWNED) SubstanceManager.remove(id);
        OWNED.clear();
    }

    @Test
    void exactlyFiveGroupsAreShipped()
    {
        assertEquals(5, GroupContribution.values().length);
        assertEquals(List.of("HYDROXYL", "CARBOXYL", "AMINE", "ESTER", "HALIDE"),
                List.of(GroupContribution.values()).stream().map(GroupContribution::id).toList());
        for (GroupContribution group : GroupContribution.values())
        {
            assertFalse(group.display().isBlank(), "display required: " + group.id());
            assertTrue(group.eaKj() > 0.0, "a group must carry an Ea contribution: " + group.id());
            assertTrue(group.log10K0() > 0.0, "a group must carry a k0 contribution: " + group.id());
            assertFalse(group.aliases().isEmpty(), "aliases required: " + group.id());
        }
    }

    @Test
    void groupsMatchTheDeclaredFunctionalGroupVocabulary()
    {
        assertEquals(List.of(GroupContribution.HYDROXYL),
                GroupContribution.matching(List.of("hydroxyl")));
        assertEquals(List.of(GroupContribution.HYDROXYL),
                GroupContribution.matching(List.of("hydroxide")));
        assertEquals(List.of(GroupContribution.CARBOXYL),
                GroupContribution.matching(List.of("carboxyl")));
        assertEquals(List.of(GroupContribution.AMINE), GroupContribution.matching(List.of("amine")));
        assertEquals(List.of(GroupContribution.ESTER), GroupContribution.matching(List.of("ester")));
        assertEquals(List.of(GroupContribution.HALIDE), GroupContribution.matching(List.of("halo")));
        assertTrue(GroupContribution.matching(List.of("aromatic", "methyl")).isEmpty());
    }

    @Test
    void estimateFromDeclaredGroupsIsEstimatedWithNumbers()
    {
        Substance ethanol = register("gc_test_ethanol", List.of("hydroxyl"));
        GroupContribution.Estimate estimate = GroupContribution.estimate(ethanol);
        assertTrue(estimate.known());
        assertEquals(GroupContribution.Confidence.ESTIMATED, estimate.confidence());
        assertEquals(GroupContribution.ESTIMATED, estimate.label());
        assertEquals(32.0, estimate.eaKj(), 1e-9);
        assertEquals(7.0, estimate.log10K0(), 1e-9);
        assertEquals(List.of("HYDROXYL"), estimate.matchedGroupIds());
        assertTrue(estimate.summary().contains("ESTIMATED"), estimate.summary());
        assertTrue(estimate.hasValues());
    }

    @Test
    void estimateWithoutGroupDataIsUnknownAndNeverFabricated()
    {
        Substance bare = register("gc_test_bare", List.of());
        GroupContribution.Estimate estimate = GroupContribution.estimate(bare);
        assertFalse(estimate.known());
        assertEquals(GroupContribution.Confidence.UNKNOWN, estimate.confidence());
        assertEquals(GroupContribution.UNKNOWN, estimate.label());
        assertTrue(Double.isNaN(estimate.eaKj()), "UNKNOWN must not expose a numeric Ea");
        assertTrue(Double.isNaN(estimate.log10K0()), "UNKNOWN must not expose a numeric k0");
        assertFalse(estimate.hasValues());
        assertFalse(estimate.reason().isBlank(), "UNKNOWN must state why");
        assertTrue(estimate.matchedGroupIds().isEmpty());
    }

    @Test
    void unknownSubstanceAndUnsupportedGroupsAreUnknown()
    {
        Substance neverRegistered = new Substance("gc_test_absent", "NaCl", "absent", "absent",
                SubstanceState.SOLID, 0xFFFFFFFF, 2.16, 58.44, 801.0, 1413.0, Set.of());
        GroupContribution.Estimate missing = GroupContribution.estimate(neverRegistered);
        assertFalse(missing.known());
        assertTrue(missing.reason().contains("species data"), missing.reason());

        GroupContribution.Estimate unsupported = GroupContribution.estimate(List.of("polymer", "aromatic"));
        assertFalse(unsupported.known());
        assertTrue(unsupported.reason().contains("no supported group"), unsupported.reason());

        GroupContribution.Estimate none = GroupContribution.estimate((List<String>) null);
        assertFalse(none.known());
        assertEquals(GroupContribution.noData().reason(), none.reason());
    }

    @Test
    void multipleGroupsSumTheirContributions()
    {
        GroupContribution.Estimate estimate = GroupContribution.estimate(List.of("hydroxyl", "carboxyl"));
        assertTrue(estimate.known());
        assertEquals(73.0, estimate.eaKj(), 1e-9);
        assertEquals(12.8, estimate.log10K0(), 1e-9);
        assertEquals(List.of("HYDROXYL", "CARBOXYL"), estimate.matchedGroupIds());
        GroupContribution.Estimate single = GroupContribution.estimate(List.of("hydroxyl"));
        assertNotEquals(single.eaKj(), estimate.eaKj());
    }

    @Test
    void unknownEstimateHasNoValuesToMisread()
    {
        GroupContribution.Estimate unknown = GroupContribution.estimate(List.of("polymer"));
        assertTrue(Double.isNaN(unknown.eaKj()));
        assertTrue(Double.isNaN(unknown.log10K0()));
        assertFalse(unknown.reason().isBlank(), "the UNKNOWN estimate always carries a textual reason");
        assertTrue(unknown.summary().startsWith(GroupContribution.UNKNOWN), unknown.summary());
    }
}
