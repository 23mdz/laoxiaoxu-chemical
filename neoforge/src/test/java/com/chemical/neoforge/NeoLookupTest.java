package com.chemical.neoforge;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V20 P3: pure-output tests for {@code /chemical uses} and {@code /chemical route}. */
class NeoLookupTest
{
    private static List<String> route(String target)
    {
        return NeoLookup.routeLines(target, NeoTestData.reactions());
    }

    private static List<String> uses(String id)
    {
        return NeoLookup.usesLines(id, NeoTestData.productUse(id), NeoTestData.substances().get(id),
                NeoTestData.reactions());
    }

    private static String joined(List<String> lines)
    {
        return String.join("\n", lines);
    }

    @Test
    void routeEthylAcetateListsAllFourProducerSteps()
    {
        List<String> lines = route("ethyl_acetate");
        assertEquals("route ethyl_acetate: 4 producer step(s) in 147 reactions", lines.get(0));
        String text = joined(lines);
        assertTrue(text.contains("esterification inputs=ethanol,acetic_acid k=0.002/s@298.15K"),
                "esterification line must expose inputs and k: " + text);
        assertTrue(text.contains("Ea=50kJ/mol"), text);
        assertTrue(text.contains("orders=ethanol:1,acetic_acid:1"), text);
        assertTrue(text.contains("reversible=true keq=4"), text);
        assertTrue(text.contains("T=70-200C"), text);
        assertTrue(text.contains("acetylation_anhydride inputs=ethanol,acetic_anhydride "
                + "k=0.019971548/s@298.15K Ea=60kJ/mol Tmin=20C"), text);
        assertTrue(text.contains("acetylation_anhydride"), text);
        assertTrue(text.contains("p36_esterification_side_reactions#esterification"), text);
        assertTrue(text.contains("p36_ethene_addition_competition#esterification"), text);
    }

    @Test
    void routeIncludesChannelOnlyProducers()
    {
        List<String> lines = route("methanol");
        assertEquals("route methanol: 1 producer step(s) in 147 reactions", lines.get(0));
        assertTrue(lines.get(1).contains("p36_syngas_hydrogenation_competition#methanol"),
                "channel-only producer must be shown: " + lines.get(1));
        assertTrue(lines.get(1).contains("k="), lines.get(1));
    }

    @Test
    void routeWaterHasFiftyNineProducerSteps()
    {
        List<String> lines = route("water");
        assertEquals("route water: 59 producer step(s) in 147 reactions", lines.get(0));
        assertTrue(joined(lines).contains("bleach_acid_chlorine inputs=sodium_hypochlorite,hydrochloric_acid"));
    }

    @Test
    void routeUnknownTargetIsReadOnlyAndExplicit()
    {
        List<String> lines = route("not_a_real_substance");
        assertEquals(2, lines.size());
        assertEquals("route not_a_real_substance: 0 producer step(s) in 147 reactions", lines.get(0));
        assertTrue(lines.get(1).contains("(no reaction produces not_a_real_substance)"));
    }

    @Test
    void usesTrackedProductReportsRelationsAndDemand()
    {
        List<String> lines = uses("polymer_sheet");
        String text = joined(lines);
        assertEquals("uses polymer_sheet formula=? status=ESTIMATED item=chemical:polymer_sheet", lines.get(0));
        assertTrue(text.contains("classes=construction,recyclable categories=material,polymer"), text);
        assertTrue(text.contains("recipe_consumers=7: filter_membrane,flash_drum_polymer"), text);
        assertTrue(text.contains("world_effect=none"), text);
        assertTrue(text.contains("demand.who=") && text.contains("process_tank"), text);
        assertTrue(text.contains("demand.frequency=per_machine,per_recycling_cycle"), text);
        assertTrue(text.contains("demand.detail=") && text.contains("demand.motivation="), text);
        assertTrue(text.contains("recycling=mechanical"), text);
        assertTrue(text.contains("reaction_consumers=0: none"), text);
        assertTrue(text.contains("reaction_producers=0"), text);
    }

    @Test
    void usesTrackedProductCanAlsoListReactionConsumers()
    {
        List<String> lines = uses("salt");
        assertNotNull(NeoTestData.productUse("salt"));
        assertTrue(joined(lines).contains("reaction_consumers=0: none"), joined(lines));
        List<String> ethylAcetate = uses("ethyl_acetate");
        String text = joined(ethylAcetate);
        assertTrue(text.contains("status=SUBSTANCE_ONLY"), text);
        assertTrue(text.contains("product_relation=none (table tracks 18 products)"), text);
        assertTrue(text.contains("reaction_consumers=4: saponification,claisen_condensation"), text);
        assertTrue(text.contains("reaction_producers=4 (use /chemical route ethyl_acetate)"), text);
    }

    @Test
    void usesPlainSubstanceListsReactionConsumers()
    {
        List<String> lines = uses("water");
        String text = joined(lines);
        assertEquals("uses water formula=H2O status=SUBSTANCE_ONLY", lines.get(0));
        assertTrue(text.contains("reaction_consumers=17: carbon_dioxide_water,ethene_hydration"), text);
        assertFalse(text.contains("recipe_consumers="), "untracked substances have no product-relation row");
    }

    @Test
    void usesTrackedItemIdsAreNotSubstancesButStillResolve()
    {
        List<String> lines = uses("medication");
        String text = joined(lines);
        assertTrue(text.startsWith("uses medication formula=? status=ESTIMATED"), text);
        assertTrue(text.contains("recipe_consumers=0: none"), text);
        assertTrue(text.contains("world_effect=right-click"), text);
        assertTrue(NeoTestData.substances().get("medication") == null);
    }

    @Test
    void numberFormattingIsCompactAndStable()
    {
        assertEquals("0.002", NeoLookup.number(0.002));
        assertEquals("50", NeoLookup.number(50.0));
        assertEquals("4", NeoLookup.number(4.0));
        assertEquals("1.450e-08", NeoLookup.number(1.45e-8));
        assertEquals("0", NeoLookup.number(0.0));
        assertEquals("?", NeoLookup.number(Double.NaN));
    }
}
